package fr.julok.esamsauvegarde.copy

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import fr.julok.esamsauvegarde.core.copy.PickedFolder
import fr.julok.esamsauvegarde.core.copy.TEMPORARY_SUFFIX
import fr.julok.esamsauvegarde.core.copy.VolumeRules
import fr.julok.esamsauvegarde.core.storage.AppendOnlyFolder
import fr.julok.esamsauvegarde.core.storage.IncompleteFile
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.core.storage.VerificationChannel
import fr.julok.esamsauvegarde.core.storage.WriteChannel
import java.nio.ByteBuffer
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SIDE = StorageSide.DESTINATION

/** SSD, en ajout seulement. Ne sait que créer des dossiers et des fichiers neufs. */
internal class Ssd(private val resolver: ContentResolver, private val tree: Uri) {

    /** Dossier neuf d'un essai. [path] : chemin lisible depuis la racine du SSD. */
    class EssayFolder(val path: String, val files: SsdFolder)

    fun createEssayFolder(now: LocalDateTime): EssayFolder {
        val root = DocumentsContract.getTreeDocumentId(tree)
        // Le dossier choisi est le SSD entier, ou directement son dossier ESAM.
        val esam = if (PickedFolder(tree.authority, root).isEsamFolder) root else reuseOrCreate(root, "ESAM")
        val essays = reuseOrCreate(esam, "_essais")
        val name = "essai-B " + now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH'h'mm'm'ss", Locale.ROOT))
        if (children(essays).any { VolumeRules.sameName(it.name, name) }) {
            throw StorageException(SIDE, StorageProblem.NAME_TAKEN, "dossier d'essai déjà présent")
        }
        return EssayFolder("ESAM/_essais/$name", SsdFolder(resolver, tree, essays, createFolder(essays, name)))
    }

    private fun children(folderId: String) = Documents.children(resolver, tree, folderId, SIDE)

    /** Dossier existant, ou neuf s'il n'existe pas encore. */
    fun reuseOrCreate(parentId: String, name: String): String {
        val same = children(parentId).filter { VolumeRules.sameName(it.name, name) }
        val existing = same.firstOrNull { it.name == name } ?: same.firstOrNull() ?: return createFolder(parentId, name)
        if (!existing.isFolder) {
            throw StorageException(SIDE, StorageProblem.NAME_TAKEN, "un fichier porte le nom d'un dossier de l'appli")
        }
        return existing.id
    }

    private fun createFolder(parentId: String, name: String): String {
        val created = createDocument(resolver, tree, parentId, Document.MIME_TYPE_DIR, name)
        val entry = Documents.entry(resolver, created, SIDE)
        if (entry.name != name || !entry.isFolder) {
            throw StorageException(SIDE, StorageProblem.NAME_TAKEN, "dossier créé sous un autre nom")
        }
        return entry.id
    }
}

private fun createDocument(resolver: ContentResolver, tree: Uri, parentId: String, type: String, name: String): Uri =
    storageCall(SIDE, "création") {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        DocumentsContract.createDocument(resolver, parent, type, name)
            ?: throw StorageException(SIDE, StorageProblem.IO_ERROR, "création refusée")
    }

/**
 * Dossier d'arrivée. [onCreating] est appelé juste avant la création, avec le nom provisoire, et
 * [onSettled] quand ce nom n'existe plus : fichier terminé, ou copie incomplète effacée.
 */
