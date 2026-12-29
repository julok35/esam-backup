package fr.julok.esamsauvegarde.backup

import android.content.Context
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyMessages
import fr.julok.esamsauvegarde.copy.requireUsableVolumes
import fr.julok.esamsauvegarde.core.backup.BackupListener
import fr.julok.esamsauvegarde.core.backup.BackupProgress
import fr.julok.esamsauvegarde.core.backup.BackupReport
import fr.julok.esamsauvegarde.core.backup.BackupRunner
import fr.julok.esamsauvegarde.core.backup.BackupStatus
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.backup.CopyStage
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.presence.CopyInProgress
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.SplitFiles
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.RunSession
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Copie en cours, et copies terminées depuis l'ouverture de l'appli : l'index du SSD n'est réécrit que de temps en temps. */
internal data class CopyLive(val current: CopyInProgress? = null, val saved: List<IndexEntry> = emptyList())

/**
 * Sauvegarde décrite par [BackupMemory], dans le fil appelant. Un support débranché met en pause :
 * la suite repart toute seule à son retour, sans recopier ce qui est terminé.
 */
internal class BackupJob(
    private val context: Context,
    private val session: RunSession,
    private val cancel: CancelSignal,
    private val timedOut: () -> Boolean,
) {
    private val memory = BackupMemory(context)

    fun run() {
        val operation = memory.operation ?: return fail("Aucune sauvegarde à faire. Analysez d'abord la carte.")
        val supports = CopyMemory(context)
        val cardTree = supports.card ?: return fail("Choisissez d'abord la carte.")
        val ssdTree = supports.ssd ?: return fail("Choisissez d'abord le SSD.")
        val card = SdCard(context, cardTree)
        val ssd = SsdStore(context, ssdTree)
        var prepared: PreparedBackup? = BackupModel.takePrepared()
        while (true) {
            val lost: String = try {
                requireUsableVolumes(context.contentResolver, cardTree, ssdTree)?.let { return fail(it) }
                session.message("Lecture de la carte")
                val current = prepared ?: PreparedBackup.prepare(card, ssd, System.currentTimeMillis()) { cancel.isCancelled }
                prepared = null
                if (!cancel.isCancelled && current.fingerprint.id != operation.fingerprint) {
                    return fail("Ce n'est pas la carte de départ. Remettez-la, puis appuyez sur « Reprendre ».")
                }
                session.message("Sauvegarde dans « ${operation.target.intervention} »")
                val report = BackupRunner(card, ssd, operation.target, operation.startedAt, cancel, listener).run(current)
                if (report.status != BackupStatus.CARD_LOST && report.status != BackupStatus.SSD_LOST) {
                    return close(operation, current, report, ssd)
                }
                report.message
            } catch (e: StorageException) {
                session.log("backup_error", mapOf("side" to e.side.name, "problem" to e.problem.name, "detail" to e.message))
                if (e.problem == StorageProblem.ACCESS_LOST || card.isReachable() && ssd.isReachable()) {
                    return fail(CopyMessages.problem(e.side, e.problem))
                }
                CopyMessages.problem(e.side, e.problem)
            }
            if (!waitForSupports(lost, card, ssd)) {
                val text = if (cancel.isCancelled) stopText else "$lost Puis appuyez sur « Reprendre »."
                return session.finish(if (cancel.isCancelled) RunOutcome.CANCELLED else RunOutcome.INTERRUPTED, text)
            }
        }
    }

    private val listener = object : BackupListener {
        override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = session.onProgress(phase, bytesDone, bytesTotal)
        override fun log(event: String, data: Map<String, Any?>) = session.log(event, data)

        override fun onSaved(entry: IndexEntry) = mutableLive.update { it.copy(saved = it.saved + entry) }

        private var lastMs = 0L

        /** Appelé à chaque tampon : l'écran n'en a pas besoin plus de quelques fois par seconde. */
        override fun onBackup(progress: BackupProgress) {
            val current = if (progress.stage == CopyStage.DONE) null else CopyInProgress(progress.path, progress.stage)
            mutableLive.update { if (it.current == current) it else it.copy(current = current) }
            val now = System.nanoTime() / NANOS_PER_MS
            if (now - lastMs < SCREEN_PERIOD_MS && progress.workDone < progress.work) return
            lastMs = now
            session.overall(Overall(progress.workDone, progress.work, progress.text))
        }
    }

    /** Vrai quand la carte et le SSD répondent de nouveau. */
    private fun waitForSupports(reason: String, card: SdCard, ssd: SsdStore): Boolean {
        session.message(reason)
        session.onProgress(Phase.WAITING, 0, 0)
        RunNotifications.actionNeeded(context, RunKind.BACKUP, reason)
        var waited = 0L
        while (waited < MAX_WAIT_MS && !cancel.isCancelled) {
            Thread.sleep(POLL_MS)
            waited += POLL_MS
            if (card.isReachable() && ssd.isReachable()) {
                session.log("supports_back", mapOf("waited_ms" to waited))
                RunNotifications.clearFinished(context)
                return true
            }
        }
        return false
    }

    private fun close(operation: Operation, prepared: PreparedBackup, report: BackupReport, ssd: SsdStore) {
        val finished = report.status == BackupStatus.COMPLETE || report.status == BackupStatus.INCOMPLETE
        val folder = operation.target.path.joinToString("/") + "/"
        val (here, elsewhere) = report.saved.partition { it.path.startsWith(folder) }
        var safety = CardSafety(
            complete = report.status == BackupStatus.COMPLETE, saved = report.saved.size,
            older = if (operation.olderSafe) 0 else elsewhere.distinctBy { it.sha256 }.size,
        )
        var problem: String? = null
        var batchAtMs: Long? = null
        var hashes = emptySet<String>()
        if (finished && operation.send && here.isNotEmpty()) {
            try {
                val plan = plan(operation, here.distinctBy { it.path }, ssd)
                safety = safety.copy(toSend = plan.files.size)
                hashes = plan.files.mapNotNullTo(HashSet()) { it.sha256 }
                batchAtMs = queue(plan)
            } catch (_: StorageException) {
                problem = "L'envoi n'a pas pu être préparé. Relancez « Sauvegarder et envoyer » : rien ne sera recopié."
            } catch (_: IOException) {
                problem = "L'envoi n'a pas pu être mis en file. Relancez « Sauvegarder et envoyer » : rien ne sera recopié."
            }
        }
        if (finished) {
            memory.operation = operation.copy(cardId = prepared.known?.id ?: prepared.fingerprint.id, safety = safety, batchAtMs = batchAtMs, hashes = hashes)
        }
        val text = listOfNotNull(
            if (report.status == BackupStatus.CANCELLED) stopText else report.message,
            report.incompleteFlights.takeIf { it.isNotEmpty() }?.joinToString(". ", postfix = "."),
            report.failed.firstOrNull()?.let { "${it.name} : ${it.reason}" },
            report.warnings.takeIf { it.isNotEmpty() }?.joinToString(" "),
            if (report.status == BackupStatus.COMPLETE) "Vous pouvez retirer la carte, à l'arrêt." else null,
            if (batchAtMs != null) "L'envoi vers Drive commence : gardez le SSD branché." else null,
            problem,
            safety.advice,
        ).joinToString(" ")
        val outcome = when {
            report.status == BackupStatus.COMPLETE -> RunOutcome.VERIFIED
            report.status == BackupStatus.CANCELLED -> if (timedOut()) RunOutcome.INTERRUPTED else RunOutcome.CANCELLED
            report.failed.isEmpty() && report.unreadable.isEmpty() && report.left.isEmpty() -> RunOutcome.MATCH_UNPROVEN
            else -> RunOutcome.PARTIAL
        }
        session.finish(outcome, text)
    }

    /** Les fichiers de cette intervention, avec l'empreinte calculée à la lecture de la carte. */
    private fun plan(operation: Operation, entries: List<IndexEntry>, ssd: SsdStore): SendPlan {
        val target = operation.target
        return SendPlan(
            target.intervention,
            entries.map { entry ->
                val parts = ssd.stored(entry) ?: throw StorageException(
                    StorageSide.DESTINATION, StorageProblem.DISCONNECTED, "fichier copié introuvable",
                )
                PlannedFile(
                    listOf(target.intervention, target.source), entry.path.substringAfterLast('/'),
                    parts.map { SourcePart(it.id, it.size) }, entry.size,
                    // Date du fichier sur le SSD : inchangée, elle évite de le relire avant l'envoi.
                    parts.mapNotNull { it.lastModified }.maxOrNull(),
                    SplitFiles.mimeType(entry.name), entry.sha256,
                )
            },
        )
    }

    /** Date du lot créé, ou null si tout attendait déjà dans la file. */
    private fun queue(plan: SendPlan): Long? {
        val year = DriveSettingsStore.get(context).settings.value.folder ?: throw IOException("Drive non connecté")
        val queue = QueueStore.get(context)
        val batch = queue.add(plan, TargetFolder(year.id, year.name), System.currentTimeMillis()) ?: return null
        // Android n'accepte un nouvel envoi que si l'appli est visible : celui posé au départ attend déjà.
        if (!SendJobService.isPending(context) && !SendJobService.running.value && !SendJobService.schedule(context, queue)) {
            RunNotifications.actionNeeded(context, RunKind.QUEUE, "Ouvrez l'appli, onglet Envoi, et appuyez sur « Reprendre » pour lancer l'envoi.")
        }
        return batch.createdAtMs
    }

    private val stopText: String
        get() = if (timedOut()) "Android a arrêté la sauvegarde : durée permise dépassée. Appuyez sur « Reprendre » plus tard."
        else "Sauvegarde arrêtée. « Reprendre » copiera la suite, sans recommencer."

    private fun fail(message: String) = session.finish(RunOutcome.FAILED, message)

    companion object {
        private const val NANOS_PER_MS = 1_000_000L
        private const val SCREEN_PERIOD_MS = 250L
        private const val POLL_MS = 3_000L
        private val MAX_WAIT_MS = TimeUnit.MINUTES.toMillis(30)
        private val mutableLive = MutableStateFlow(CopyLive())

        /** Pour les voyants de l'onglet Fichiers. */
        val live: StateFlow<CopyLive> = mutableLive.asStateFlow()
    }
}
