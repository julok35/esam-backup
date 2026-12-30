// Lecture de la carte, du SSD et de Drive pour l'onglet Fichiers. Rien n'est modifié sur aucun des trois.
package fr.julok.esamsauvegarde.files

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import fr.julok.esamsauvegarde.backup.SdCard
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.core.backup.CardBook
import fr.julok.esamsauvegarde.core.backup.CardScan
import fr.julok.esamsauvegarde.core.backup.IndexStore
import fr.julok.esamsauvegarde.core.backup.isoInstant
import fr.julok.esamsauvegarde.core.copy.PickedFolder
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.presence.CardFiles
import fr.julok.esamsauvegarde.core.presence.DriveFiles
import fr.julok.esamsauvegarde.core.presence.Level
import fr.julok.esamsauvegarde.core.presence.SeenFolder
import fr.julok.esamsauvegarde.core.presence.SsdFiles
import fr.julok.esamsauvegarde.core.presence.cardLevel
import fr.julok.esamsauvegarde.core.presence.driveLevel
import fr.julok.esamsauvegarde.core.presence.pathInEsam
import fr.julok.esamsauvegarde.core.presence.ssdLevel
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.send.SsdTree
import java.util.concurrent.ConcurrentHashMap

/** Carte parcourue en entier, une seule fois. */
internal class CardView(context: Context, tree: Uri) {
    private val candidates: List<ImportCandidate>
    val unreadable: List<String>
    val files: CardFiles

    init {
        val scan = CardScan.of(SdCard(context, tree))
        candidates = scan.files.map { it.candidate }
        unreadable = scan.unreadable
        files = CardFiles(candidates)
    }

    fun level(path: List<SeenFolder>): Level = cardLevel(candidates, path.lastOrNull()?.key.orEmpty())
}

/** SSD lu dossier par dossier : le parcourir en entier serait trop long. */
internal class SsdView(context: Context, tree: Uri) {
    private val readAt = isoInstant(System.currentTimeMillis())
    private val store = SsdStore(context, tree)
    private val folders = SsdTree(context.contentResolver, tree)
    private val rootIsEsam = PickedFolder(tree.authority, DocumentsContract.getTreeDocumentId(tree)).isEsamFolder
    private val sizes = ConcurrentHashMap<List<String>, Map<String, Long>>()
    private val opened = ConcurrentHashMap<String, List<LocalEntry>>()
    private val files = IndexStore(store).peekOrNull().let { index ->
        // Mis à la corbeille depuis l'appli : la fiche ne le compte plus, mais il a bien été envoyé.
        val sent = CardBook(store).load()?.flatMapTo(HashSet(store.withdrawn)) { it.onDrive.orEmpty() }
        SsdFiles(index ?: MediaIndex(), indexLost = index == null, sentBefore = sent, ::sizeAt)
    }

    private fun sizeAt(path: String): Long? {
        val steps = path.split('/')
        return sizes.getOrPut(steps.dropLast(1)) {
            store.list(steps.dropLast(1)).filterNot { it.isFolder }.associate { it.name to it.size }
        }[steps.last()]
    }

    /** [saved] : copies terminées depuis l'ouverture de l'appli. Celles d'avant cette lecture sont déjà vues. */
    fun files(saved: List<IndexEntry>): SsdFiles = files.with(saved.filter { it.importedAt >= readAt })

    fun level(path: List<SeenFolder>): Level {
        val folder = path.lastOrNull()?.key ?: folders.rootId
        val entries = opened.getOrPut(folder) {
            folders.children(folder).also {
                // Android rend une liste vide, sans erreur, pour un support retiré.
                if (it.isEmpty() && !store.isReachable()) {
                    throw StorageException(StorageSide.DESTINATION, StorageProblem.DISCONNECTED, "support absent")
                }
            }
        }
        return ssdLevel(entries, pathInEsam(path.map { it.name }, rootIsEsam))
    }
}

/** Tout ce que l'appli voit dans Drive, à partir du dossier de l'année. */
internal class DriveView(client: DriveClient, folderId: String) {
    private val root: DriveItem = client.getItem(folderId)
    private val items = client.listVisible(root)
    val files = DriveFiles(items)

    fun level(path: List<SeenFolder>): Level = driveLevel(items, path.lastOrNull()?.key ?: root.id)
}
