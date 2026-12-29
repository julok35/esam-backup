package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.copy.ArrayReader
import fr.julok.esamsauvegarde.core.copy.FakeFolder
import fr.julok.esamsauvegarde.core.copy.ioError
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.storage.AppendOnlyFolder
import fr.julok.esamsauvegarde.core.storage.IncompleteFile
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.ReadableFile
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.core.storage.VerificationChannel
import java.nio.ByteBuffer

private fun lost(side: StorageSide) = ioError(side, StorageProblem.DISCONNECTED)

/** Carte en mémoire. Les clés sont des chemins complets. */
internal class FakeCard(override val label: String = "1234-ABCD") : CardSource {
    class Content(var bytes: ByteArray, var mtime: Long?)

    val files = LinkedHashMap<String, Content>()
    val unreadableFolders = mutableSetOf<String>()
    val opened = mutableListOf<String>()
    var plugged = true

    /** Appelé avant chaque lecture, avec le chemin et la position. */
    var beforeRead: (String, Int) -> Unit = { _, _ -> }

    override val rootId = ""

    fun put(path: String, bytes: ByteArray, mtime: Long? = 1_760_000_000_000) {
        files[path] = Content(bytes, mtime)
    }

    override fun children(folderId: String): List<LocalEntry> {
        if (!plugged || folderId in unreadableFolders) throw lost(StorageSide.SOURCE)
        val prefix = if (folderId.isEmpty()) "" else "$folderId/"
        return files.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.groupBy { it.substringBefore('/') }.map { (name, below) ->
            val file = files["$prefix$name"].takeIf { below == listOf(name) }
            LocalEntry("$prefix$name", name, file == null, file?.bytes?.size?.toLong() ?: 0, file?.mtime)
        }
    }

    override fun isReachable() = plugged

    override fun file(entry: LocalEntry) = object : ReadableFile {
        override val name = entry.name
        override val declaredSize = entry.size
        override fun open(): ReadChannel {
            if (!plugged) throw lost(StorageSide.SOURCE)
            opened += entry.id
            return MemoryChannel(files.getValue(entry.id).bytes) {
                beforeRead(entry.id, it)
                if (!plugged) throw lost(StorageSide.SOURCE)
            }
        }
    }
}

private class MemoryChannel(content: ByteArray, private val before: (Int) -> Unit) : ReadChannel {
    private val inner = ArrayReader(content, Int.MAX_VALUE)
    override val size = content.size.toLong()
    override fun read(buffer: ByteBuffer): Int {
        before(inner.position)
        return inner.read(buffer)
    }
    override fun seek(position: Long) = inner.seek(position)
    override fun close() = Unit
}

/** SSD en mémoire, fait de dossiers du faux SSD de la copie. */
internal class FakeStore : BackupStore {
    val folders = LinkedHashMap<List<String>, FakeFolder>()
    val system = LinkedHashMap<String, String>()
    val leftovers = mutableListOf<Pair<List<String>, String>>()
    var plugged = true
    var free: Long? = null
    var configure: (FakeFolder) -> Unit = {}

    private fun check() {
        if (!plugged) throw lost(StorageSide.DESTINATION)
    }

    override fun list(path: List<String>): List<StoredEntry> {
        check()
        val below = folders.keys.filter { it.size > path.size && it.take(path.size) == path }.map { it[path.size] }.distinct()
        return below.map { StoredEntry(it, true, 0) } + folders[path]?.files.orEmpty().map { StoredEntry(it.key, false, it.value.size.toLong()) }
    }

    override fun folder(path: List<String>): AppendOnlyFolder {
        check()
        val folder = folders.getOrPut(path) { FakeFolder() }.also(configure)
        return object : AppendOnlyFolder {
            override fun createFile(finalName: String): IncompleteFile {
                check()
                return folder.createFile(finalName)
            }
        }
    }

    /** Faux : la relecture vient de la mémoire du téléphone. */
    var rereadsDevice = true

    override fun reread(path: List<String>): VerificationChannel {
        val content = folders.getValue(path.dropLast(1)).files.getValue(path.last())
        return object : VerificationChannel, ReadChannel by MemoryChannel(content, { check() }) {
            override fun bytesFromDevice() = if (rereadsDevice) content.size.toLong() else 0
            override val method = "test"
        }
    }

    override fun readSystem(name: String): String? {
        check()
        return system[name]
    }

    override fun writeSystem(name: String, text: String) {
        check()
        system[name] = text
    }

    override fun cleanLeftovers() {
        leftovers.forEach { (path, name) -> folders[path]?.files?.remove(name) }
        leftovers.clear()
    }

    override fun freeBytes() = free

    override fun isReachable() = plugged
}
