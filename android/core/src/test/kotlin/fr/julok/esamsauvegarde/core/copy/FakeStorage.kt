package fr.julok.esamsauvegarde.core.copy

import fr.julok.esamsauvegarde.core.storage.AppendOnlyFolder
import fr.julok.esamsauvegarde.core.storage.IncompleteFile
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.ReadableFile
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.core.storage.VerificationChannel
import fr.julok.esamsauvegarde.core.storage.WriteChannel
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

internal fun ioError(side: StorageSide, problem: StorageProblem = StorageProblem.IO_ERROR) =
    StorageException(side, problem, "panne simulée")

internal class FakeSource(
    private val content: ByteArray,
    override val declaredSize: Long = content.size.toLong(),
    private val realSize: Long = content.size.toLong(),
    private val maxRead: Int = Int.MAX_VALUE,
    private val failAt: Long = Long.MAX_VALUE,
    private val beforeRead: (Long) -> Unit = {},
) : ReadableFile {
    override val name = "DJI_0001.MP4"
    val opened = AtomicInteger()
    val closed = AtomicInteger()

    override fun open(): ReadChannel {
        opened.incrementAndGet()
        return object : ReadChannel {
            private val inner = ArrayReader(content, maxRead)
            override val size = realSize
            override fun read(buffer: ByteBuffer): Int {
                beforeRead(inner.position.toLong())
                if (inner.position >= failAt) throw ioError(StorageSide.SOURCE, StorageProblem.DISCONNECTED)
                return inner.read(buffer)
            }
            override fun seek(position: Long) = inner.seek(position)
            override fun close() {
                closed.incrementAndGet()
            }
        }
    }
}

internal class ArrayReader(private val content: ByteArray, private val maxRead: Int) {
    var position = 0
        private set

    fun read(buffer: ByteBuffer): Int {
        if (position >= content.size) return -1
        val count = minOf(buffer.remaining(), content.size - position, maxRead)
        buffer.put(content, position, count)
        position += count
        return count
    }

    fun seek(target: Long) {
        position = target.toInt()
    }
}

/** SSD en mémoire. Chaque panne se règle par une propriété. */
internal class FakeFolder : AppendOnlyFolder {
    val files = LinkedHashMap<String, ByteArray>()
    val deleted = mutableListOf<String>()
    val events = java.util.Collections.synchronizedList(mutableListOf<String>())

    var free: Long? = Long.MAX_VALUE
    var alterOnDisk: (ByteArray) -> ByteArray = { it }
    var failWriteAt = Long.MAX_VALUE
    var writeProblem = StorageProblem.IO_ERROR
    var beforeWrite: (Long) -> Unit = {}
    var onSync: () -> Unit = {}
    var onWriteClose: () -> Unit = {}
    var onVerifyOpen: () -> Unit = {}
    var beforeVerifyRead: (Long) -> Unit = {}
    var failVerifyAt = Long.MAX_VALUE
    var verifyMaxRead = Int.MAX_VALUE
    var verifySize: (Long) -> Long = { it }
    var deviceBytes: (Long) -> Long? = { it }
    var onCommit: () -> Unit = {}
    var obtainedName: (String) -> String = { it }
    var discardWorks = true

    override fun createFile(finalName: String): IncompleteFile {
        val temporary = "$finalName.esam-partiel"
        if (finalName in files || temporary in files) {
            throw ioError(StorageSide.DESTINATION, StorageProblem.NAME_TAKEN)
        }
        files[temporary] = ByteArray(0)
        events += "create"
        return File(finalName, temporary)
    }

    private inner class File(private val finalName: String, override val temporaryName: String) : IncompleteFile {
        private var done = false
        override fun freeBytes() = free

        override fun openForWriting() = object : WriteChannel {
            private val out = ByteArrayOutputStream()
            override fun write(buffer: ByteBuffer) {
                beforeWrite(out.size().toLong())
                if (out.size() >= failWriteAt) throw ioError(StorageSide.DESTINATION, writeProblem)
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                out.write(bytes)
            }
            override fun sync() {
                onSync()
                events += "sync"
            }
            override fun close() {
                files[temporaryName] = alterOnDisk(out.toByteArray())
                events += "close"
                onWriteClose()
            }
        }

        override fun openForVerification(): VerificationChannel {
            onVerifyOpen()
            events += "verify"
            val content = files.getValue(temporaryName)
            return FakeVerification(content)
        }

        override fun commit(): String {
            onCommit()
            val name = obtainedName(finalName)
            check(name !in files)
            files[name] = files.remove(temporaryName)!!
            done = true
            events += "commit"
            return name
        }

        override fun discard(): Boolean {
            events += "discard"
            if (done || !discardWorks) return false
            files.remove(temporaryName)
            deleted += temporaryName
            return true
        }
    }

    inner class FakeVerification(content: ByteArray) : VerificationChannel {
        private val inner = ArrayReader(content, verifyMaxRead)
        private val owner = Thread.currentThread()
        override val method = "simulée"
        override val size = verifySize(content.size.toLong())
        override fun bytesFromDevice(): Long? {
            check(Thread.currentThread() === owner) { "compteur lu depuis un autre fil" }
            return deviceBytes(inner.position.toLong())
        }
        override fun read(buffer: ByteBuffer): Int {
            check(Thread.currentThread() === owner) { "lecture depuis un autre fil" }
            beforeVerifyRead(inner.position.toLong())
            if (inner.position >= failVerifyAt) throw ioError(StorageSide.DESTINATION)
            return inner.read(buffer)
        }
        override fun seek(position: Long) = inner.seek(position)
        override fun close() = Unit
    }
}
