package fr.julok.esamsauvegarde.copy

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.copy.CopyEngine
import fr.julok.esamsauvegarde.core.copy.CopyFailure
import fr.julok.esamsauvegarde.core.copy.CopyListener
import fr.julok.esamsauvegarde.core.copy.CopyReport
import fr.julok.esamsauvegarde.core.copy.CopyResult
import fr.julok.esamsauvegarde.core.copy.CopySettings
import fr.julok.esamsauvegarde.core.copy.CopyStep
import fr.julok.esamsauvegarde.core.copy.FailureReason
import fr.julok.esamsauvegarde.core.copy.Leftover
import fr.julok.esamsauvegarde.core.copy.RecheckResult
import fr.julok.esamsauvegarde.core.metrics.ProgressListener
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.RunSession
import java.io.FileNotFoundException
import java.time.LocalDateTime

/** Déroule un essai dans le fil appelant, le note au journal et enregistre son résultat. */
internal class CopyRunner(
    context: Context,
    private val session: RunSession,
    private val cancel: CancelSignal,
    private val timedOut: () -> Boolean,
) {
    private val resolver = context.contentResolver
    private val memory = CopyMemory(context)
    private val settings = CopySettings()

    fun copy(video: CardVideo) = guarded {
        session.log(
            "copy_start",
            mapOf(
                "declaredSize" to video.size,
                "bufferSize" to settings.bufferSize,
                "bufferCount" to settings.bufferCount,
            ),
        )
        val card = memory.card ?: return@guarded refuse("Choisissez d'abord la carte.")
        val ssd = memory.ssd ?: return@guarded refuse("Choisissez d'abord le SSD.")
        session.message("Vérification des supports")
        requireUsableVolumes(resolver, card, ssd)?.let { return@guarded refuse(it) }
        if (cancel.isCancelled) return@guarded finishCancelled("")

        val folder = Ssd(resolver, ssd).createEssayFolder(LocalDateTime.now())
        // Noté avant la création : si l'appli est tuée, le prochain lancement saura le dire.
        folder.files.onCreating = { memory.pending = PendingCopy(folder.path, it) }
        val result = CopyEngine(settings).copy(
            Card(resolver, card).file(video), folder.files, video.name, cancel, listener("Copie vers le SSD"),
        )
        logReport("copy_end", result.report)
        val file = folder.files.finishedFile
        when (result) {
            is CopyResult.Verified -> {
                remember(file, result.finalName, result.report, result.sha256, ssd.volumeId())
                finish(RunOutcome.VERIFIED, "Copie vérifiée : « ${result.finalName} » est dans ${folder.path}, " +
                    "identique à l'original et relue sur le SSD. ${CopyMessages.KEEP_CARD}")
            }
            is CopyResult.MatchUnproven -> {
                remember(file, result.finalName, result.report, result.sha256, ssd.volumeId())
                finish(RunOutcome.MATCH_UNPROVEN, "${CopyMessages.UNPROVEN} Fichier : « ${result.finalName} », dans ${folder.path}. ${CopyMessages.KEEP_CARD}")
            }
            is CopyResult.Cancelled -> {
                logLeftover(result.leftover)
                settlePending(result.leftover)
                finishCancelled(CopyMessages.leftover(result.leftover, folder.path))
            }
            is CopyResult.Failed -> {
                logFailure(result.failure)
                logLeftover(result.leftover)
                settlePending(result.leftover)
                val bothGone = result.failure.reason == FailureReason.STORAGE &&
                    result.failure.side == StorageSide.SOURCE && !isReachable(ssd)
                val cause = if (bothGone) CopyMessages.BOTH_GONE else CopyMessages.failure(result.failure)
                fail(cause + CopyMessages.leftover(result.leftover, folder.path))
            }
        }
    }

    fun recheck() = guarded {
        val done = memory.done ?: return@guarded refuse("Aucune copie à contrôler. Faites d'abord une copie.")
        session.log("recheck_start", mapOf("size" to done.size, "unpluggedSince" to done.unpluggedSince))
        val result = CopyEngine(settings).recheck(
            open = {
                DeviceReader.open("accès standard") {
                    resolver.openFileDescriptor(done.file, "r") ?: throw FileNotFoundException()
                }.also {
                    // La lecture a commencé et remet le fichier en mémoire : un prochain contrôle
                    // demandera un nouveau débranchement. Un essai SSD encore débranché ne compte pas.
                    if (done.unpluggedSince) memory.setUnplugged(false)
                }
            },
            expectedSize = done.size,
            expectedSha256 = done.sha256,
            unpluggedSince = done.unpluggedSince,
            cancel = cancel,
            listener = listener("Contrôle"),
        )
        logReport("recheck_end", result.report)
        when (result) {
            is RecheckResult.Match -> if (result.proven) {
                finish(RunOutcome.VERIFIED, "« ${done.name} » a été relu sur le SSD : il est identique à l'original. ${CopyMessages.KEEP_CARD}")
            } else {
                finish(RunOutcome.MATCH_UNPROVEN, "Fichier identique, mais l'appli n'a pas vu le SSD se débrancher " +
                    "depuis la dernière lecture. Laissez l'appli ouverte, débranchez puis rebranchez le SSD, et recommencez.")
            }
            is RecheckResult.Cancelled -> finishCancelled("")
            is RecheckResult.Failed -> {
                logFailure(result.failure)
                val ssd = memory.ssd
                val fileMissing = result.failure.problem == StorageProblem.DISCONNECTED &&
                    result.failure.reason == FailureReason.STORAGE && ssd != null &&
                    ssd.volumeId().equals(done.volume, ignoreCase = true) && isReachable(ssd)
                fail(if (fileMissing) CopyMessages.copyMissing(done.name) else CopyMessages.failure(result.failure))
            }
        }
    }

    /** Vrai si le dossier choisi répond et n'est pas vide : Android rend une liste vide pour un support retiré. */
    private fun isReachable(tree: Uri): Boolean = try {
        Documents.children(resolver, tree, DocumentsContract.getTreeDocumentId(tree), StorageSide.DESTINATION).isNotEmpty()
    } catch (_: StorageException) {
        false
    }

    private fun guarded(block: () -> Unit) = try {
        block()
    } catch (error: StorageException) {
        session.log("copy_error", mapOf("side" to error.side.name, "problem" to error.problem.name, "detail" to error.message))
        fail(CopyMessages.problem(error.side, error.problem))
    }

    private fun listener(copyLabel: String) = object : CopyListener, ProgressListener by session {
        override fun onStep(step: CopyStep) {
            session.log("copy_step", mapOf("step" to step.name))
            session.message(
                when (step) {
                    CopyStep.OPENING, CopyStep.CREATING -> "Préparation"
                    CopyStep.COPYING -> copyLabel
                    CopyStep.SYNCING -> "Enregistrement sur le SSD"
                    CopyStep.VERIFYING -> "Relecture de contrôle"
                    CopyStep.COMMITTING -> "Nom définitif"
                },
            )
        }
    }

    private fun remember(file: Uri?, name: String, report: CopyReport, sha256: String, volume: String) {
        memory.pending = null
        if (file != null) {
            memory.done = DoneCopy(
                file, name, checkNotNull(report.size), sha256, System.currentTimeMillis(), volume, unpluggedSince = false,
            )
        }
    }

    /** Garde la note seulement s'il reste quelque chose d'incomplet sur le SSD. */
    private fun settlePending(leftover: Leftover) {
        if (leftover is Leftover.Deleted) memory.pending = null
    }

    private fun refuse(message: String) {
        session.log("copy_refused")
        fail(message)
    }

    private fun fail(message: String) {
        CopyModel.error(message)
        finish(RunOutcome.FAILED, message)
    }

    private fun finishCancelled(leftover: String) = if (timedOut()) {
        fail("Android a arrêté l'essai : la durée permise est dépassée. Recommencez plus tard.$leftover")
    } else {
        finish(RunOutcome.CANCELLED, "Essai annulé.$leftover")
    }

    private fun finish(outcome: RunOutcome, message: String) {
        session.log("copy_outcome", mapOf("outcome" to outcome.name))
        session.finish(outcome, message)
    }

    private fun logReport(event: String, report: CopyReport) = session.log(
        event,
        mapOf(
            "size" to report.size,
            "bytesRead" to report.bytesRead,
            "bytesVerified" to report.bytesVerified,
            "sha256" to report.sha256,
            "freeBytes" to report.freeBytes,
            "copyMs" to report.copyMs,
            "copyBytesPerSecond" to speed(report.bytesRead, report.copyMs),
            "syncMs" to report.syncMs,
            "verifyMs" to report.verifyMs,
            "verifyBytesPerSecond" to speed(report.bytesVerified, report.verifyMs),
            "commitMs" to report.commitMs,
            "readBusyMs" to report.readBusyMs,
            "hashBusyMs" to report.hashBusyMs,
            "writeBusyMs" to report.writeBusyMs,
            "verificationMethod" to report.verificationMethod,
            "bytesFromDevice" to report.bytesFromDevice,
        ),
    )

    private fun logFailure(failure: CopyFailure) = session.log(
        "copy_error",
        mapOf(
            "step" to failure.step.name,
            "reason" to failure.reason.name,
            "side" to failure.side.name,
            "problem" to failure.problem.name,
            "detail" to failure.detail,
        ),
    )

    private fun logLeftover(leftover: Leftover) =
        session.log("copy_leftover", mapOf("state" to leftover.javaClass.simpleName))

    private fun speed(bytes: Long?, millis: Long?): Long? =
        if (bytes == null || millis == null || millis <= 0) null else bytes * 1000 / millis
}
