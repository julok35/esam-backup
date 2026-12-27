package fr.julok.esamsauvegarde.drive

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.system.ErrnoException
import android.system.OsConstants
import fr.julok.esamsauvegarde.core.drive.UploadSource
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer

/** Fichier du SSD choisi par Julok, ouvert en lecture seule. */
class DocumentSource(context: Context, private val uri: Uri) : UploadSource {
    private val resolver = context.applicationContext.contentResolver

    override val name: String get() = readText(Document.COLUMN_DISPLAY_NAME).orEmpty()
    override val declaredSize: Long get() = readNumber(Document.COLUMN_SIZE) ?: open().use { it.size }
    val mimeType: String get() = readText(Document.COLUMN_MIME_TYPE) ?: "application/octet-stream"

    override fun lastModified(): Long? = readNumber(Document.COLUMN_LAST_MODIFIED)?.takeIf { it > 0 }

    override fun open(): ReadChannel = translating {
        val descriptor = resolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException()
        DescriptorChannel(descriptor)
    }

    private fun readText(column: String): String? = query(column) { it.getString(0) }

    private fun readNumber(column: String): Long? = query(column) { it.getLong(0) }

    private fun <T> query(column: String, read: (Cursor) -> T): T? = translating {
        val cursor = resolver.query(uri, arrayOf(column), null, null, null) ?: throw FileNotFoundException()
        cursor.use {
            if (!it.moveToFirst()) throw FileNotFoundException()
            if (it.isNull(0)) null else read(it)
        }
    }

    private class DescriptorChannel(private val descriptor: ParcelFileDescriptor) : ReadChannel {
        private val channel = FileInputStream(descriptor.fileDescriptor).channel

        override val size: Long
            get() = translating { channel.size() }

        override fun read(buffer: ByteBuffer): Int = translating { channel.read(buffer) }

        override fun seek(position: Long) = translating {
            channel.position(position)
            Unit
        }

        override fun close() {
            try {
                channel.close()
            } catch (_: IOException) {
                // Lecture seule : rien n'est perdu.
            }
            try {
                descriptor.close()
            } catch (_: IOException) {
                // Même raison.
            }
        }
    }

    private companion object {
        val GONE = setOf(
            OsConstants.EIO, OsConstants.ENODEV, OsConstants.ENXIO, OsConstants.ENOENT, OsConstants.ENOTCONN,
            OsConstants.ESTALE,
        )

        fun <T> translating(action: () -> T): T = try {
            action()
        } catch (e: StorageException) {
            throw e
        } catch (e: SecurityException) {
            throw failure(StorageProblem.ACCESS_LOST, e)
        } catch (e: FileNotFoundException) {
            throw failure(StorageProblem.DISCONNECTED, e)
        } catch (e: IOException) {
            val gone = (e.cause as? ErrnoException)?.errno in GONE
            throw failure(if (gone) StorageProblem.DISCONNECTED else StorageProblem.IO_ERROR, e)
        } catch (e: RuntimeException) {
            // Android signale ainsi un volume qui n'est plus là.
            throw failure(StorageProblem.DISCONNECTED, e)
        }

        private fun failure(problem: StorageProblem, cause: Throwable) =
            StorageException(StorageSide.SOURCE, problem, "Lecture du SSD : ${cause.javaClass.simpleName}", cause)
    }
}

/** Petit contenu d'essai, créé par l'appli et envoyé sans passer par le SSD. */
internal class BytesSource(override val name: String, private val content: ByteArray) : UploadSource {
    override val declaredSize = content.size.toLong()
    override fun lastModified(): Long = 1

    override fun open(): ReadChannel = object : ReadChannel {
        private val data = ByteBuffer.wrap(content)
        override val size = declaredSize

        override fun read(buffer: ByteBuffer): Int {
            if (!data.hasRemaining()) return -1
            val count = minOf(buffer.remaining(), data.remaining())
            repeat(count) { buffer.put(data.get()) }
            return count
        }

        override fun seek(position: Long) {
            data.position(position.toInt())
        }

        override fun close() = Unit
    }
}
