package fr.julok.esamsauvegarde.copy

import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import fr.julok.esamsauvegarde.core.copy.CopySettings.Companion.ALIGNMENT
import fr.julok.esamsauvegarde.core.copy.ReadProof
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.core.storage.VerificationChannel
import fr.julok.esamsauvegarde.core.storage.WriteChannel
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

private fun ParcelFileDescriptor.realSize(): Long = Os.fstat(fileDescriptor).st_size

private fun ParcelFileDescriptor.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // Rien à perdre à la fermeture d'un fichier seulement lu.
    }
}

/** Lecture simple d'un fichier de la carte. */
internal class DescriptorReader(
    private val descriptor: ParcelFileDescriptor,
    private val side: StorageSide,
) : ReadChannel {
    override val size: Long = try {
        storageCall(side, "taille") { descriptor.realSize() }
    } catch (error: StorageException) {
        descriptor.closeQuietly()
        throw error
    }

    override fun read(buffer: ByteBuffer): Int = storageCall(side, "lecture") {
        val position = buffer.position()
        val count = Os.read(descriptor.fileDescriptor, buffer)
        buffer.position(position + count)
        if (count == 0 && buffer.hasRemaining()) -1 else count
    }

    override fun seek(position: Long) = storageCall(side, "positionnement") {
        Os.lseek(descriptor.fileDescriptor, position, OsConstants.SEEK_SET)
        Unit
    }

    override fun close() = descriptor.closeQuietly()
}

/** Écriture dans un fichier que l'appli vient de créer, encore vide. */
internal class DescriptorWriter(private val descriptor: ParcelFileDescriptor) : WriteChannel {
    private val side = StorageSide.DESTINATION
    private var closed = false

    init {
        try {
            storageCall(side, "ouverture en écriture") {
                if (descriptor.realSize() != 0L) {
                    throw StorageException(side, StorageProblem.NAME_TAKEN, "Le fichier créé n'est pas vide")
                }
            }
        } catch (error: StorageException) {
            descriptor.closeQuietly()
            throw error
        }
    }

    override fun write(buffer: ByteBuffer) = storageCall(side, "écriture") {
        while (buffer.hasRemaining()) {
            val position = buffer.position()
            val count = Os.write(descriptor.fileDescriptor, buffer)
            if (count <= 0) throw StorageException(side, StorageProblem.IO_ERROR, "écriture : aucun octet accepté")
            buffer.position(position + count)
        }
    }

    override fun sync() = storageCall(side, "enregistrement") { Os.fsync(descriptor.fileDescriptor) }

    override fun close() {
        if (closed) return
        closed = true
        storageCall(side, "fermeture") { descriptor.close() }
    }
}

/**
 * Relecture d'un fichier du SSD, sans passer par la mémoire du téléphone quand c'est possible.
 * La méthode demandée ne prouve rien : seul le compteur du système dit ce qui vient du support.
 * Ouvrir, lire et consulter le compteur depuis un seul et même fil.
 */
