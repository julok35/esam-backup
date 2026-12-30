package fr.julok.esamsauvegarde.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.system.Os
import fr.julok.esamsauvegarde.copy.DescriptorReader
import fr.julok.esamsauvegarde.copy.DeviceReader
import fr.julok.esamsauvegarde.copy.DocumentEntry
import fr.julok.esamsauvegarde.copy.Documents
import fr.julok.esamsauvegarde.copy.Ssd
import fr.julok.esamsauvegarde.copy.SsdFolder
import fr.julok.esamsauvegarde.copy.storageCall
import fr.julok.esamsauvegarde.copy.volumeId
import fr.julok.esamsauvegarde.core.backup.BackupStore
import fr.julok.esamsauvegarde.core.backup.CardSource
import fr.julok.esamsauvegarde.core.backup.IndexStore
import fr.julok.esamsauvegarde.core.backup.StoredEntry
import fr.julok.esamsauvegarde.core.copy.PickedFolder
import fr.julok.esamsauvegarde.core.copy.TEMPORARY_SUFFIX
import fr.julok.esamsauvegarde.core.copy.VolumeRules
import fr.julok.esamsauvegarde.core.index.INDEX_FILE_NAME
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.storedPaths
import fr.julok.esamsauvegarde.core.naming.ROOT_FOLDER
import fr.julok.esamsauvegarde.core.naming.SYSTEM_FOLDER
import fr.julok.esamsauvegarde.core.queue.KnownFile
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.storage.AppendOnlyFolder
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.ReadableFile
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.core.storage.VerificationChannel
import java.io.FileOutputStream

/** Une carte au loquet verrouillé est montée en lecture seule : elle est bien là. */
private val MOUNTED = setOf(Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY)

private fun gone(side: StorageSide) = StorageException(side, StorageProblem.DISCONNECTED, "support absent")

private fun openToRead(resolver: ContentResolver, uri: Uri, side: StorageSide): ParcelFileDescriptor =
    storageCall(side, "ouverture") { resolver.openFileDescriptor(uri, "r") ?: throw gone(side) }

/** Racine d'un support. Android rend une liste vide, sans erreur, pour un support retiré. */
private class Root(context: Context, private val tree: Uri, private val side: StorageSide) {
    private val resolver = context.contentResolver
    private val volumes = context.getSystemService(StorageManager::class.java)
    val id: String = DocumentsContract.getTreeDocumentId(tree)

    /** Une fois un contenu vu, une racine vide veut dire « débranché ». */
    @Volatile private var hadContent = false

    fun children(): List<DocumentEntry> {
        val entries = Documents.children(resolver, tree, id, side)
        if (entries.isNotEmpty()) hadContent = true
        else if (hadContent || !isMounted()) throw gone(side)
        return entries
    }

    fun isReachable() = try {
        children()
        true
    } catch (_: StorageException) {
        false
    }

    private fun isMounted() = volumes.storageVolumes.any {
        it.uuid.equals(tree.volumeId(), ignoreCase = true) && it.state in MOUNTED
    }
}

/** Carte entière, en lecture seule : aucune méthode d'écriture ici. */
internal class SdCard(context: Context, private val tree: Uri) : CardSource {
    private val resolver = context.contentResolver
    private val root = Root(context, tree, StorageSide.SOURCE)
    override val rootId: String get() = root.id
    override val label: String by lazy {
        Documents.entry(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, rootId), StorageSide.SOURCE).name
    }

    override fun children(folderId: String): List<LocalEntry> {
        val entries = if (folderId == rootId) root.children() else Documents.children(resolver, tree, folderId, StorageSide.SOURCE)
        return entries.map { LocalEntry(it.id, it.name, it.isFolder, it.size, it.lastModified, it.mimeType) }
    }

    override fun isReachable() = root.isReachable()

    override fun file(entry: LocalEntry) = object : ReadableFile {
        override val name = entry.name
        override val declaredSize = entry.size
        override fun open(): ReadChannel = DescriptorReader(
            openToRead(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, entry.id), StorageSide.SOURCE), StorageSide.SOURCE,
        )
    }
}

