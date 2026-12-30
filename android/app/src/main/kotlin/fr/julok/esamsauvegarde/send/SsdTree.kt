package fr.julok.esamsauvegarde.send

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import fr.julok.esamsauvegarde.backup.noticeGone
import fr.julok.esamsauvegarde.copy.DocumentEntry
import fr.julok.esamsauvegarde.copy.Documents
import fr.julok.esamsauvegarde.core.drive.UploadSource
import fr.julok.esamsauvegarde.core.queue.JoinedSource
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.queue.LocalFolders
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueSupport
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.drive.DocumentSource

/** Dossiers du SSD à envoyer, en lecture seule. Les identifiants sont des adresses complètes. */
internal class SsdTree(private val resolver: ContentResolver, private val tree: Uri) : LocalFolders {
    val rootId: String = address(DocumentsContract.getTreeDocumentId(tree))

    override fun children(folderId: String): List<LocalEntry> =
        Documents.children(resolver, tree, DocumentsContract.getDocumentId(folderId.toUri()), StorageSide.SOURCE)
            .map { it.toLocal() }

    private fun address(documentId: String) = DocumentsContract.buildDocumentUriUsingTree(tree, documentId).toString()

    private fun DocumentEntry.toLocal() = LocalEntry(
        address(id), name, isFolder, size.coerceAtLeast(0), lastModified, mimeType.ifEmpty { "application/octet-stream" },
    )
}

/** Accès aux fichiers du SSD pendant l'envoi. */
internal class SsdSupport(context: Context) : QueueSupport {
    private val app = context.applicationContext

    override fun source(item: QueueItem): UploadSource {
        val parts = item.parts.map { DocumentSource(app, it.uri.toUri()) }
        return parts.singleOrNull() ?: JoinedSource(item.name, parts)
    }

    override fun onGone(driveId: String) = noticeGone(app, driveId, isFolder = true)

    override fun onFileGone(fileId: String, sha256: String?) = noticeGone(app, fileId, sha256)

    /** Android rend une liste vide, sans erreur, pour un support retiré. */
    override fun isReachable(item: QueueItem): Boolean = try {
        val document = item.parts.first().uri.toUri()
        val tree = DocumentsContract.buildTreeDocumentUri(document.authority, DocumentsContract.getTreeDocumentId(document))
        Documents.children(
            app.contentResolver, tree, DocumentsContract.getTreeDocumentId(tree), StorageSide.SOURCE,
        ).isNotEmpty()
    } catch (_: StorageException) {
        false
    } catch (_: IllegalArgumentException) {
        // Ligne illisible, sans adresse de fichier : rien à atteindre.
        false
    } catch (_: NoSuchElementException) {
        false
    }
}
