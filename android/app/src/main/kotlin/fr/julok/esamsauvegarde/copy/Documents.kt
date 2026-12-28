package fr.julok.esamsauvegarde.copy

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import fr.julok.esamsauvegarde.core.copy.PickedFolder
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide

internal class DocumentEntry(
    val id: String,
    val name: String,
    val mimeType: String,
    val size: Long,
    /** Null si le support ne la donne pas. */
    val lastModified: Long? = null,
) {
    val isFolder: Boolean get() = mimeType == Document.MIME_TYPE_DIR
}

/** Consultation des dossiers : aucune modification possible ici. */
internal object Documents {
    private val COLUMNS = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE,
        Document.COLUMN_LAST_MODIFIED,
    )

    fun children(resolver: ContentResolver, tree: Uri, folderId: String, side: StorageSide): List<DocumentEntry> =
        query(resolver, DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId), side)

    fun entry(resolver: ContentResolver, document: Uri, side: StorageSide): DocumentEntry =
        query(resolver, document, side).singleOrNull()
            ?: throw StorageException(side, StorageProblem.DISCONNECTED, "fichier introuvable")

    fun describe(resolver: ContentResolver, tree: Uri, side: StorageSide): PickedFolder {
        val id = DocumentsContract.getTreeDocumentId(tree)
        return PickedFolder(tree.authority, id, children(resolver, tree, id, side).filter { it.isFolder }.map { it.name })
    }

    private fun query(resolver: ContentResolver, uri: Uri, side: StorageSide): List<DocumentEntry> =
        storageCall(side, "lecture du dossier") {
            // Android rend null, sans erreur, quand le support n'est plus là.
            val cursor = resolver.query(uri, COLUMNS, null, null, null)
                ?: throw StorageException(side, StorageProblem.DISCONNECTED, "dossier inaccessible")
            cursor.use {
                buildList {
                    while (it.moveToNext()) {
                        add(
                            DocumentEntry(
                                id = it.getString(0),
                                name = it.getString(1).orEmpty(),
                                mimeType = it.getString(2).orEmpty(),
                                size = if (it.isNull(3)) -1 else it.getLong(3),
                                lastModified = if (it.isNull(4)) null else it.getLong(4).takeIf { date -> date > 0 },
                            ),
                        )
                    }
                }
            }
        }
}
