// SSD simulé, fidèle étape par étape, avec un mouchard : chaque opération peut être celle où tout s'arrête.
package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.copy.TEMPORARY_SUFFIX
import fr.julok.esamsauvegarde.core.copy.ioError
import fr.julok.esamsauvegarde.core.storage.AppendOnlyFolder
import fr.julok.esamsauvegarde.core.storage.IncompleteFile
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.core.storage.VerificationChannel
import fr.julok.esamsauvegarde.core.storage.WriteChannel
import java.nio.ByteBuffer
import java.util.Collections

/** L'appli est tuée : plus rien ne répond, même pas pour faire le ménage. */
internal class Killed : Error("appli tuée")

private val SIDE = StorageSide.DESTINATION

internal class SteppedStore : BackupStore {
    /** Chemin complet depuis le dossier ESAM, et contenu. */
    val files = LinkedHashMap<String, ByteArray>()

    /** Noms provisoires notés sur le téléphone : ils survivent à une coupure. */
    val noted = LinkedHashSet<String>()

    /** Toute modification du SSD, dans l'ordre : « créer », « écrire », « nommer », « effacer », « système ». */
    val changes: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())

    /** Appelé avant chaque opération, avec son nom et son chemin. Peut débrancher, tuer ou lever une panne. */
    var before: (operation: String, path: String) -> Unit = { _, _ -> }
    @Volatile var plugged = true
    @Volatile var killed = false
    var free: Long? = null
    override var withdrawn: Set<String> = emptySet()

    private fun step(operation: String, path: String) {
        if (killed) throw Killed()
        before(operation, path)
        if (killed) throw Killed()
        if (!plugged) throw ioError(SIDE, StorageProblem.DISCONNECTED)
    }

    private fun join(path: List<String>) = path.joinToString("/")

    override fun list(path: List<String>): List<StoredEntry> {
        step("lister", join(path))
        val prefix = join(path) + "/"
        return files.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.groupBy { it.substringBefore('/') }.map { (name, below) ->
            val file = files["$prefix$name"].takeIf { below == listOf(name) }
            StoredEntry(name, file == null, file?.size?.toLong() ?: 0)
        }
    }

    override fun folder(path: List<String>): AppendOnlyFolder {
        step("dossier", join(path))
        return object : AppendOnlyFolder {
            override fun createFile(finalName: String): IncompleteFile {
                val folder = join(path)
                if (taken("$folder/$finalName")) throw ioError(SIDE, StorageProblem.NAME_TAKEN)
                val temporary = generateSequence(1) { it + 1 }
                    .map { if (it == 1) finalName + TEMPORARY_SUFFIX else "$finalName.$it$TEMPORARY_SUFFIX" }.first { !taken("$folder/$it") }
                noted += "$folder/$temporary"
                step("créer", "$folder/$temporary")
                files["$folder/$temporary"] = ByteArray(0)
                changes += "créer" to "$folder/$temporary"
                return NewFile("$folder/$temporary", "$folder/$finalName")
            }
        }
    }

    /** Comme exFAT : la casse ne distingue pas deux noms. */
    private fun taken(path: String) = files.keys.any { it.equals(path, ignoreCase = true) }

    private inner class NewFile(private val temporary: String, private val final: String) : IncompleteFile {
        private var committing = false
        override val temporaryName = temporary.substringAfterLast('/')

        override fun freeBytes(): Long? {
            step("place", temporary)
            return free
        }

        override fun openForWriting(): WriteChannel {
            step("ouvrir", temporary)
            return object : WriteChannel {
                override fun write(buffer: ByteBuffer) {
                    val bytes = ByteArray(buffer.remaining()).also(buffer::get)
                    // Un arrachement laisse souvent la moitié d'un tampon.
                    files[temporary] = files.getValue(temporary) + bytes.copyOf(bytes.size / 2)
                    step("écrire", temporary)
                    files[temporary] = files.getValue(temporary) + bytes.copyOfRange(bytes.size / 2, bytes.size)
                    changes += "écrire" to temporary
                }
                override fun sync() = step("enregistrer", temporary)
                override fun close() = step("fermer", temporary)
            }
        }

        override fun openForVerification(): VerificationChannel {
            step("ouvrir pour relire", temporary)
            return reader(temporary)
        }

        override fun commit(): String {
            committing = true
            step("nommer", temporary)
            check(!taken(final))
            files[final] = files.remove(temporary)!!
            changes += "nommer" to final
            // La panne peut aussi tomber juste après, avant que l'appli ne le sache.
            step("après nommer", final)
            noted -= temporary
            return final.substringAfterLast('/')
        }

        override fun discard(): Boolean {
            if (committing) return false
            step("effacer", temporary)
            files.remove(temporary)
            changes += "effacer" to temporary
            noted -= temporary
            return true
        }
    }

    private fun reader(path: String): VerificationChannel {
        val content = files.getValue(path)
        return object : VerificationChannel {
            private var position = 0
            override val size = content.size.toLong()
            override val method = "simulée"
            override fun bytesFromDevice() = position.toLong()
            override fun read(buffer: ByteBuffer): Int {
                step("relire", path)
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

    override fun reread(path: List<String>): VerificationChannel {
        step("rouvrir", join(path))
        return reader(join(path))
    }

    override fun readSystem(name: String): String? {
        step("lire système", name)
        return files["$SYSTEM/$name"]?.decodeToString()
    }

    /** Vidé puis réécrit, comme sur le téléphone : une coupure laisse un fichier vide ou tronqué. */
    override fun writeSystem(name: String, text: String) {
        step("système", name)
        val bytes = text.encodeToByteArray()
        files["$SYSTEM/$name"] = ByteArray(0)
        changes += "système" to "$SYSTEM/$name"
        step("système vidé", name)
        files["$SYSTEM/$name"] = bytes.copyOf(bytes.size / 2)
        step("système à moitié", name)
        files["$SYSTEM/$name"] = bytes
    }

    override fun cleanLeftovers() {
        step("ménage", "")
        for (path in noted.toList()) {
            step("effacer un reste", path)
            if (path in files) {
                files.remove(path)
                changes += "effacer" to path
            }
            noted -= path
        }
    }

    override fun freeBytes() = free

    override fun isReachable(): Boolean {
        if (killed) throw Killed()
        return plugged
    }

    companion object {
        const val SYSTEM = "_systeme"
    }
}