/** SSD de sauvegarde. N'ajoute que du neuf, sauf dans « ESAM/_systeme », et n'efface que ses copies incomplètes. */
internal class SsdStore(context: Context, private val tree: Uri) : BackupStore {
    private val resolver = context.contentResolver
    private val memory = BackupMemory(context)
    private val lostOnDrive = WithdrawnStore(context)
    private val root = Root(context, tree, SIDE)
    private val folders = Ssd(resolver, tree)

    /** Adresse de chaque fichier que cette instance vient d'écrire, par chemin : la relire évite de parcourir les dossiers. */
    private val written = HashMap<String, Uri>()

    /** Le dossier choisi est le SSD entier, ou directement son dossier ESAM. */
    private val rootIsEsam = PickedFolder(tree.authority, root.id).isEsamFolder

    private fun children(folderId: String) = Documents.children(resolver, tree, folderId, SIDE)

    private fun uri(documentId: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)

    private fun List<DocumentEntry>.named(name: String) =
        firstOrNull { it.name == name } ?: firstOrNull { VolumeRules.sameName(it.name, name) }

    /** Élément à ce chemin, ou null s'il n'existe vraiment pas. [path] part du dossier ESAM. */
    private fun find(path: List<String>): DocumentEntry? {
        val steps = if (rootIsEsam) path else listOf(ROOT_FOLDER) + path
        var entries = root.children()
        var found: DocumentEntry? = null
        for ((i, step) in steps.withIndex()) {
            found = entries.named(step)
            if (found == null) {
                // Une absence ne compte que si le SSD répond encore.
                root.children()
                return null
            }
            if (i < steps.lastIndex) entries = children(found.id)
        }
        return found
    }

    override fun list(path: List<String>): List<StoredEntry> = content(path).map { StoredEntry(it.name, it.isFolder, it.size) }

    private fun content(path: List<String>): List<DocumentEntry> {
        val entries = if (path.isEmpty() && rootIsEsam) root.children() else children((find(path) ?: return emptyList()).id)
        if (entries.isEmpty()) root.children()
        return entries
    }

    /** Identifiants du dossier et de son parent, créés au besoin. */
    private fun ensure(path: List<String>): Pair<String, String> {
        var parent = root.id
        var folder = root.id
        for (step in if (rootIsEsam) path else listOf(ROOT_FOLDER) + path) {
            parent = folder
            folder = folders.reuseOrCreate(parent, step)
        }
        return parent to folder
    }

    override fun folder(path: List<String>): AppendOnlyFolder {
        root.children()
        val (parent, folder) = ensure(path)
        val volume = tree.volumeId()
        return SsdFolder(resolver, tree, parent, folder).apply {
            // Noté avant la création : après une coupure, l'appli sait ce qu'elle a le droit d'effacer.
            onCreating = { memory.add(Leftover(volume, path, it)) }
            onSettled = { memory.remove(Leftover(volume, path, it)) }
            onFinished = { name, uri -> written[(path + name).joinToString("/")] = uri }
        }
    }

    /** « rw » ne sert qu'à contourner la mémoire du téléphone : ce canal ne sait que lire. */
    override fun reread(path: List<String>): VerificationChannel {
        val entry = find(path) ?: throw gone(SIDE)
        return DeviceReader.best(entry.size) { mode ->
            resolver.openFileDescriptor(uri(entry.id), mode) ?: throw gone(SIDE)
        }
    }

