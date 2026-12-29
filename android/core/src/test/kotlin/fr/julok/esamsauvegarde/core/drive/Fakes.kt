package fr.julok.esamsauvegarde.core.drive

import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.nio.ByteBuffer

class MemorySource(var content: ByteArray) : UploadSource {
    override val name = "DJI_0001.MP4"
    override val declaredSize: Long
        get() {
            if (unplugged) throw lost()
            return content.size.toLong()
        }
    var modified: Long? = 1_000L

    /** Débranche le SSD quand la lecture atteint cette position, à partir de l'ouverture numéro [unplugOnOpen]. */
    var unplugAt: Long? = null
    var unplugOnOpen = 2
    @Volatile var unplugged = false
    var beforeUnplug: () -> Unit = {}
    var opens = 0

    override fun lastModified() = modified

    override fun open(): ReadChannel {
        if (unplugged) throw lost()
        opens++
        val number = opens
        return object : ReadChannel {
            private var position = 0
            override val size get() = content.size.toLong()
            override fun read(buffer: ByteBuffer): Int {
                val limit = unplugAt?.takeIf { number >= unplugOnOpen }
                if (unplugged || (limit != null && position >= limit)) {
                    if (!unplugged) beforeUnplug()
                    unplugged = true
                    throw lost()
                }
                if (position >= content.size) return -1
                val count = minOf(buffer.remaining(), content.size - position)
                buffer.put(content, position, count)
                position += count
                return count
            }

            override fun seek(position: Long) {
                this.position = position.toInt()
            }

            override fun close() = Unit
        }
    }

    private fun lost() = StorageException(StorageSide.SOURCE, StorageProblem.DISCONNECTED, "EIO")
}

/** Garde l'état sous forme de texte, comme le fera le fichier privé de l'appli. */
class TextStore : UploadStateStore {
    var text: String? = null
    val history = mutableListOf<UploadState>()

    override fun load() = text?.let(UploadState::fromJson)
    override fun save(state: UploadState) {
        text = state.toJson()
        history += state
    }

    override fun clear() {
        text = null
    }
}

class FakeTokens(private val drive: FakeDrive) : AccessTokens {
    private var token = "jeton-1"
    var renewals = 0
    var needsUser = false
    var renewalWorks = true

    override fun current(): String {
        if (needsUser) {
            throw DriveException(DriveErrorKind.AUTHORIZATION_REQUIRED, "consent", "Reconnectez-vous.")
        }
        return token
    }

    override fun invalidate(rejected: String) {
        if (rejected != token) return
        renewals++
        token = if (renewalWorks) drive.validToken else "jeton-refuse-$renewals"
    }
}

class MemoryJournal : Journal {
    val lines = mutableListOf<String>()
    override fun log(event: String, data: Map<String, Any?>) {
        synchronized(lines) { lines += "$event $data" }
    }
}
