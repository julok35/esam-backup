package fr.julok.esamsauvegarde.drive

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.PowerManager
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveUpload
import fr.julok.esamsauvegarde.core.drive.UploadControl
import fr.julok.esamsauvegarde.core.drive.UploadResult
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.drive.UploadStatus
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
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Dns
import okhttp3.OkHttpClient

/**
 * Envoi confié à Android comme « transfert lancé par l'utilisateur » : il continue écran éteint et
 * sans limite de 6 h. Android peut l'arrêter à tout moment, même sans prévenir : l'avancement est
 * donc enregistré à chaque confirmation de Drive.
 */
class UploadJobService : JobService() {
    /** Une exécution du travail. Android peut en ouvrir une nouvelle avant la fin réelle de la précédente. */
    private class Execution(val params: JobParameters, @Volatile var http: OkHttpClient) {
        val control = UploadControl()
        @Volatile var network: Network? = params.network
        @Volatile var session: RunSession? = null
        @Volatile var stopped = false
        @Volatile var finished = false
        @Volatile var cancelledByUser = false
        @Volatile var forget = false
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val state = UploadStateFile.get(this).load()
        val title = title(state)
        RunNotifications.ensureChannels(this)
        // Obligatoire dans les 10 secondes, sinon Android arrête l'appli.
        showOngoing(params, title)
        if (state == null) return false

        val execution = Execution(params, httpFor(params.network))
        current = execution
        mutableRunning.value = true
        scope.launch {
            // La précédente doit avoir vraiment fini : deux envois mélangeraient leurs octets.
            turn.withLock { work(execution, title) }
            if (current === execution) mutableRunning.value = false
        }
        return true
    }

    override fun onNetworkChanged(params: JobParameters) {
        val execution = current ?: return
        val network = params.network
        // Android prévient aussi quand le même réseau change de qualité : la connexion reste bonne, et la
        // couper renverrait des données déjà parties (constaté sur le S24 Ultra, six fois en deux minutes).
        if (network == null || network == execution.network) {
            execution.session?.log("network_update", mapOf("network" to networkName(network)))
            return
        }
        execution.network = network
        val next = httpFor(network)
        execution.session?.log("network_changed", mapOf("network" to networkName(network)))
        execution.control.restartConnection { execution.http = next }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val execution = current ?: return UploadStateFile.get(this).load() != null
        val reason = params.stopReason
        val byUser = execution.cancelledByUser || reason == JobParameters.STOP_REASON_USER ||
            reason == JobParameters.STOP_REASON_CANCELLED_BY_APP
        execution.stopped = true
        execution.session?.log("job_stopped", mapOf("reason" to reason, "by_user" to byUser))
        execution.control.cancel()
        // Tout de suite, car l'appli peut être fermée dès le retour de cette méthode.
        val text = if (byUser) "Envoi arrêté. Il pourra reprendre où il en était."
        else "Envoi suspendu par Android (${stopText(reason)}). Il reprendra tout seul."
        execution.session?.finish(if (byUser) RunOutcome.CANCELLED else RunOutcome.INTERRUPTED, text)
        return !byUser && !execution.finished
    }

    private suspend fun work(execution: Execution, title: String) {
        val states = UploadStateFile.get(this)
        val saved = states.load()
        if (execution.control.isCancelled || saved == null) {
            if (execution.forget) states.clear()
            return end(execution, reschedule = false)
        }
        val resumed = saved.runId.isNotEmpty()
        val session = RunHub.start(this, RunKind.UPLOAD, title, saved.runId.ifEmpty { null })
            // Une copie est en cours : Android relancera l'envoi un peu plus tard.
            ?: return end(execution, reschedule = true)
        execution.session = session
        session.log(
            "upload_job_started",
            mapOf(
                "resumed" to resumed,
                "confirmed_bytes" to saved.confirmedBytes,
                "allow_mobile_data" to saved.allowMobileData,
                "min_duration_ms" to saved.minDurationMs,
                "network" to networkName(execution.params.network),
            ),
        )
        val state = saved.copy(runId = session.runId)
        val auth = GoogleAuth(this)
        val renewalControl = UploadControl()
        val helpers = listOf(
            scope.launch { renewTokens(execution, state, session, auth, renewalControl) },
            scope.launch { refreshNotification(execution, title) },
        )
        val result = try {
            states.save(state)
            DriveUpload(
                source = DocumentSource(this, Uri.parse(state.sourceUri)),
                store = states,
                tokens = auth,
                control = execution.control,
                progress = session,
                journal = session,
                say = session::message,
            ) { execution.http }.run(state)
        } catch (e: IOException) {
            unexpected(session, e)
        } catch (e: RuntimeException) {
            unexpected(session, e)
        }
        renewalControl.cancel()
        helpers.forEach { it.cancelAndJoin() }

        execution.finished = result.status != UploadStatus.CANCELLED
        if (execution.forget) states.clear()
        judgeRenewal(state, result)
        close(execution, session, result)
    }

