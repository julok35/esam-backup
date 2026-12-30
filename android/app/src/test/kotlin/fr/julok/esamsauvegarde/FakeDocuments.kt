package fr.julok.esamsauvegarde

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import org.robolectric.Robolectric

/**
 * Supports USB simulés : un dossier de l'ordinateur par volume, avec les identifiants d'Android
 * (« 1234-ABCD:DCIM/x.MP4 »). Comme le vrai, il rend une liste vide pour un support retiré.
 */
class FakeDocuments : DocumentsProvider() {
    companion object {
        const val AUTHORITY = "com.android.externalstorage.documents"

        /** Changés par le test pendant que l'appli lit depuis d'autres fils. */
        val volumes = ConcurrentHashMap<String, File>()
        val unplugged: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Mouchard : toute demande autre qu'une consultation, « action identifiant », dans l'ordre. */
        val log: MutableList<String> = Collections.synchronizedList(mutableListOf())

        /** Appelé avant chaque demande, y compris les consultations : peut débrancher ou lever une panne. */
        @Volatile var before: (action: String, id: String) -> Unit = { _, _ -> }

        private fun seen(action: String, id: String) {
            before(action, id)
            if (action != "consulter") log += "$action $id"
        }

        fun forget() {
            log.clear()
            before = { _, _ -> }
            volumes.clear()
            unplugged.clear()
        }

        fun install() {
            forget()
            val info = ProviderInfo().apply {
                authority = AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = Manifest.permission.MANAGE_DOCUMENTS
                writePermission = Manifest.permission.MANAGE_DOCUMENTS
            }
            val documents = Robolectric.buildContentProvider(FakeDocuments::class.java).create(info).get()
            Robolectric.buildContentProvider(Bridge::class.java).create(info).get().documents = documents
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

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(arrayOf("root_id"))
    override fun isChildDocument(parentDocumentId: String, documentId: String) = documentId.startsWith(parentDocumentId)

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor = MatrixCursor(projection).apply {
        val file = file(documentId)
        if (!file.exists()) throw FileNotFoundException(documentId)
        add(documentId, file)
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection).apply {
            seen("consulter", parentDocumentId)
            if (parentDocumentId.substringBefore(':') in unplugged) return@apply
            file(parentDocumentId).listFiles().orEmpty().sorted().forEach { add(child(parentDocumentId, it.name), it) }
        }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        seen("créer", child(parentDocumentId, displayName))
        val file = File(file(parentDocumentId), displayName)
        check(if (mimeType == Document.MIME_TYPE_DIR) file.mkdir() else file.createNewFile())
        return child(parentDocumentId, displayName)
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        seen("renommer", documentId)
        val renamed = File(file(documentId).parentFile, displayName)
        check(!renamed.exists() && file(documentId).renameTo(renamed))
        val parent = documentId.substringBeforeLast('/', documentId.substringBefore(':') + ":")
        return child(parent, displayName)
    }

    override fun deleteDocument(documentId: String) {
        seen("effacer", documentId)
        check(file(documentId).delete())
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        seen("ouvrir:$mode", documentId)
        return ParcelFileDescriptor.open(file(documentId), ParcelFileDescriptor.parseMode(mode))
    }
}

/**
 * Android demande les dossiers par la forme « Bundle » de query. Le simulateur utilise encore l'ancienne,
 * que DocumentsProvider refuse : ce relais traduit.
 */
class Bridge : ContentProvider() {
    lateinit var documents: ContentProvider

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? =
        documents.query(uri, projection, null, null)

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = documents.call(method, arg, extras)
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = documents.openFile(uri, mode)
    override fun getType(uri: Uri): String? = documents.getType(uri)
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
