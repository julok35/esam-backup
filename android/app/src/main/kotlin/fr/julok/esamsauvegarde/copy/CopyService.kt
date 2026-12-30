package fr.julok.esamsauvegarde.copy

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import fr.julok.esamsauvegarde.backup.BackupJob
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.run.RunOutcome
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Garde l'appli active pendant une copie ou un contrôle, écran éteint. */
class CopyService : Service() {

    /** Essai en cours. Lu et modifié depuis le fil principal, sauf l'arrêt. */
    private class Job(val title: String) {
        val cancel = CancelSignal()

        @Volatile
        var timedOut = false
    }

    private val main = Handler(Looper.getMainLooper())
    private var lastStartId = 0

    /** Essai lancé par cette instance, qui l'arrêtera à la fin. */
    private var ownsJob = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            ACTION_COPY, ACTION_RECHECK, ACTION_BACKUP -> begin(intent, startId)
            ACTION_CANCEL -> {
                cancelCurrent()
                if (current == null) stopSelf(startId)
            }
            else -> if (current == null) stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent, startId: Int) {
        val running = current
        val video = intent.video()
        val isBackup = intent.action == ACTION_BACKUP
        val title = running?.title ?: when {
            isBackup -> "Sauvegarde de la carte"
            video != null -> "Copie de ${video.name}"
            else -> "Contrôle après rebranchement"
        }
        try {
            RunNotifications.ensureChannels(this)
            // Exigé par Android à chaque démarrage, même si un essai est déjà en cours.
            startForeground(
                RunNotifications.COPY_ID,
                RunNotifications.ongoing(this, title, if (running != null) RunHub.runs.value.copy else null),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (_: IllegalStateException) {
            // Appli passée en arrière-plan, ou durée permise par Android épuisée.
            CopyModel.error("Android n'autorise pas la copie pour le moment. Gardez l'appli ouverte et recommencez.")
            if (running == null) stopSelf(startId)
            return
        }
        if (running != null) {
            CopyModel.error(CopyMessages.BUSY)
            // Après un dépassement de durée, l'essai peut finir de s'annuler sans son service.
            if (!ownsJob) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            return
        }
        // L'historique nomme l'intervention et l'appareil. La notification, lisible téléphone verrouillé, garde [title].
        val subject = if (isBackup) BackupMemory(this).operation?.target?.let { "${it.intervention} / ${it.source}" } else null
        val session = RunHub.start(this, if (isBackup) RunKind.BACKUP else RunKind.COPY, subject ?: title)
        if (session == null) {
            CopyModel.error(CopyMessages.BUSY)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return
        }
        val job = Job(title)
        current = job
        ownsJob = true
        CopyModel.error(null)
        UnplugWatcher.start(this)
        val app = applicationContext
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "esam:copie")
            .apply { setReferenceCounted(false) }

        // Un seul fil du début à la fin : la preuve de relecture se mesure fil par fil.
        thread(name = "esam-essai-copie") {
            try {
                wakeLock.acquire(MAX_DURATION_MS)
                val runner = CopyRunner(app, session, job.cancel) { job.timedOut }
                when {
                    isBackup -> BackupJob(app, session, job.cancel) { job.timedOut }.run()
                    video != null -> runner.copy(video)
                    else -> runner.recheck()
                }
            } catch (error: Throwable) {
                session.log("copy_crash", mapOf("type" to error.javaClass.simpleName))
                session.finish(RunOutcome.FAILED, "Arrêt à cause d'une erreur de l'appli. Gardez la carte intacte et recommencez.")
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
                main.post { end(app) }
            }
        }
        main.postDelayed(ticker, NOTIFICATION_PERIOD_MS)
    }

    /** Une mise à jour par seconde, sur le fil principal : jamais après la fin de l'essai. */
    private val ticker = object : Runnable {
        override fun run() {
            val job = current ?: return
            getSystemService(NotificationManager::class.java).notify(
                RunNotifications.COPY_ID,
                RunNotifications.ongoing(this@CopyService, job.title, RunHub.runs.value.copy),
            )
            main.postDelayed(this, NOTIFICATION_PERIOD_MS)
        }
    }

    private fun end(app: Context) {
        current = null
        ownsJob = false
        main.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        // Avec le numéro : une demande arrivée entre-temps n'est pas perdue.
        stopSelf(lastStartId)
        CopyModel.refresh(app)
        BackupModel.refresh(app)
        RunHub.runs.value.copy?.takeIf { it.outcome != null }?.let { RunNotifications.finished(app, it) }
    }

    /** Android limite ces services à 6 h par jour et exige un arrêt en quelques secondes. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        current?.let {
            it.timedOut = true
            it.cancel.cancel()
        }
        // Si le support tarde à répondre, le service s'arrête quand même ; la copie finit de s'annuler seule.
        main.postDelayed({
            main.removeCallbacks(ticker)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }, TIMEOUT_GRACE_MS)
    }

    override fun onDestroy() {
        main.removeCallbacks(ticker)
        // Service détruit par le système en cours d'essai : ne pas continuer sans protection.
        cancelCurrent()
        super.onDestroy()
    }

    companion object {
        /** Pour un bouton « Annuler » de notification, avec PendingIntent.getService. */
        const val ACTION_CANCEL = "fr.julok.esamsauvegarde.copy.CANCEL"
        private const val ACTION_COPY = "fr.julok.esamsauvegarde.copy.COPY"
        private const val ACTION_RECHECK = "fr.julok.esamsauvegarde.copy.RECHECK"
        private const val ACTION_BACKUP = "fr.julok.esamsauvegarde.copy.BACKUP"
        private const val EXTRA_ID = "document"
        private const val EXTRA_NAME = "nom"
        private const val EXTRA_SIZE = "taille"
        private const val NOTIFICATION_PERIOD_MS = 1000L
        private const val TIMEOUT_GRACE_MS = 2000L
        private val MAX_DURATION_MS = TimeUnit.HOURS.toMillis(6)

        @Volatile
        private var current: Job? = null

        internal val isBusy: Boolean get() = current != null

        internal fun cancelCurrent() {
            current?.cancel?.cancel()
        }

        internal fun startCopy(context: Context, video: CardVideo) = start(
            context,
            Intent(context, CopyService::class.java).setAction(ACTION_COPY)
                .putExtra(EXTRA_ID, video.documentId)
                .putExtra(EXTRA_NAME, video.name)
                .putExtra(EXTRA_SIZE, video.size),
        )

        internal fun startRecheck(context: Context) =
            start(context, Intent(context, CopyService::class.java).setAction(ACTION_RECHECK))

        /** Sauvegarde décrite par BackupMemory. */
        internal fun startBackup(context: Context) =
            start(context, Intent(context, CopyService::class.java).setAction(ACTION_BACKUP))

        private fun start(context: Context, intent: Intent) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: IllegalStateException) {
                CopyModel.error("Android n'autorise pas la copie pour le moment. Gardez l'appli ouverte et recommencez.")
            }
        }

        private fun Intent.video(): CardVideo? {
            if (action != ACTION_COPY) return null
            return CardVideo(getStringExtra(EXTRA_ID).orEmpty(), getStringExtra(EXTRA_NAME).orEmpty(), getLongExtra(EXTRA_SIZE, -1))
        }
    }
}