    override fun readSystem(name: String): String? {
        val entry = find(listOf(SYSTEM_FOLDER, name))?.takeIf { !it.isFolder } ?: return null
        return openToRead(resolver, uri(entry.id), SIDE).use { descriptor ->
            storageCall(SIDE, "lecture") {
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes().decodeToString() }
            }
        }
    }

    override fun writeSystem(name: String, text: String) {
        val folder = ensure(listOf(SYSTEM_FOLDER)).second
        val existing = children(folder).named(name)
        if (existing?.isFolder == true) throw StorageException(SIDE, StorageProblem.NAME_TAKEN, "un dossier porte ce nom")
        val target = existing?.let { uri(it.id) } ?: storageCall(SIDE, "création") {
            DocumentsContract.createDocument(resolver, uri(folder), "application/octet-stream", name) ?: throw gone(SIDE)
        }
        storageCall(SIDE, "écriture") {
            (resolver.openFileDescriptor(target, "rwt") ?: throw gone(SIDE)).use { descriptor ->
                val output = FileOutputStream(descriptor.fileDescriptor)
                output.write(text.encodeToByteArray())
                output.flush()
                descriptor.fileDescriptor.sync()
            }
        }
    }

    override fun cleanLeftovers() {
        var failure: StorageException? = null
        for (leftover in memory.leftovers.filter { it.volume.equals(tree.volumeId(), ignoreCase = true) }) {
            try {
                clean(leftover)
            } catch (e: StorageException) {
                // Un reste abîmé par l'arrachement ne protège pas les suivants : il reste noté pour la prochaine fois.
                failure = failure ?: e
            }
        }
        failure?.let { throw it }
    }

    private fun clean(leftover: Leftover) {
        val present = find(leftover.path + leftover.name)
        // Nom exact, et seulement un nom provisoire de l'appli : au moindre doute, le fichier reste.
        if (present != null && !present.isFolder && present.name == leftover.name && leftover.name.endsWith(TEMPORARY_SUFFIX)) {
            storageCall(SIDE, "suppression de la copie incomplète") { DocumentsContract.deleteDocument(resolver, uri(present.id)) }
        }
        if (find(leftover.path + leftover.name) == null) memory.remove(leftover)
    }

    /** Connue par l'index, seul fichier dont la présence est sûre. */
    override fun freeBytes(): Long? {
        val index = find(listOf(SYSTEM_FOLDER, INDEX_FILE_NAME)) ?: return null
        return openToRead(resolver, uri(index.id), SIDE).use {
            storageCall(SIDE, "place libre") { Os.fstatvfs(it.fileDescriptor).let { stats -> stats.f_bavail * stats.f_frsize } }
        }
    }

    override fun isReachable() = root.isReachable()

    override val withdrawn: Set<String> get() = lostOnDrive.hashes

    /**
     * Fichiers réellement présents pour chaque entrée : un seul, ou ses morceaux. Null s'il en manque un.
     * Chaque dossier n'est lu qu'une fois : c'est lent.
     */
    fun stored(entries: List<IndexEntry>): List<List<LocalEntry>?> {
        entries.singleOrNull()?.let(::justWritten)?.let { return listOf(listOf(it)) }
        val folders = HashMap<List<String>, List<DocumentEntry>>()
        return entries.map { entry ->
            val files = storedPaths(entry).map { path ->
                val steps = path.split('/')
                folders.getOrPut(steps.dropLast(1)) { content(steps.dropLast(1)) }.named(steps.last())?.toLocal()
            }
            files.filterNotNull().takeIf { it.size == files.size }
        }
    }

    /** Null au moindre doute : le dossier sera alors relu. */
    private fun justWritten(entry: IndexEntry): LocalEntry? {
        val found = try {
            Documents.entry(resolver, written[entry.path] ?: return null, SIDE)
        } catch (_: StorageException) {
            return null
        }
        return found.takeIf { it.name == entry.path.substringAfterLast('/') && it.size == entry.size }?.toLocal()
    }

    private fun DocumentEntry.toLocal() = LocalEntry(uri(id).toString(), name, false, size, lastModified)

    /** Empreintes déjà calculées à la copie de la carte, à retrouver par l'adresse du fichier. */
    fun knownFiles(): (LocalEntry) -> KnownFile? {
        val entries = IndexStore(this).peek().entries
        val byPath = HashMap<String, IndexEntry>()
        for (entry in entries) byPath[VolumeRules.foldName(storedPaths(entry).first())] = entry
        return { local ->
            val path = DocumentsContract.getDocumentId(Uri.parse(local.id)).substringAfter(':').substringAfter('/')
            byPath[VolumeRules.foldName(path)]?.takeIf { it.parts != null || it.size == local.size }?.let { KnownFile(it.sha256, it.parts) }
        }
    }

    private companion object {
        val SIDE = StorageSide.DESTINATION
    }
}
