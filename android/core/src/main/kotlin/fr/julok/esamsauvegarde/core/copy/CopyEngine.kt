package fr.julok.esamsauvegarde.core.copy

import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.ProgressListener
import fr.julok.esamsauvegarde.core.storage.AppendOnlyFolder
import fr.julok.esamsauvegarde.core.storage.IncompleteFile
import fr.julok.esamsauvegarde.core.storage.ReadableFile
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.core.storage.VerificationChannel
import java.security.MessageDigest

/** Suit l'essai. Une erreur dans ces méthodes n'arrête pas la copie. */
interface CopyListener : ProgressListener {
    fun onStep(step: CopyStep) = Unit
}

/**
 * Copie un fichier et le relit en entier avant de lui donner son nom définitif.
 * Les méthodes bloquent le fil appelant et ne lèvent jamais d'exception.
 */
class CopyEngine(private val settings: CopySettings = CopySettings()) {

    fun copy(
        source: ReadableFile,
        folder: AppendOnlyFolder,
        finalName: String,
        cancel: CancelSignal,
        listener: CopyListener,
    ): CopyResult = CopyAttempt(source, folder, finalName, cancel, SafeListener(listener)).execute()

    /**
     * Relit une copie déjà faite. [unpluggedSince] : le SSD a réellement été débranché depuis la
     * copie, donc la mémoire du téléphone ne contient plus le fichier.
     */
    fun recheck(
        open: () -> VerificationChannel,
        expectedSize: Long,
        expectedSha256: String,
        unpluggedSince: Boolean,
        cancel: CancelSignal,
        listener: CopyListener,
    ): RecheckResult {
        val recorder = Recorder(CopyReport(size = expectedSize))
        val safe = SafeListener(listener)
        return try {
            safe.onStep(CopyStep.VERIFYING)
            verify(Pipeline(settings), open, expectedSize, expectedSha256, cancel, safe, recorder)
            val proven = unpluggedSince || ReadProof.isFromDevice(expectedSize, recorder.report.bytesFromDevice)
            RecheckResult.Match(proven, recorder.report)
        } catch (_: CancelledException) {
            RecheckResult.Cancelled(recorder.report)
        } catch (error: Throwable) {
            RecheckResult.Failed(failure(CopyStep.VERIFYING, error), recorder.report)
        }
    }

    private inner class CopyAttempt(
        private val source: ReadableFile,
        private val folder: AppendOnlyFolder,
        private val finalName: String,
        private val cancel: CancelSignal,
        private val listener: SafeListener,
    ) {
        private val recorder = Recorder(CopyReport())
        private var step = CopyStep.OPENING
        private var file: IncompleteFile? = null

        fun execute(): CopyResult = try {
            run()
        } catch (_: CancelledException) {
            CopyResult.Cancelled(step, leftover(), recorder.report)
        } catch (error: Throwable) {
            CopyResult.Failed(failure(step, error), leftover(error), recorder.report)
        }

        private fun run(): CopyResult {
            enter(CopyStep.OPENING)
            // Réservés d'abord : un manque de mémoire ne doit rien laisser sur le SSD.
            val pipeline = Pipeline(settings)
            val sha256 = source.open().use { input ->
                val size = input.size
                recorder.update { copy(size = size) }
                if (size != source.declaredSize) {
                    throw MismatchException(FailureReason.SIZE_MISMATCH, StorageSide.SOURCE, "Taille réelle différente de la taille annoncée")
                }
                enter(CopyStep.CREATING)
                val created = folder.createFile(finalName).also { file = it }
                checkFreeSpace(created, size)

                enter(CopyStep.COPYING)
                val digest = MessageDigest.getInstance("SHA-256")
                created.openForWriting().use { output ->
                    var written = 0L
                    val hasher = Consumer("empreinte") { digest.update(it) }
                    val writer = Consumer("ecriture") { buffer ->
                        val length = buffer.remaining()
                        output.write(buffer)
                        if (buffer.hasRemaining()) {
                            throw StorageException(StorageSide.DESTINATION, StorageProblem.IO_ERROR, "Écriture incomplète")
                        }
                        written += length
                        listener.onProgress(Phase.COPY, written, size)
                    }
                    val started = System.nanoTime()
                    listener.onProgress(Phase.COPY, 0, size)
                    val result = pipeline.run(StorageSide.SOURCE, size, cancel, listOf(hasher, writer), input::read)
                    recorder.update {
                        copy(
                            bytesRead = result.bytesRead,
                            copyMs = millisSince(started),
                            readBusyMs = result.readNanos / NANOS_PER_MS,
                            hashBusyMs = hasher.busyNanos / NANOS_PER_MS,
                            writeBusyMs = writer.busyNanos / NANOS_PER_MS,
                        )
                    }
                    if (result.bytesRead != size || written != size) {
                        throw MismatchException(FailureReason.SIZE_MISMATCH, StorageSide.SOURCE, "Lecture terminée avant la fin du fichier")
                    }
                    enter(CopyStep.SYNCING)
                    val syncStarted = System.nanoTime()
                    output.sync()
                    recorder.update { copy(syncMs = millisSince(syncStarted)) }
                }
                digest.digest().toHex()
            }
            recorder.update { copy(sha256 = sha256) }
            val size = checkNotNull(recorder.report.size)
            val created = checkNotNull(file)

            enter(CopyStep.VERIFYING)
            verify(pipeline, created::openForVerification, size, sha256, cancel, listener, recorder)

            enter(CopyStep.COMMITTING)
            val started = System.nanoTime()
            val name = created.commit()
            recorder.update { copy(commitMs = millisSince(started)) }
            return if (ReadProof.isFromDevice(size, recorder.report.bytesFromDevice)) {
                CopyResult.Verified(name, sha256, recorder.report)
            } else {
                CopyResult.MatchUnproven(name, sha256, recorder.report)
            }
        }

        /** Dernier point d'annulation avant chaque étape. L'étape ne change que si elle commence. */
        private fun enter(next: CopyStep) {
            if (cancel.isCancelled || Thread.currentThread().isInterrupted) throw CancelledException()
            step = next
            listener.onStep(next)
        }

        private fun checkFreeSpace(created: IncompleteFile, size: Long) {
            val free = created.freeBytes()
            recorder.update { copy(freeBytes = free) }
            if (free != null && free - settings.freeSpaceMargin < size) {
                throw StorageException(StorageSide.DESTINATION, StorageProblem.NO_SPACE, "Place insuffisante")
            }
        }

        private fun leftover(error: Throwable? = null): Leftover {
            val created = file ?: return Leftover.Nothing
            // Dès que le nom définitif est demandé, le contenu est vérifié : ne plus rien supprimer.
            if (step == CopyStep.COMMITTING) {
                return Leftover.VerifiedNotFinalized(
                    created.temporaryName, finalName,
                    ReadProof.isFromDevice(recorder.report.size ?: 0, recorder.report.bytesFromDevice),
                )
            }
            val deleted = try {
                created.discard()
            } catch (_: Throwable) {
                false
            }
            // SSD en panne ou arraché : l'effacement a pu ne jamais atteindre le support.
            val ssdFailing = error is StorageException && error.side == StorageSide.DESTINATION &&
                (error.problem == StorageProblem.DISCONNECTED || error.problem == StorageProblem.IO_ERROR)
            return if (deleted && !ssdFailing) Leftover.Deleted else Leftover.Incomplete(created.temporaryName)
        }
    }