    private fun unexpected(session: RunSession, error: Exception): UploadResult {
        session.log("unexpected_error", mapOf("type" to error.javaClass.simpleName))
        return UploadResult(
            UploadStatus.ACTION_REQUIRED, "Erreur imprévue (${error.javaClass.simpleName}). Reprise possible.",
        )
    }

    private fun close(execution: Execution, session: RunSession, result: UploadResult) {
        val outcome = when (result.status) {
            UploadStatus.VERIFIED -> RunOutcome.VERIFIED
            UploadStatus.SENT_UNVERIFIED -> RunOutcome.SENT_UNVERIFIED
            UploadStatus.MISMATCH, UploadStatus.SOURCE_CHANGED -> RunOutcome.FAILED
            UploadStatus.CANCELLED -> if (execution.cancelledByUser) RunOutcome.CANCELLED else RunOutcome.INTERRUPTED
            UploadStatus.SOURCE_LOST, UploadStatus.AUTHORIZATION_REQUIRED, UploadStatus.ACTION_REQUIRED,
            UploadStatus.STALLED,
            -> RunOutcome.INTERRUPTED
        }
        val stalled = result.status == UploadStatus.STALLED
        val text = if (stalled) "${result.message} Android relancera l'envoi." else result.message
        session.finish(outcome, text)
        // Pas de son pour un arrêt que Julok vient de demander ou qui se règle tout seul.
        if (result.status != UploadStatus.CANCELLED && !stalled) {
            RunHub.state.value?.takeIf { it.runId == session.runId }?.let { RunNotifications.finished(this, it) }
        }
        end(execution, reschedule = stalled)
    }

    private fun end(execution: Execution, reschedule: Boolean) {
        if (!execution.stopped) jobFinished(execution.params, reschedule && !execution.cancelledByUser)
    }

    private suspend fun refreshNotification(execution: Execution, title: String) {
        while (true) {
            delay(NOTIFICATION_PERIOD_MS)
            if (execution.stopped) return
            showOngoing(execution.params, title)
        }
    }

    private fun showOngoing(params: JobParameters, title: String) {
        val state = RunHub.state.value?.takeIf { it.kind == RunKind.UPLOAD && it.outcome == null }
        setNotification(
            params, RunNotifications.UPLOAD_ID, RunNotifications.ongoing(this, title, state),
            JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
    }

    /**
     * Point 4 de la section 8 : l'envoi en une seule requête n'a pas besoin d'un nouveau jeton, donc
     * on en demande un exprès toutes les 45 minutes, et on vérifie qu'il est accepté.
     */
    private suspend fun renewTokens(
        execution: Execution,
        state: UploadState,
        session: RunSession,
        auth: GoogleAuth,
        control: UploadControl,
    ) {
        val settings = DriveSettingsStore.get(this)
        val power = getSystemService(PowerManager::class.java)
        val client = DriveClient(auth, control = control) { execution.http }
        var wait = RENEWAL_PERIOD_MS
        while (true) {
            delay(wait)
            val screenWasOn = power.isInteractive
            val problem = try {
                val email = runInterruptible {
                    if (!auth.renew()) throw DriveException(DriveErrorKind.TEMPORARY, "sameToken", "Jeton inchangé.")
                    client.about().email
                }
                if (email == settings.settings.value.email) null else "otherAccount"
            } catch (e: DriveException) {
                if (e.kind == DriveErrorKind.AUTHORIZATION_REQUIRED) {
                    settings.tryUpdate {
                        it.copy(
                            renewsAlone = Check(CheckStatus.FAILED, "Google a demandé une action pendant l'envoi."),
                            renewedScreenOffRunId = RENEWAL_FAILED + session.runId,
                        )
                    }
                    session.message(e.userMessage)
                }
                e.reason
            } catch (e: IOException) {
                e.javaClass.simpleName
            }
            if (control.isCancelled) return
            val screenOn = screenWasOn || power.isInteractive
            val minutes = TimeUnit.MILLISECONDS.toMinutes(System.currentTimeMillis() - state.startedAtMs)
            val data = mapOf("screen_on" to screenOn, "minutes_since_start" to minutes)
            if (problem == null) {
                session.log("token_renewed", data)
                if (!screenOn) {
                    settings.tryUpdate {
                        if (it.renewedScreenOffRunId == RENEWAL_FAILED + session.runId) it
                        else it.copy(renewedScreenOffRunId = session.runId)
                    }
                }
                wait = RENEWAL_PERIOD_MS
            } else {
                session.log("token_renewal_failed", data + ("reason" to problem))
                wait = RENEWAL_RETRY_MS
            }
        }
    }

    private fun judgeRenewal(state: UploadState, result: UploadResult) {
        if (result.status != UploadStatus.VERIFIED) return
        DriveSettingsStore.get(this).tryUpdate {
            when {
                it.renewedScreenOffRunId == state.runId -> it.copy(
                    renewsAlone = Check(CheckStatus.OK, "Jeton renouvelé écran éteint, puis envoi terminé et vérifié."),
                )
                it.renewsAlone.status == CheckStatus.TODO -> it.copy(
                    renewsAlone = Check(
                        CheckStatus.TODO,
                        "Dernier envoi vérifié, mais sans renouvellement écran éteint. Il faut plus de 45 minutes " +
                            "d'envoi, écran éteint : choisissez l'envoi ralenti.",
                    ),
                )
                else -> it
            }
        }
    }

    /** Une vérification non enregistrée ne doit pas interrompre l'envoi. */
    private fun DriveSettingsStore.tryUpdate(change: (DriveSettings) -> DriveSettings) = try {
        update(change)
    } catch (_: IOException) {
        Unit
    }

    /** Toutes les connexions passent par le réseau donné par Android pour ce travail. */
    private fun httpFor(network: Network?): OkHttpClient {
        val base = DriveClient.newHttpClient()
        if (network == null) return base
        return base.newBuilder()
            .socketFactory(network.socketFactory)
            .dns(object : Dns {
                override fun lookup(hostname: String) = network.getAllByName(hostname).toList()
            })
            .build()
    }

    private fun networkName(network: Network?): String? {
        val capabilities = network?.let {
            getSystemService(ConnectivityManager::class.java).getNetworkCapabilities(it)
        } ?: return null
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Données mobiles"
            else -> "Autre"
        }
    }

