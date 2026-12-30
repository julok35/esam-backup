package fr.julok.esamsauvegarde.run

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import fr.julok.esamsauvegarde.BuildConfig
import fr.julok.esamsauvegarde.core.journal.JournalEvents
import fr.julok.esamsauvegarde.core.journal.JournalWriter
import fr.julok.esamsauvegarde.core.journal.phaseStatsData
import fr.julok.esamsauvegarde.core.journal.sampleData
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.SampleHistory
import fr.julok.esamsauvegarde.core.metrics.SpeedTracker
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Essai ouvert : mesure une fois par seconde, tient le journal, alimente l'écran jusqu'à [finish]. */
internal class ActiveRun private constructor(
    override val runId: String,
    private val tracker: SpeedTracker,
    private val history: SampleHistory,
    private val journal: JournalWriter,
    private val probe: DeviceProbe,
    private val wakeLock: PowerManager.WakeLock?,
    private val update: (String, (RunState) -> RunState) -> Unit,
    private val release: () -> Unit,
    private val watchBattery: (Int?, Boolean?) -> Unit,
) : RunSession {
    private val finished = AtomicBoolean(false)
    private val tickLock = Any()
    private var lastPhase: Phase? = null

    // Un fil à part : la mesure ne doit pas attendre qu'une copie libère un fil partagé.
    private val timer = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "mesures").apply { isDaemon = true }
    }

    override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) {
        if (!finished.get()) tracker.onProgress(phase, bytesDone, bytesTotal)
    }

    override fun log(event: String, data: Map<String, Any?>) {
        if (!finished.get()) journal.log(event, data)
    }

    override fun message(text: String, needsAction: Boolean) {
        if (finished.get()) return
        update(runId) { it.copy(message = text, needsAction = needsAction) }
        journal.log("message", mapOf("text" to text))
    }

    override fun overall(value: Overall) {
        if (!finished.get()) update(runId) { it.copy(overall = value) }
    }

    override fun finish(outcome: RunOutcome, message: String) {
        if (!finished.compareAndSet(false, true)) return
        timer.shutdown()
        try {
            synchronized(tickLock) {
                runCatching { measure() }
                tracker.settle()
                val progress = tracker.progress()
                journal.log(
                    JournalEvents.END,
                    linkedMapOf(
                        "outcome" to outcome.name,
                        "message" to message,
                        "phases" to progress.phases.map(::phaseStatsData),
                    ),
                )
                // Écrit avant d'être affiché : pas d'issue à l'écran absente du journal.
                journal.close()
                publishProgress()
                update(runId) { it.copy(outcome = outcome, message = message, needsAction = false, currentSpeed = 0.0) }
            }
        } finally {
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
            release()
        }
    }

    private fun begin() {
        renewWakeLock()
        timer.scheduleWithFixedDelay({
            // Une exception arrêterait les mesures suivantes.
            runCatching {
                synchronized(tickLock) {
                    if (!finished.get()) {
                        renewWakeLock()
                        measure()
                        publishProgress()
                    }
                }
            }
        }, 1000, 1000, TimeUnit.MILLISECONDS)
    }

    private fun measure() {
        val device = probe.state()
        // Une alerte impossible à montrer ne doit pas coûter la mesure.
        runCatching { watchBattery(device.battery, device.charging) }
        val sample = tracker.tick(device) ?: return
        history.add(sample)
        val progress = tracker.progress()
        if (progress.phase != lastPhase) {
            lastPhase = progress.phase
            journal.log("phase", mapOf("phase" to progress.phase.name, "total" to progress.bytesTotal))
        }
        journal.log(JournalEvents.SAMPLE, sampleData(sample, probe.thermalHeadroom()))
    }

    private fun publishProgress() {
        val progress = tracker.progress()
        val samples = history.toList()
        update(runId) { state ->
            // Pendant une attente, la moyenne affichée reste celle du transfert.
            val stats = progress.stats(progress.phase) ?: progress.stats(state.kind.mainPhase)
            state.copy(
                phase = progress.phase,
                bytesDone = progress.bytesDone,
                bytesTotal = progress.bytesTotal,
                currentSpeed = progress.currentSpeed,
                averageSpeed = stats?.averageSpeed ?: 0.0,
                samples = samples,
                phases = progress.phases,
            )
        }
    }

    /** Durée courte et renouvelée : si l'appli se bloque, le téléphone peut se rendormir. */
    private fun renewWakeLock() {
        runCatching { wakeLock?.acquire(WAKE_LOCK_MS) }
    }

    companion object {
        private const val WAKE_LOCK_MS = 60_000L

        fun open(
            context: Context,
            kind: RunKind,
            title: String,
            resumeRunId: String?,
            publish: (RunState) -> Unit,
            update: (String, (RunState) -> RunState) -> Unit,
            release: () -> Unit,
        ): RunSession {
            val store = JournalStore(context)
            val history = SampleHistory()
            val resumed = resumeRunId?.let { store.resume(it, history) }
            val runId = resumeRunId?.takeIf(store::isValidId) ?: store.newId(kind)
            val tracker = SpeedTracker(SystemClock::elapsedRealtime, resumed)
            val wakeLock = context.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "esam:essai")
                ?.apply { setReferenceCounted(false) }
            val probe = DeviceProbe(context)
            val run = ActiveRun(
                runId, tracker, history, JournalWriter(store.file(runId), tracker::elapsedMs),
                probe, wakeLock, update, release,
                watchBattery = { percent, charging -> BatteryAlert.check(context, percent, charging) },
            )
            publish(RunState(runId, kind, title, samples = history.toList(), phases = resumed?.phases.orEmpty()))
            run.journal.log(
                if (resumed == null) JournalEvents.START else JournalEvents.RESUME,
                linkedMapOf(
                    "kind" to kind.name,
                    "title" to title,
                    "app" to BuildConfig.VERSION_NAME,
                    "build" to BuildConfig.VERSION_CODE,
                    "phone" to "${Build.MANUFACTURER} ${Build.MODEL}",
                    "android" to Build.VERSION.RELEASE,
                    "sdk" to Build.VERSION.SDK_INT,
                    "usb" to probe.hardware(),
                ),
            )
            run.begin()
            return run
        }
    }
}
