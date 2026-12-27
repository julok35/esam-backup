package fr.julok.esamsauvegarde.core.copy

import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Demande d'arrêt, prise en compte entre deux tampons. Utilisable depuis n'importe quel fil. */
class CancelSignal {
    private val requested = AtomicBoolean(false)

    val isCancelled: Boolean get() = requested.get()

    fun cancel() = requested.set(true)
}

/** Réglages des tampons. La taille est un multiple de 4096, exigé par la lecture directe du SSD. */
data class CopySettings(
    val bufferSize: Int = 4 * 1024 * 1024,
    val bufferCount: Int = 6,
    /** Place à laisser libre sur le SSD, en plus du fichier. */
    val freeSpaceMargin: Long = 64L * 1024 * 1024,
) {
    init {
        require(bufferSize > 0 && bufferSize % ALIGNMENT == 0) { "Taille de tampon non alignée" }
        require(bufferCount >= 2) { "Il faut au moins deux tampons" }
        require(freeSpaceMargin >= 0) { "Marge négative" }
    }

    companion object {
        const val ALIGNMENT = 4096
    }
}

/** Traitement d'un tampon par un fil dédié. */
internal class Consumer(val name: String, val accept: (ByteBuffer) -> Unit) {
    /** Temps passé à travailler, sans les attentes : montre qui ralentit les autres. */
    @Volatile
    var busyNanos: Long = 0
        internal set
}

internal class PipelineResult(val bytesRead: Long, val readNanos: Long)

internal class CancelledException : Exception()

/**
 * Lit dans le fil appelant et distribue chaque tampon à des consommateurs, chacun dans son fil.
 * Un tampon n'est relu qu'une fois rendu par tous. Aucune attente n'est illimitée : chacun
 * vérifie régulièrement si un autre a échoué ou si l'arrêt est demandé.
 */
internal class Pipeline(private val settings: CopySettings) {
    private class Slot(val buffer: ByteBuffer, consumers: Int) {
        val views: List<ByteBuffer> = List(consumers) { buffer.duplicate() }
        val pending = AtomicInteger()
    }

    private val storage: List<ByteBuffer> = List(settings.bufferCount) { allocateAligned(settings.bufferSize) }

    /**
     * Lit jusqu'à la fin du fichier. Refuse tout octet au-delà de [expectedSize] avant de le
     * transmettre. Ne rend la main qu'une fois tous les fils terminés.
     */
    fun run(
        side: StorageSide,
        expectedSize: Long,
        cancel: CancelSignal,
        consumers: List<Consumer>,
        read: (ByteBuffer) -> Int,
        onRead: (Long) -> Unit = {},
    ): PipelineResult {
        val stop = AtomicReference<Throwable?>(null)
        val end = Slot(EMPTY, 0)
        val free = ArrayBlockingQueue<Slot>(settings.bufferCount)
        storage.forEach { free.add(Slot(it, consumers.size)) }
        // Une place de plus pour la marque de fin : un ajout ne peut jamais attendre.
        val queues = consumers.map { ArrayBlockingQueue<Slot>(settings.bufferCount + 1) }

        fun take(queue: ArrayBlockingQueue<Slot>): Slot? {
            while (true) {
                if (cancel.isCancelled) stop.compareAndSet(null, CancelledException())
                if (stop.get() != null) return null
                queue.poll(POLL_MS, TimeUnit.MILLISECONDS)?.let { return it }
            }
        }

        fun consume(index: Int) {
            val consumer = consumers[index]
            try {
                while (true) {
                    val slot = take(queues[index]) ?: return
                    if (slot === end) return
                    val started = System.nanoTime()
                    consumer.accept(slot.views[index])
                    consumer.busyNanos += System.nanoTime() - started
                    if (slot.pending.decrementAndGet() == 0) free.add(slot)
                }
            } catch (failure: Throwable) {
                stop.compareAndSet(null, failure)
            }
        }

        var total = 0L
        var readNanos = 0L
        val threads = ArrayList<Thread>(consumers.size)
        var interrupted = false
        try {
            consumers.indices.forEach { index ->
                val thread = Thread({ consume(index) }, THREAD_PREFIX + consumers[index].name)
                thread.isDaemon = true
                thread.start()
                threads += thread
            }
            var finished = false
            while (!finished) {
                val slot = take(free) ?: break
                val started = System.nanoTime()
                finished = fill(slot.buffer, side, read)
                readNanos += System.nanoTime() - started
                val length = slot.buffer.position()
                if (length > 0) {
                    total += length
                    if (total > expectedSize) {
                        throw StorageException(side, StorageProblem.IO_ERROR, "Fichier plus long que prévu")
                    }
                    slot.pending.set(consumers.size)
                    slot.views.forEachIndexed { index, view ->
                        view.clear().limit(length)
                        queues[index].add(slot)
                    }
                    onRead(total)
                }
            }
            if (finished) queues.forEach { it.add(end) }
        } catch (failure: Throwable) {
            val stopReason = if (failure is InterruptedException) CancelledException() else failure
            interrupted = failure is InterruptedException
            stop.compareAndSet(null, stopReason)
        }
        threads.forEach { thread ->
            while (thread.isAlive) {
                try {
                    thread.join()
                } catch (_: InterruptedException) {
                    // Rendre la main avant la fin du fil fermerait un fichier encore utilisé.
                    interrupted = true
                    stop.compareAndSet(null, CancelledException())
                }
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
        stop.get()?.let { throw it }
        return PipelineResult(total, readNanos)
    }

    /** Remplit le tampon malgré les lectures courtes. Vrai si la fin du fichier est atteinte. */
    private fun fill(buffer: ByteBuffer, side: StorageSide, read: (ByteBuffer) -> Int): Boolean {
        buffer.clear()
        var emptyReads = 0
        while (buffer.hasRemaining()) {
            val before = buffer.position()
            val count = read(buffer)
            if (count < 0) return true
            if (count == 0 && ++emptyReads >= MAX_EMPTY_READS) {
                throw StorageException(side, StorageProblem.IO_ERROR, "Le support ne donne plus de données")
            }
            if (count > 0) emptyReads = 0
            buffer.position(before + count)
        }
        return false
    }

    companion object {
        const val THREAD_PREFIX = "esam-copie-"
        private const val POLL_MS = 50L
        private const val MAX_EMPTY_READS = 100
        private val EMPTY: ByteBuffer = ByteBuffer.allocate(0)

        fun allocateAligned(size: Int): ByteBuffer {
            val slice = ByteBuffer.allocateDirect(size + CopySettings.ALIGNMENT)
                .alignedSlice(CopySettings.ALIGNMENT)
            return slice.limit(size).slice()
        }
    }
}