internal class DeviceReader private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val origin: String,
) : VerificationChannel {
    private val side = StorageSide.DESTINATION
    private val fd get() = descriptor.fileDescriptor
    private var direct = false
    private var position = 0L
    private var countAtStart: Long? = null

    override val size: Long = descriptor.realSize()

    /** Vrai si un premier essai de lecture a été compté par le système comme venant du support. */
    var firstReadProven = false
        private set

    override val method: String
        get() = (if (direct) "O_DIRECT" else "lecture ordinaire") + ", $origin" +
            (if (countAtStart == null) ", compteur illisible" else "")

    private fun prepare() {
        allowOwnCounters()
        Os.fsync(fd)
        direct = setDirect(true)
        val before = deviceBytesOfThisThread()
        val probe = ByteBuffer.allocateDirect(PROBE_SIZE + ALIGNMENT).alignedSlice(ALIGNMENT)
        probe.limit(PROBE_SIZE)
        val count = try {
            Os.pread(fd, probe, 0)
        } catch (error: ErrnoException) {
            if (!direct || error.errno != OsConstants.EINVAL) throw error
            leaveDirect()
            probe.clear().limit(PROBE_SIZE)
            Os.pread(fd, probe, 0)
        }
        val after = deviceBytesOfThisThread()
        firstReadProven = before != null && after != null && ReadProof.isFromDevice(count.toLong(), after - before)
        // En lecture directe, le début sera redemandé au support : ne pas le compter deux fois. En lecture
        // ordinaire, il est déjà en mémoire et ne sera plus compté : garder cet essai dans le total.
        countAtStart = if (direct) after else before
    }

    private fun setDirect(enabled: Boolean): Boolean = try {
        val flags = Os.fcntlInt(fd, OsConstants.F_GETFL, 0)
        Os.fcntlInt(fd, OsConstants.F_SETFL, if (enabled) flags or O_DIRECT else flags and O_DIRECT.inv())
        Os.fcntlInt(fd, OsConstants.F_GETFL, 0) and O_DIRECT != 0
    } catch (_: ErrnoException) {
        false
    }

    private fun leaveDirect() {
        if (setDirect(false)) throw StorageException(side, StorageProblem.IO_ERROR, "relecture : mode direct bloqué")
        direct = false
    }

    override fun read(buffer: ByteBuffer): Int = storageCall(side, "relecture") {
        if (position >= size) {
            // Une lecture directe n'est pas permise à une position non alignée : comparer la taille.
            if (descriptor.realSize() != size) {
                throw StorageException(side, StorageProblem.IO_ERROR, "relecture : taille modifiée")
            }
            return@storageCall -1
        }
        // Une lecture courte avant la fin du fichier laisse une position non alignée.
        if (direct && (position % ALIGNMENT != 0L || buffer.remaining() % ALIGNMENT != 0)) leaveDirect()
        val start = buffer.position()
        val count = try {
            Os.pread(fd, buffer, position)
        } catch (error: ErrnoException) {
            if (!direct || error.errno != OsConstants.EINVAL) throw error
            leaveDirect()
            buffer.position(start)
            Os.pread(fd, buffer, position)
        }
        buffer.position(start + count)
        position += count
        if (count == 0) -1 else count
    }

    override fun seek(position: Long) {
        this.position = position
    }

    override fun bytesFromDevice(): Long? {
        val start = countAtStart ?: return null
        return deviceBytesOfThisThread()?.minus(start)
    }

    override fun close() = descriptor.closeQuietly()

    companion object {
        private const val PROBE_SIZE = 1024 * 1024

        /** Non publié par Android. La valeur dépend du processeur (fcntl.h du noyau). */
        private val O_DIRECT: Int = if (Build.SUPPORTED_ABIS.first().startsWith("x86")) 0x4000 else 0x10000

        fun open(origin: String, openDescriptor: () -> ParcelFileDescriptor): DeviceReader =
            storageCall(StorageSide.DESTINATION, "ouverture pour relecture") {
                val descriptor = openDescriptor()
                try {
                    DeviceReader(descriptor, origin).apply { prepare() }
                } catch (error: Throwable) {
                    descriptor.closeQuietly()
                    throw error
                }
            }

        /** Accès standard, ou accès direct si le premier ne prouve pas que les octets viennent du support. */
        fun best(expected: Long, descriptor: (mode: String) -> ParcelFileDescriptor): DeviceReader {
            val first = open("accès standard") { descriptor("r") }
            if (first.firstReadProven && first.size == expected) return first
            val second = try {
                open("accès direct") { descriptor("rw") }
            } catch (_: StorageException) {
                return first
            }
            val better = second.size == expected && (second.firstReadProven || first.size != expected)
            return if (better) second.also { first.close() } else first.also { second.close() }
        }

        /**
         * Dans une version publiée, Android réserve à l'administrateur les compteurs de l'appli sur
         * elle-même. Cet appel rend à l'appli la lecture de ses propres compteurs, et rien d'autre :
         * une autre appli n'y gagne aucun accès. Un refus laisse la preuve inconnue.
         */
        private fun allowOwnCounters() {
            try {
                Os.prctl(OsConstants.PR_SET_DUMPABLE, 1, 0, 0, 0)
            } catch (_: ErrnoException) {
                // Le compteur restera illisible, et l'appli ne parlera pas de réussite.
            }
        }

        /** Octets demandés au support par le fil courant, ou null si le téléphone ne le dit pas. */
        private fun deviceBytesOfThisThread(): Long? = try {
            File("/proc/thread-self/io").readLines()
                .firstOrNull { it.startsWith("read_bytes:") }
                ?.substringAfter(':')?.trim()?.toLongOrNull()
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
