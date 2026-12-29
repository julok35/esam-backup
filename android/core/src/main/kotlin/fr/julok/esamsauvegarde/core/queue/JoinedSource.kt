package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.UploadSource
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import java.nio.ByteBuffer

/** Morceaux d'une vidéo découpée, lus bout à bout comme un seul fichier. */
class JoinedSource(override val name: String, private val parts: List<UploadSource>) : UploadSource {
    init {
        require(parts.isNotEmpty())
    }

    override val declaredSize: Long get() = parts.sumOf { it.declaredSize }

    /** Null dès qu'une date manque : l'empreinte sera alors toujours recalculée. */
    override fun lastModified(): Long? = parts.map { it.lastModified() ?: return null }.max()

    override fun open(): ReadChannel = Joined()

    private inner class Joined : ReadChannel {
        /** Taille de chaque morceau au moment de l'ouverture. */
        private val sizes = parts.map { part -> part.declaredSize }
        private var index = 0
        private var current: ReadChannel? = null

        override val size: Long = sizes.sum()

        override fun read(buffer: ByteBuffer): Int {
            while (index < parts.size) {
                val channel = current ?: openPart(0)
                val read = channel.read(buffer)
                if (read >= 0) return read
                closeCurrent()
                index++
            }
            return -1
        }

        override fun seek(position: Long) {
            require(position in 0..size)
            closeCurrent()
            var left = position
            index = 0
            while (index < parts.size && left >= sizes[index]) left -= sizes[index++]
            if (index < parts.size) openPart(left)
        }

        private fun openPart(offset: Long): ReadChannel {
            val channel = parts[index].open()
            current = channel
            if (offset > 0) channel.seek(offset)
            return channel
        }

        private fun closeCurrent() {
            current?.close()
            current = null
        }

        override fun close() = closeCurrent()
    }
}
