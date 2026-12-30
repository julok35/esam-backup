package fr.julok.esamsauvegarde.send

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Network
import android.net.NetworkCapabilities
import android.os.PowerManager
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.copy.CopyService
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueOutcome
import fr.julok.esamsauvegarde.core.queue.QueueRunner
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.QueueStatus
import fr.julok.esamsauvegarde.core.queue.QueueTotals
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.drive.GoogleAuth
import fr.julok.esamsauvegarde.drive.JobNetwork
import fr.julok.esamsauvegarde.run.Lane
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.RunSession
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

/**
 * Vide la file d'envoi, confiée à Android comme « transfert lancé par l'utilisateur » : elle avance
 * écran éteint, et reprend après une coupure du réseau ou un redémarrage du téléphone.
 */
class SendJobService : JobService() {
    private class Execution(val params: JobParameters, @Volatile var http: OkHttpClient) {
        @Volatile var network: Network? = params.network
        @Volatile var runner: QueueRunner? = null
        @Volatile var session: RunSession? = null

        /** Android a repris la main : ne plus rien lui dire de ce travail. */
        @Volatile var stopped = false
        @Volatile var pausedByUser = false

        /** SSD toujours absent : rendre la main tout de suite, Android relancera. */
        @Volatile var ssdAway = false
        val mustEnd: Boolean get() = stopped || pausedByUser

        /** Plus rien ne partira : un fichier ajouté maintenant a besoin d'un autre envoi. */
        @Volatile var closing = false
        private var again = false
        private var over = false

        /** Un envoi demandé pendant la fermeture. Le poser tout de suite interromprait celui-ci avant son bilan. Faux : trop tard, il est fini. */
        @Synchronized
        fun askAgain(): Boolean {
            if (!over) again = true
            return !over
        }

        /** Vrai si un autre envoi doit suivre. */
        @Synchronized
        fun finish(): Boolean {
            over = true
            return again
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        RunNotifications.ensureChannels(this)
        // Obligatoire dans les 10 secondes, sinon Android arrête l'appli.
        showOngoing(params)
        val execution = Execution(params, JobNetwork.httpFor(this, params.network, allowMobileData = false))
        current = execution
        mutableRunning.value = true
        scope.launch {
            // La précédente doit avoir vraiment fini : deux envois mélangeraient leurs octets.
            turn.withLock {
                try {
                    work(execution)
                } catch (e: Exception) {
                    // Base illisible, téléphone plein : sans ceci l'appli se fermerait, et une copie avec elle.
                    execution.session?.finish(RunOutcome.INTERRUPTED, "Erreur imprévue (${e.javaClass.simpleName}). Nouvel essai automatique.")
                    end(execution, reschedule = true)
                }
            }
            if (current === execution) mutableRunning.value = false
        }
        return true
    }

    override fun onNetworkChanged(params: JobParameters) {
        val execution = current ?: return
        val network = params.network
        // Même réseau, qualité différente : couper renverrait des données déjà parties.
        if (network == null || network == execution.network) return
        execution.network = network
        val next = JobNetwork.httpFor(this, network, allowMobileData = false)
        execution.session?.log("network_changed", mapOf("network" to JobNetwork.name(this, network)))
        val runner = execution.runner
        if (runner == null) execution.http = next else runner.restartConnections { execution.http = next }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val execution = current ?: return true
        val byUser = execution.pausedByUser || params.stopReason == JobParameters.STOP_REASON_USER ||
            params.stopReason == JobParameters.STOP_REASON_CANCELLED_BY_APP
        execution.stopped = true
        execution.runner?.stop()
        // Tout de suite, car l'appli peut être fermée dès le retour de cette méthode.
        execution.session?.log("job_stopped", mapOf("reason" to params.stopReason, "by_user" to byUser))
        val text = if (byUser) PAUSED else "Envoi suspendu par Android (${JobNetwork.stopText(params.stopReason)}). Il reprendra tout seul."
        execution.session?.finish(if (byUser) RunOutcome.CANCELLED else RunOutcome.INTERRUPTED, text)
        return !byUser
    }