    private fun stopText(reason: Int) = when (reason) {
        JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY -> "plus de réseau autorisé"
        JobParameters.STOP_REASON_TIMEOUT -> "durée limite atteinte"
        JobParameters.STOP_REASON_DEVICE_STATE -> "téléphone trop chaud ou en économie d'énergie"
        JobParameters.STOP_REASON_PREEMPT, JobParameters.STOP_REASON_SYSTEM_PROCESSING -> "téléphone occupé"
        else -> "raison $reason"
    }

    companion object {
        const val JOB_ID = 1001
        private val NOTIFICATION_PERIOD_MS = TimeUnit.SECONDS.toMillis(2)
        private val RENEWAL_PERIOD_MS = TimeUnit.MINUTES.toMillis(45)
        private val RENEWAL_RETRY_MS = TimeUnit.MINUTES.toMillis(2)
        private val BACKOFF_MS = TimeUnit.SECONDS.toMillis(30)

        /** Au-delà de la vie du service : une fin d'envoi doit pouvoir s'enregistrer. */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val turn = Mutex()
        @Volatile private var current: Execution? = null
        private val mutableRunning = MutableStateFlow(false)

        /** Vrai tant qu'un envoi travaille réellement. */
        val running: StateFlow<Boolean> = mutableRunning.asStateFlow()

        /** Vrai si Android a accepté l'envoi, en cours ou en attente du réseau. */
        fun isPending(context: Context): Boolean =
            context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID) != null

        fun isBusy(context: Context): Boolean = running.value || isPending(context)

        /** Retourne faux si aucun envoi ne travaille en ce moment. */
        fun cancelByUser(forget: Boolean): Boolean {
            val execution = current?.takeIf { running.value } ?: return false
            execution.forget = forget
            execution.cancelledByUser = true
            execution.control.cancel()
            return true
        }

        /** À appeler avec l'appli visible à l'écran, condition imposée par Android. */
        fun schedule(context: Context): Boolean {
            val state = UploadStateFile.get(context).load() ?: return false
            val network = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .apply { if (!state.allowMobileData) addTransportType(NetworkCapabilities.TRANSPORT_WIFI) }
                .build()
            val left = ((state.size ?: 0) - state.confirmedBytes).coerceAtLeast(1)
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, UploadJobService::class.java))
                .setUserInitiated(true)
                .setRequiredNetwork(network)
                .setEstimatedNetworkBytes(DOWNLOAD_ESTIMATE, left)
                .setBackoffCriteria(BACKOFF_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                // Compatible avec setUserInitiated : l'envoi survit à un redémarrage du téléphone.
                .setPersisted(true)
                .build()
            return context.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS
        }

        private const val DOWNLOAD_ESTIMATE = 1L shl 20

        private fun title(state: UploadState?) = state?.let { "Envoi de ${it.name}" } ?: "Envoi vers Drive"
    }
}
