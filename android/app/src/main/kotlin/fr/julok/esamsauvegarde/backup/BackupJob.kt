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
import fr.julok.esamsauvegarde.core.journal.JournalEvents
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.presence.CopyInProgress
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.run.Lane
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.RunSession
import fr.julok.esamsauvegarde.send.QUEUE_CLOSED
import fr.julok.esamsauvegarde.send.QueueStore
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Copie en cours, et copies terminées depuis l'ouverture de l'appli : l'index du SSD n'est réécrit que de temps en temps. */
internal data class CopyLive(val current: CopyInProgress? = null, val saved: List<IndexEntry> = emptyList())

/** Où en est l'envoi à la fin de la copie. Le bilan à l'écran le dit autrement, car cela change ensuite. */
internal const val SEND_STARTS = "L'envoi vers Drive commence : gardez le SSD branché."
internal const val SEND_CONTINUES = "L'envoi vers Drive continue : gardez le SSD branché."

private const val SEND_LATER = "$QUEUE_CLOSED Libérez de la place dans le téléphone, puis analysez de nouveau cette carte : " +
    "l'envoi sera proposé, sans rien recopier."

/** Numéro de la fiche de cette carte sur le SSD. */
private val PreparedBackup.cardId get() = known?.id ?: fingerprint.id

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
        session.log(JournalEvents.CARD, mapOf("source" to operation.target.source))
        val feeder = QueueFeeder(context, operation, ssd, session)
        try {
            QueueStore.getOrNull(context)?.let { memory.distrustChanged(ssd, it.state.value) }
            feeder.open()
            copy(operation, card, ssd, feeder) { requireUsableVolumes(context.contentResolver, cardTree, ssdTree) }
        } finally {
            feeder.close()
        }
    }

    /** [volumeProblem] : ce qui empêche d'utiliser ces supports, ou null. */
    private fun copy(operation: Operation, card: SdCard, ssd: SsdStore, feeder: QueueFeeder, volumeProblem: () -> String?) {
        val listener = Listener(feeder)
        // Analyse ancienne : la carte a pu repartir dans l'appareil et revenir avec d'autres fichiers.
        var prepared: PreparedBackup? = BackupModel.takePrepared()?.takeIf { it.isFresh(System.currentTimeMillis()) }
        val interruptions = HashMap<String, Int>()
        // Débranchements de suite sans avoir touché un fichier : un dossier abîmé peut faire décrocher le lecteur à chaque lecture.
        var fruitless = 0
        var kept = 0
        while (true) {
            val lost: String = try {
                volumeProblem()?.let { return fail(it) }
                session.message("Lecture de la carte")
                val current = prepared ?: PreparedBackup.prepare(card, ssd, System.currentTimeMillis()) { cancel.isCancelled }
                prepared = null
                if (!cancel.isCancelled && current.fingerprint.id != operation.fingerprint) {
                    return fail("Ce n'est pas la carte de départ, ou son contenu a changé. Remettez la bonne carte et appuyez sur " +
                        "« Reprendre la sauvegarde », ou analysez celle-ci de nouveau.")
                }
                session.message("Sauvegarde dans « ${operation.target.intervention} »")
                val runner = BackupRunner(
                    card, ssd, operation.target, operation.startedAt, cancel, listener,
                    order = operation.order, interruptions = interruptions,
                )
                val report = runner.run(current)
                if (report.status != BackupStatus.CARD_LOST && report.status != BackupStatus.SSD_LOST) {
                    return close(operation, current, report, feeder)
                }
                report.interruptedOn?.let { interruptions.merge(it, 1, Int::plus) }
                fruitless = if (report.interruptedOn != null || report.saved.size > kept) 0 else fruitless + 1
                kept = maxOf(kept, report.saved.size)
                report.message
            } catch (e: StorageException) {
                session.log("backup_error", mapOf("side" to e.side.name, "problem" to e.problem.name, "detail" to e.message))
                if (e.problem == StorageProblem.ACCESS_LOST || card.isReachable() && ssd.isReachable()) {
                    return fail(CopyMessages.problem(e.side, e.problem))
                }
                fruitless++
                CopyMessages.problem(e.side, e.problem)
            }
            if (fruitless >= MAX_FRUITLESS) {
                session.log("backup_gave_up", mapOf("losses" to fruitless))
                return session.finish(RunOutcome.INTERRUPTED, KEEPS_DROPPING)
            }
            if (!waitForSupports(lost, card, ssd)) {
                val text = if (cancel.isCancelled) stopText else "$lost Puis appuyez sur « Reprendre la sauvegarde »."
                return session.finish(if (cancel.isCancelled) RunOutcome.CANCELLED else RunOutcome.INTERRUPTED, text)
            }
        }
    }

    private inner class Listener(private val feeder: QueueFeeder) : BackupListener {
        override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = session.onProgress(phase, bytesDone, bytesTotal)
        override fun log(event: String, data: Map<String, Any?>) = session.log(event, data)

        override fun onSaved(entries: List<IndexEntry>) {
            mutableLive.update { it.copy(saved = it.saved + entries) }
            feeder.onSaved(entries)
        }

        private var lastMs = 0L

        /** Appelé à chaque tampon : l'écran n'en a pas besoin plus de quelques fois par seconde. */
        override fun onBackup(progress: BackupProgress) {
            val current = if (progress.stage == CopyStage.DONE) null else CopyInProgress(progress.path, progress.stage)
            mutableLive.update { if (it.current == current) it else it.copy(current = current) }
            val now = System.nanoTime() / NANOS_PER_MS
            if (now - lastMs < SCREEN_PERIOD_MS && progress.workDone < progress.work) return
            lastMs = now
            feeder.onProgress(progress)
            session.overall(Overall(progress.workDone, progress.work, progress.text, progress.detail))
        }
    }

    /** Vrai quand la carte et le SSD répondent de nouveau. */
    private fun waitForSupports(reason: String, card: SdCard, ssd: SsdStore): Boolean {
        session.message(reason, needsAction = true)
        session.onProgress(Phase.WAITING, 0, 0)
        RunNotifications.actionNeeded(context, RunKind.BACKUP, reason)
        var waited = 0L
        while (waited < MAX_WAIT_MS && !cancel.isCancelled) {
            Thread.sleep(POLL_MS)
            waited += POLL_MS
            if (card.isReachable() && ssd.isReachable()) {
                session.log("supports_back", mapOf("waited_ms" to waited))
                RunNotifications.clearFinished(context, Lane.COPY)
                return true
            }
        }
        return false
    }

    private fun close(operation: Operation, prepared: PreparedBackup, report: BackupReport, feeder: QueueFeeder) {
        val finished = report.status == BackupStatus.COMPLETE || report.status == BackupStatus.INCOMPLETE
        val (here, elsewhere) = report.saved.partition(feeder::isHere)
        val older = elsewhere.mapTo(HashSet()) { it.sha256 }
        val withdrawn = WithdrawnStore(context).hashes
        var safety = CardSafety(
            complete = report.status == BackupStatus.COMPLETE, saved = report.saved.size,
            // Lue au début de la copie : une corbeille vue depuis, par l'envoi qui avance à côté, compte aussi.
            // La fiche dit fichier par fichier ce que Drive a confirmé. Sans fiche, sur un autre SSD par exemple, rien ne le dit.
            older = report.onDrive.let { sure ->
                val hashes = elsewhere.mapTo(HashSet()) { it.sha256 }
                if (sure != null) hashes.count { it !in sure || it in withdrawn } else hashes.size
            },
        )
        var problem: String? = null
        var hashes = emptySet<String>()
        if (finished && operation.send && here.isNotEmpty()) {
            try {
                val plan = feeder.finish(here)
                if (feeder.isClosed) {
                    problem = SEND_LATER
                    // Envoyés plus tard, par quelque chemin que ce soit, ils compteront sur la fiche de cette carte.
                    val since = operation.batchAtMs ?: System.currentTimeMillis()
                    memory.follow(Delivery(prepared.cardId, since, here.mapTo(HashSet()) { it.sha256 }))
                } else if (plan == null) problem = "Vous avez vidé la file d'envoi : cette carte ne sera pas envoyée."
                hashes = plan?.files.orEmpty().mapNotNullTo(HashSet()) { it.sha256 }
                // Un fichier sans empreinte ne pourra jamais être confirmé : il compte, et empêche d'annoncer deux copies.
                safety = safety.copy(toSend = hashes.size + plan?.files.orEmpty().count { it.sha256 == null })
            } catch (_: StorageException) {
                problem = "L'envoi n'a pas pu être préparé. Appuyez sur « Analyser la carte » : rien ne sera recopié."
            } catch (_: IOException) {
                problem = "L'envoi n'a pas pu être mis en file. Appuyez sur « Analyser la carte » : rien ne sera recopié."
            }
        }
        if (finished) {
            memory.operation = operation.copy(
                cardId = prepared.cardId, safety = safety, batchAtMs = feeder.batch?.createdAtMs, hashes = hashes, elsewhere = older,
            )
            memory.operation?.let { done ->
                val batchAtMs = done.batchAtMs
                if (batchAtMs != null && done.cardId != null && hashes.isNotEmpty()) memory.follow(Delivery(done.cardId, batchAtMs, hashes))
            }
            // Tout est peut-être déjà arrivé pendant la copie : aucun envoi ne viendrait alors compléter le bilan.
            if (feeder.allSent && QueueStore.opened?.let { memory.conclude(context, it.state.value) } != null) {
                safety = memory.operation?.safety ?: safety
            }
        }
        val text = listOfNotNull(
            if (report.status == BackupStatus.CANCELLED) stopText else report.message,
            report.incompleteFlights.takeIf { it.isNotEmpty() }?.joinToString(". ", postfix = "."),
            report.failed.firstOrNull()?.let { "${it.name} : ${it.reason}" },
            report.warnings.takeIf { it.isNotEmpty() }?.joinToString(" "),
            if (report.status == BackupStatus.COMPLETE) "Vous pouvez retirer la carte, à l'arrêt." else null,
            when {
                !feeder.hasWork -> null
                !operation.sendWhileCopying -> SEND_STARTS
                finished -> SEND_CONTINUES
                else -> "Les fichiers déjà copiés continuent d'être envoyés vers Drive."
            },
            problem,
            safety.advice,
        ).joinToString("\n")
        val outcome = when {
            report.status == BackupStatus.COMPLETE -> RunOutcome.VERIFIED
            report.status == BackupStatus.CANCELLED -> if (timedOut()) RunOutcome.INTERRUPTED else RunOutcome.CANCELLED
            report.failed.isEmpty() && report.unreadable.isEmpty() && report.left.isEmpty() -> RunOutcome.MATCH_UNPROVEN
            else -> RunOutcome.PARTIAL
        }
        session.finish(outcome, text)
    }

    private val stopText: String
        get() = if (timedOut()) "Android a arrêté la sauvegarde : durée permise dépassée. Appuyez sur « Reprendre la sauvegarde » plus tard."
        else "Sauvegarde arrêtée. « Reprendre la sauvegarde » copiera la suite, sans recommencer."

    private fun fail(message: String) = session.finish(RunOutcome.FAILED, message)

    companion object {
        private const val NANOS_PER_MS = 1_000_000L
        private const val SCREEN_PERIOD_MS = 250L
        private const val POLL_MS = 3_000L
        private const val MAX_FRUITLESS = 5
        private const val KEEPS_DROPPING = "La carte ou le SSD se débranche à chaque lecture. Essayez un autre lecteur, un autre câble " +
            "ou une autre prise, puis appuyez sur « Reprendre la sauvegarde ». Gardez la carte."
        private val MAX_WAIT_MS = TimeUnit.MINUTES.toMillis(30)
        private val mutableLive = MutableStateFlow(CopyLive())

        /** Pour les voyants de l'onglet Fichiers. */
        val live: StateFlow<CopyLive> = mutableLive.asStateFlow()
    }
}