    private suspend fun work(execution: Execution) {
        val queue = QueueStore.get(this)
        // Seulement si Android n'a donné aucun réseau : il n'en donne jamais un qui contredise le choix.
        if (execution.network == null) {
            execution.http = JobNetwork.httpFor(this, null, queue.state.value.settings.allowMobileData)
        }
        val session = waitForTurn(execution, queue) ?: run {
            execution.closing = true
            return end(execution, reschedule = execution.ssdAway || arrivedLate(queue))
        }
        execution.session = session
        val helper = scope.launch { follow(execution, queue, session) }
        val outcome = try {
            queue.updateSettings { it.copy(runId = session.runId, blockedBy = null) }
            // Un nouveau départ : inutile d'attendre la fin des délais d'avant.
            queue.retryNow()
            RunNotifications.clearFinished(this, Lane.SEND.takeIf { QueueFeed.state.value != null })
            session.log("queue_job_started", mapOf("network" to JobNetwork.name(this, execution.network), "while_copying" to (QueueFeed.state.value != null)))
            run(execution, queue, session)
        } catch (e: IOException) {
            unexpected(session, e)
        } catch (e: RuntimeException) {
            unexpected(session, e)
        }
        // Avant de regarder une dernière fois la file : un ajout est vu ici, ou bien par « schedule ».
        execution.closing = true
        helper.cancelAndJoin()
        publish(execution, queue, session)
        mutableLive.value = emptyMap()
        close(execution, queue, session, outcome)
    }

    /**
     * Attend la fin de la sauvegarde qui doit remplir la file, ou de tout autre travail : la carte et le SSD
     * partagent le hub. Si Julok a demandé l'envoi pendant la copie, le premier fichier vérifié suffit.
     * Null s'il n'y a rien à envoyer.
     */
    private suspend fun waitForTurn(execution: Execution, queue: UploadQueue): RunSession? {
        var idleMs = 0L
        while (!execution.mustEnd) {
            // Dans cet ordre : une sauvegarde qui se termine a déjà mis tous ses fichiers dans la file.
            val feeding = QueueFeed.state.value != null
            val copying = CopyService.isBusy
            val state = queue.state.value
            if (state.settings.paused) return null
            if (!feeding && !copying && state.settings.blockedBy == SSD_AWAY && !ssdReturns(execution, state)) {
                // « Reprendre » a pu être touché pendant ce contrôle : la demande passe avant.
                if (!execution.mustEnd && queue.state.value.settings.blockedBy != SSD_AWAY) continue
                execution.ssdAway = !execution.mustEnd
                return null
            }
            if (feeding || !copying) {
                // La sauvegarde vient d'être demandée : lui laisser le temps de démarrer d'abord.
                val expected = !feeding && BackupMemory(this).operation?.awaitsBackup == true && idleMs < BACKUP_START_MS
                when {
                    expected -> idleMs += FOLLOW_MS
                    state.hasWork ->
                        RunHub.start(this, RunKind.QUEUE, "File d'envoi", state.settings.runId, alongside = feeding)?.let { return it }
                    !feeding -> return null
                }
            }
            if (!execution.stopped) showOngoing(execution.params)
            delay(FOLLOW_MS)
        }
        return null
    }

    /** Déjà signalé, et déjà longtemps attendu : un contrôle court, sans son ni nouvel essai dans l'historique. */
    private suspend fun ssdReturns(execution: Execution, state: QueueSnapshot): Boolean {
        val item = state.items.firstOrNull { it.status == ItemStatus.PENDING } ?: return true
        val support = SsdSupport(this)
        repeat(SSD_CHECKS) {
            if (support.isReachable(item)) return true
            if (execution.mustEnd) return false
            showOngoing(execution.params)
            delay(SSD_POLL_MS)
        }
        return support.isReachable(item)
    }

    /** Relance l'envoi dès que le SSD revient, sans rien demander. */
    private suspend fun run(execution: Execution, queue: UploadQueue, session: RunSession): QueueOutcome {
        val support = SsdSupport(this)
        while (true) {
            val runner = QueueRunner(queue, support, GoogleAuth(this), session, session, coming = { QueueFeed.state.value }) { execution.http }
            execution.runner = runner
            if (execution.mustEnd) runner.stop()
            session.message("Envoi en cours")
            val outcome = runner.run()
            if (outcome.status != QueueStatus.SSD_LOST) return outcome
            session.message(outcome.message, needsAction = true)
            RunNotifications.actionNeeded(this, RunKind.QUEUE, outcome.message)
            val item = queue.state.value.items.firstOrNull { it.status == ItemStatus.PENDING } ?: return outcome
            var waited = 0L
            while (!support.isReachable(item)) {
                if (execution.mustEnd) return QueueOutcome(QueueStatus.STOPPED, "Envoi arrêté. Il reprendra où il en était.")
                if (waited >= SSD_WAIT_MS) return outcome.copy(message = SSD_AWAY)
                delay(SSD_POLL_MS)
                waited += SSD_POLL_MS
            }
            session.log("ssd_back", mapOf("waited_ms" to waited))
            queue.retryNow()
            RunNotifications.clearFinished(this, Lane.SEND)
        }
    }

