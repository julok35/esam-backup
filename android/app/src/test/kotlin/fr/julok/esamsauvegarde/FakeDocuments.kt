package fr.julok.esamsauvegarde

import android.Manifest
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException
import org.robolectric.Robolectric

/**
 * Supports USB simulés : un dossier de l'ordinateur par volume, avec les identifiants d'Android
 * (« 1234-ABCD:DCIM/x.MP4 »). Comme le vrai, il rend une liste vide pour un support retiré.
 */
class FakeDocuments : DocumentsProvider() {
    companion object {
        const val AUTHORITY = "com.android.externalstorage.documents"
        val volumes = HashMap<String, File>()
        val unplugged = HashSet<String>()

        fun install() {
            volumes.clear()
            unplugged.clear()
            Robolectric.buildContentProvider(FakeDocuments::class.java).create(
                ProviderInfo().apply {
                    authority = AUTHORITY
                    exported = true
                    grantUriPermissions = true
                    readPermission = Manifest.permission.MANAGE_DOCUMENTS
                    writePermission = Manifest.permission.MANAGE_DOCUMENTS
                },
            )
        }

        fun tree(volume: String): Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "$volume:")
    }

    private fun file(id: String): File {
        val volume = id.substringBefore(':')
        if (volume in unplugged) throw FileNotFoundException(id)
        val path = id.substringAfter(':')
        return volumes.getValue(volume).let { if (path.isEmpty()) it else File(it, path) }
    }

    private fun child(parentId: String, name: String) = if (parentId.endsWith(":")) "$parentId$name" else "$parentId/$name"

    private fun MatrixCursor.add(id: String, file: File) = newRow()
        .add(Document.COLUMN_DOCUMENT_ID, id)
        .add(Document.COLUMN_DISPLAY_NAME, file.name)
        .add(Document.COLUMN_MIME_TYPE, if (file.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream")
        .add(Document.COLUMN_SIZE, file.length())
        .add(Document.COLUMN_LAST_MODIFIED, file.lastModified())

    override fun onCreate() = true

    // Android demande les dossiers par la forme à « Bundle ». Le simulateur, lui, utilise encore les anciennes.
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? =
        query(uri, projection, null, null)

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?, signal: CancellationSignal?,
    ): Cursor? = query(uri, projection, null, signal)

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(arrayOf("root_id"))
    override fun isChildDocument(parentDocumentId: String, documentId: String) = documentId.startsWith(parentDocumentId)

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor = MatrixCursor(projection).apply {
        val file = file(documentId)
        if (!file.exists()) throw FileNotFoundException(documentId)
        add(documentId, file)
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection).apply {
            if (parentDocumentId.substringBefore(':') in unplugged) return@apply
            file(parentDocumentId).listFiles().orEmpty().sorted().forEach { add(child(parentDocumentId, it.name), it) }
        }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val file = File(file(parentDocumentId), displayName)
        check(if (mimeType == Document.MIME_TYPE_DIR) file.mkdir() else file.createNewFile())
        return child(parentDocumentId, displayName)
    }

    override fun deleteDocument(documentId: String) {
        check(file(documentId).delete())
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(documentId), ParcelFileDescriptor.parseMode(mode))
}