internal class SsdFolder(
    private val resolver: ContentResolver,
    private val tree: Uri,
    private val parentId: String,
    private val folderId: String,
) : AppendOnlyFolder {
    var onCreating: (temporaryName: String) -> Unit = {}
    var onSettled: (temporaryName: String) -> Unit = {}

    /** Noms présents, sous leur forme commune. Lus une fois : la lecture d'un dossier est lente. */
    private var names: MutableSet<String>? = null

    /** Adresse du dernier fichier terminé, pour le contrôle après rebranchement. */
    var finishedFile: Uri? = null
        private set

    override fun createFile(finalName: String): IncompleteFile {
        val present = names ?: children().mapTo(HashSet()) { VolumeRules.foldName(it.name) }
        // Relu à la prochaine création si celle-ci échoue.
        names = null
        if (VolumeRules.foldName(finalName) in present) {
            throw StorageException(SIDE, StorageProblem.NAME_TAKEN, "nom déjà présent")
        }
        // Le reste d'une copie coupée net garde son nom : il n'est ni repris ni écrasé.
        val temporaryName = generateSequence(1) { it + 1 }
            .map { if (it == 1) finalName + TEMPORARY_SUFFIX else "$finalName.$it$TEMPORARY_SUFFIX" }
            .first { VolumeRules.foldName(it) !in present }
        onCreating(temporaryName)
        val uri = createDocument(resolver, tree, folderId, "application/octet-stream", temporaryName)
        val created = Documents.entry(resolver, uri, SIDE)
        // Au moindre doute sur ce qui a été créé, ne rien écrire et ne rien effacer.
        if (created.name != temporaryName || created.isFolder || created.size != 0L) {
            throw StorageException(SIDE, StorageProblem.NAME_TAKEN, "fichier créé différent de la demande")
        }
        present += VolumeRules.foldName(temporaryName)
        names = present
        return NewFile(finalName, temporaryName, uri)
    }

    private fun children() = Documents.children(resolver, tree, folderId, SIDE)

    /**
     * Android rend une liste vide, sans erreur, quand le SSD vient d'être retiré. Une absence ne
     * compte donc que si le dossier de l'essai est encore visible dans son parent, avant et après.
     */
    private fun isGone(documentId: String): Boolean {
        fun folderVisible() = Documents.children(resolver, tree, parentId, SIDE).any { it.id == folderId }
        return folderVisible() && children().none { it.id == documentId } && folderVisible()
    }

    /** Seul objet capable d'effacer, et seulement le fichier provisoire qu'il représente. */
    private inner class NewFile(
        private val finalName: String,
        private val createdName: String,
        private val createdUri: Uri,
    ) : IncompleteFile {
        private var commitStarted = false
        private var writingStarted = false
        private var writtenSize: Long? = null

        override var temporaryName: String = createdName
            private set

        override fun freeBytes(): Long? = try {
            open(createdUri, "rw").use {
                val stats = Os.fstatvfs(it.fileDescriptor)
                stats.f_bavail * stats.f_frsize
            }
        } catch (error: Exception) {
            val problem = translate(SIDE, "place libre", error)
            if (problem.problem == StorageProblem.DISCONNECTED) throw problem
            null
        }

        override fun openForWriting(): WriteChannel {
            check(!writingStarted && !commitStarted) { "Écriture déjà faite" }
            writingStarted = true
            val writer = DescriptorWriter(open(createdUri, "rw"))
            return object : WriteChannel by writer {
                override fun write(buffer: ByteBuffer) {
                    val length = buffer.remaining()
                    writer.write(buffer)
                    writtenSize = (writtenSize ?: 0) + length
                }
            }
        }

        /**
         * Android ouvre un fichier en « r » à travers son propre service de fichiers : les lectures
         * sont alors faites par un autre processus, et rien ne prouve d'où elles viennent. En « rw »,
         * il donne un accès direct au fichier du SSD. Ce second accès n'est essayé que sur ce fichier
         * neuf, et le type retourné ne permet pas d'écrire.
         */
        override fun openForVerification(): VerificationChannel {
            val expected = writtenSize ?: 0
            val first = DeviceReader.open("accès standard") { open(createdUri, "r") }
            if (first.firstReadProven && first.size == expected) return first
            val second = try {
                DeviceReader.open("accès direct") { open(createdUri, "rw") }
            } catch (_: StorageException) {
                return first
            }
            val better = second.size == expected && (second.firstReadProven || first.size != expected)
            return if (better) second.also { first.close() } else first.also { second.close() }
        }

        override fun commit(): String {
            check(!commitStarted) { "Fichier déjà terminé" }
            // Dès maintenant, le contenu est vérifié : plus aucune suppression possible.
            commitStarted = true
            val present = names ?: children().mapTo(HashSet()) { VolumeRules.foldName(it.name) }
            names = null
            // Android ne remplace jamais un fichier en renommant : au pire, il ajoute « (1) » au nom.
            if (VolumeRules.foldName(finalName) in present) {
                throw StorageException(SIDE, StorageProblem.NAME_TAKEN, "nom définitif déjà pris")
            }
            val renamed = storageCall(SIDE, "nom définitif") {
                DocumentsContract.renameDocument(resolver, createdUri, finalName)
            } ?: throw StorageException(SIDE, StorageProblem.IO_ERROR, "nom définitif refusé")
            val entry = Documents.entry(resolver, renamed, SIDE)
            temporaryName = entry.name
            if (entry.size != (writtenSize ?: 0)) {
                throw StorageException(SIDE, StorageProblem.IO_ERROR, "taille différente après le nom définitif")
            }
            // Le nouveau nom est dans le dossier : le forcer lui aussi sur le SSD.
            storageCall(SIDE, "enregistrement du nom") {
                open(renamed, "r").use { Os.fsync(it.fileDescriptor) }
            }
            finishedFile = renamed
            present -= VolumeRules.foldName(createdName)
            present += VolumeRules.foldName(entry.name)
            names = present
            onSettled(createdName)
            return entry.name
        }

        override fun discard(): Boolean {
            if (commitStarted) return false
            names = null
            val createdId = DocumentsContract.getDocumentId(createdUri)
            val present = children().singleOrNull { it.id == createdId } ?: return isGone(createdId)
            if (present.name != createdName || present.isFolder) return false
            storageCall(SIDE, "suppression de la copie incomplète") {
                DocumentsContract.deleteDocument(resolver, createdUri)
            }
            return isGone(createdId).also { if (it) onSettled(createdName) }
        }

        private fun open(target: Uri, mode: String): ParcelFileDescriptor = storageCall(SIDE, "ouverture") {
            resolver.openFileDescriptor(target, mode)
                ?: throw StorageException(SIDE, StorageProblem.DISCONNECTED, "ouverture refusée")
        }
    }
}