    private fun unexpected(session: RunSession, error: Exception): QueueOutcome {
        session.log("unexpected_error", mapOf("type" to error.javaClass.simpleName))
        return QueueOutcome(QueueStatus.BLOCKED, "Erreur imprévue (${error.javaClass.simpleName}). Appuyez sur « Reprendre l'envoi ».")
    }

    private fun close(execution: Execution, queue: UploadQueue, session: RunSession, outcome: QueueOutcome) {
        val failures = QueueTotals.of(queue.state.value.items).filesFailed > 0
        val result = when (outcome.status) {
            QueueStatus.FINISHED -> if (failures) RunOutcome.PARTIAL else RunOutcome.VERIFIED
            QueueStatus.STOPPED -> if (execution.pausedByUser) RunOutcome.CANCELLED else RunOutcome.INTERRUPTED
            QueueStatus.BLOCKED, QueueStatus.SSD_LOST, QueueStatus.OFFLINE -> RunOutcome.INTERRUPTED
        }
        // « 84 fichiers sauvegardés et vérifiés, 84 envoyés et vérifiés, 0 échec. »
        val summary = if (outcome.status == QueueStatus.FINISHED) {
            BackupMemory(this).conclude(this, queue.state.value)
                // Le bilan de la carte nomme déjà ses vols incomplets : ajouter seulement ceux des autres envois.
                ?.let {
                    val state = queue.state.value
                    listOfNotNull(it, QueueRunner.incompleteFlights(otherSends(state)), outcome.damaged).joinToString("\n")
                }
        } else {
            null
        }
        // Quel que soit l'arrêt : un fichier faux sous un vrai nom dans Drive se dit tout de suite.
        val stopped = if (outcome.status == QueueStatus.FINISHED && !execution.pausedByUser) null else listOfNotNull(if (execution.pausedByUser) PAUSED else outcome.message, outcome.damaged).joinToString("\n")
        session.finish(result, stopped ?: summary ?: outcome.message)
        val needsUser = outcome.status == QueueStatus.BLOCKED || outcome.status == QueueStatus.SSD_LOST
        try {
            queue.updateSettings {
                it.copy(
                    // Un journal par envoi : le suivant en ouvrira un neuf.
                    runId = if (outcome.status == QueueStatus.FINISHED) null else it.runId,
                    blockedBy = if (needsUser) outcome.message else null,
                )
            }
        } catch (_: IOException) {
            // La file reste telle qu'enregistrée ; l'écran montre déjà la cause.
        }
        if (outcome.status == QueueStatus.FINISHED || needsUser) {
            RunHub.runs.value.send?.takeIf { it.runId == session.runId }?.let { RunNotifications.finished(this, it) }
        }
        // Un fichier a pu être ajouté juste après la fin.
        val late = outcome.status == QueueStatus.FINISHED && arrivedLate(queue)
        end(execution, reschedule = late || outcome.status == QueueStatus.OFFLINE || outcome.status == QueueStatus.SSD_LOST)
    }

    private fun arrivedLate(queue: UploadQueue) = queue.state.value.let { it.hasWork && !it.settings.paused && it.settings.blockedBy == null }

    private fun otherSends(queue: QueueSnapshot): List<QueueItem> {
        val sentAt = BackupMemory(this).operation?.batchAtMs
        val card = queue.batches.firstOrNull { it.createdAtMs == sentAt }?.id
        return queue.items.filter { it.batchId != card }
    }

    private fun end(execution: Execution, reschedule: Boolean) {
        val again = execution.finish() && !execution.pausedByUser
        if (!execution.stopped) jobFinished(execution.params, (reschedule || again) && !execution.pausedByUser)
        // Sans attendre le délai d'Android. S'il refuse, appli hors de l'écran, sa relance ci-dessus reste demandée.
        if (again) schedule(this, QueueStore.get(this))
    }

    /** Une fois par seconde : écran, notification et température. */
    private suspend fun follow(execution: Execution, queue: UploadQueue, session: RunSession) {
        val power = getSystemService(PowerManager::class.java)
        while (true) {
            execution.runner?.limit?.hot = power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            publish(execution, queue, session)
            if (!execution.stopped) showOngoing(execution.params)
            delay(FOLLOW_MS)
        }
    }

