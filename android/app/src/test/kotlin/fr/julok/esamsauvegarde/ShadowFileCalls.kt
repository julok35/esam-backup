package fr.julok.esamsauvegarde

import android.system.Os
import android.system.StructStat
import android.system.StructStatVfs
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * Appels de lecture et d'écriture que le simulateur ne fournit pas, rendus par Java. Ne dit rien de la
 * relecture « sans mémoire » du vrai téléphone : ici, elle n'est jamais prouvée.
 */
@Implements(Os::class)
class ShadowFileCalls {
    companion object {
        @JvmStatic @Implementation
        fun fstat(fd: FileDescriptor) =
            StructStat(0, 0, 0, 0, 0, 0, 0, FileInputStream(fd).channel.size(), 0L, 0L, 0L, 4096, 0)

        @JvmStatic @Implementation
        fun read(fd: FileDescriptor, buffer: ByteBuffer): Int = FileInputStream(fd).channel.read(buffer).coerceAtLeast(0)

        @JvmStatic @Implementation
        fun pread(fd: FileDescriptor, buffer: ByteBuffer, offset: Long): Int =
            FileInputStream(fd).channel.read(buffer, offset).coerceAtLeast(0)

        @JvmStatic @Implementation
        fun write(fd: FileDescriptor, buffer: ByteBuffer): Int = FileOutputStream(fd).channel.write(buffer)

        @JvmStatic @Implementation
        fun lseek(fd: FileDescriptor, offset: Long, whence: Int): Long = FileInputStream(fd).channel.position(offset).position()

        @JvmStatic @Implementation
        fun fsync(fd: FileDescriptor) = fd.sync()

        @JvmStatic @Implementation
        fun fcntlInt(fd: FileDescriptor, command: Int, argument: Int): Int = 0

        @JvmStatic @Implementation
        fun prctl(option: Int, arg2: Long, arg3: Long, arg4: Long, arg5: Long): Int = 0

        @JvmStatic @Implementation
        fun fstatvfs(fd: FileDescriptor) = StructStatVfs(4096, 4096, 1L shl 24, SimulatedRoom.blocks, SimulatedRoom.blocks, 0, 0, 0, 0, 0, 255)
    }
}

/** Place libre du SSD simulé, en blocs de 4096 octets. [FreshApp] la remet à sa valeur de départ. */
object SimulatedRoom {
    const val PLENTY = 1L shl 23

    @Volatile
    var blocks = PLENTY
}