    /** Relecture complète. Lève une exception si le contenu n'est pas exactement celui attendu. */
    private fun verify(
        pipeline: Pipeline,
        open: () -> VerificationChannel,
        size: Long,
        sha256: String,
        cancel: CancelSignal,
        listener: SafeListener,
        recorder: Recorder,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        // Ouverture, lecture et compteur dans ce même fil : le compteur du système est par fil.
        open().use { input ->
            recorder.update { copy(verificationMethod = input.method) }
            if (input.size != size) {
                throw MismatchException(FailureReason.SIZE_MISMATCH, StorageSide.DESTINATION, "Taille relue différente")
            }
            val started = System.nanoTime()
            listener.onProgress(Phase.VERIFY, 0, size)
            val result = pipeline.run(
                StorageSide.DESTINATION, size, cancel,
                listOf(Consumer("controle") { digest.update(it) }),
                input::read,
            ) { listener.onProgress(Phase.VERIFY, it, size) }
            val fromDevice = try {
                input.bytesFromDevice()
            } catch (_: Exception) {
                null
            }
            recorder.update {
                copy(
                    bytesVerified = result.bytesRead,
                    verifyMs = millisSince(started),
                    verificationMethod = input.method,
                    bytesFromDevice = fromDevice,
                )
            }
            if (result.bytesRead != size) {
                throw MismatchException(FailureReason.SIZE_MISMATCH, StorageSide.DESTINATION, "Relecture incomplète")
            }
        }
        if (digest.digest().toHex() != sha256) {
            throw MismatchException(FailureReason.HASH_MISMATCH, StorageSide.DESTINATION, "Empreintes différentes")
        }
    }

    private fun failure(step: CopyStep, error: Throwable): CopyFailure {
        val defaultSide = when (step) {
            CopyStep.OPENING -> StorageSide.SOURCE
            else -> StorageSide.DESTINATION
        }
        return when (error) {
            is MismatchException ->
                CopyFailure(step, error.reason, error.side, StorageProblem.IO_ERROR, error.detail)
            is StorageException ->
                CopyFailure(step, FailureReason.STORAGE, error.side, error.problem, error.message.orEmpty(), error.cause)
            // Le message d'origine peut contenir un chemin : seul le type est gardé en clair.
            else -> CopyFailure(
                step, FailureReason.INTERNAL, defaultSide, StorageProblem.IO_ERROR,
                "Erreur imprévue (${error.javaClass.simpleName})", error,
            )
        }
    }

    private class MismatchException(val reason: FailureReason, val side: StorageSide, val detail: String) : Exception(detail)

    private class Recorder(var report: CopyReport) {
        inline fun update(change: CopyReport.() -> CopyReport) {
            report = report.change()
        }
    }

    /** Un défaut d'affichage ou de journal ne doit pas faire échouer une copie. */
    private class SafeListener(private val target: CopyListener) : CopyListener {
        override fun onStep(step: CopyStep) {
            runCatching { target.onStep(step) }
        }

        override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) {
            runCatching { target.onProgress(phase, bytesDone, bytesTotal) }
        }
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000L

        fun millisSince(startNanos: Long): Long = (System.nanoTime() - startNanos) / NANOS_PER_MS

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