    private fun publish(execution: Execution, queue: UploadQueue, session: RunSession) {
        val live = execution.runner?.live().orEmpty()
        val totals = QueueTotals.of(queue.state.value.items, live, QueueFeed.state.value)
        mutableLive.value = live
        session.overall(Overall(totals.bytesArrived, totals.bytes, totals.text, totals.detail))
    }

    private fun showOngoing(params: JobParameters) {
        val state = RunHub.runs.value.active(RunKind.QUEUE)
        val waiting = CopyService.isBusy && QueueFeed.state.value == null
        setNotification(
            params, RunNotifications.QUEUE_ID,
            RunNotifications.ongoing(this, if (waiting) "Envoi après la sauvegarde" else "Envoi vers Drive", state, SendOrderReceiver.pause(this)),
            JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
    }

    companion object {
        const val JOB_ID = 1002
        private const val PAUSED = "Envoi en pause. Il reprendra où il en était."

        /** Aussi la marque, gardée dans la file, d'une attente déjà signalée. */
        internal const val SSD_AWAY = "SSD débranché depuis trop longtemps. Rebranchez-le et ouvrez l'onglet Envoi : " +
            "l'envoi repart aussitôt. Sinon il réessaiera tout seul, de plus en plus rarement."
        private const val SSD_CHECKS = 2
        private const val FOLLOW_MS = 1_000L
        private const val BACKUP_START_MS = 20_000L
        private const val SSD_POLL_MS = 3_000L
        private val SSD_WAIT_MS = TimeUnit.MINUTES.toMillis(30)

        /**
         * Le minimum d'Android. Il double l'attente à chaque relance, jusqu'à 5 h : partir de plus
         * haut laisserait l'envoi dormir longtemps après une série de coupures en montagne.
         */
        private val BACKOFF_MS = TimeUnit.SECONDS.toMillis(10)
        private const val DOWNLOAD_ESTIMATE = 1L shl 20

        /** Au-delà de la vie du service : une fin d'envoi doit pouvoir s'enregistrer. */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val turn = Mutex()
        @Volatile private var current: Execution? = null
        private val mutableRunning = MutableStateFlow(false)
        private val mutableLive = MutableStateFlow<Map<Long, FileProgress>>(emptyMap())

        /** Vrai tant qu'un envoi travaille réellement. */
        val running: StateFlow<Boolean> = mutableRunning.asStateFlow()

        /** Fichiers en cours d'envoi, pour l'écran. */
        val live: StateFlow<Map<Long, FileProgress>> = mutableLive.asStateFlow()

        /** Vrai si Android a accepté l'envoi, en cours ou en attente du réseau. */
        fun isPending(context: Context): Boolean =
            context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID) != null

        /** Arrête l'envoi. La file garde tout. */
        fun pause(context: Context) {
            current?.takeIf { running.value }?.let {
                it.pausedByUser = true
                it.runner?.stop()
            }
            context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        }

        /** Vrai si le travail posé n'a pas le réseau choisi depuis. */
        private fun networkChoiceChanged(context: Context, queue: UploadQueue): Boolean {
            val posted = context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID)?.requiredNetwork ?: return false
            return posted.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == queue.state.value.settings.allowMobileData
        }

        /** À appeler avec l'appli visible à l'écran, condition imposée par Android. */
        fun schedule(context: Context, queue: UploadQueue, expectedBytes: Long = 0): Boolean {
            if (running.value && current?.let { it.closing && !it.mustEnd && it.askAgain() } == true) return true
            // Reprogrammer un travail en cours l'arrêterait. Il verra de lui-même les fichiers ajoutés.
            if (running.value && current?.let { !it.mustEnd && !it.closing } == true) {
                if (!networkChoiceChanged(context, queue)) return true
                // Android ne change pas le réseau d'un travail en cours : il continuerait en données mobiles malgré
                // « Wi-Fi uniquement ». L'envoi s'arrête, puis repart là où il en était.
                pause(context)
            }
            val state = queue.state.value
            val totals = QueueTotals.of(state.items)
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, SendJobService::class.java))
                .setUserInitiated(true)
                .setRequiredNetwork(JobNetwork.request(state.settings.allowMobileData))
                .setEstimatedNetworkBytes(DOWNLOAD_ESTIMATE, (totals.bytes - totals.bytesArrived + expectedBytes).coerceAtLeast(1))
                .setBackoffCriteria(BACKOFF_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                // Compatible avec setUserInitiated : l'envoi survit à un redémarrage du téléphone.
                .setPersisted(true)
                .build()
            val accepted = context.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS
            if (accepted) RunNotifications.clearPaused(context)
            return accepted
        }
    }
}
