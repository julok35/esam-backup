package fr.julok.esamsauvegarde.backup

import android.content.Context
import android.net.Uri
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyMessages
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.CopyService
import fr.julok.esamsauvegarde.copy.requireUsableVolumes
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardBook
import fr.julok.esamsauvegarde.core.backup.CopyOrder
import fr.julok.esamsauvegarde.core.backup.ExistingIntervention
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.backup.TargetFinder
import fr.julok.esamsauvegarde.core.backup.isoInstant
import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.card.matchCard
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.index.PlanDecision
import fr.julok.esamsauvegarde.core.naming.mostFrequentCaptureDate
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

internal data class BackupUi(
    /** Phrase décrivant l'action en cours, ou null. */
    val busy: String? = null,
    val error: String? = null,
    /** Résultat de l'analyse. Null : carte pas encore analysée. */
    val prepared: PreparedBackup? = null,
    val date: LocalDate = LocalDate.now(),
    val nearby: List<ExistingIntervention> = emptyList(),
    /** Dernière sauvegarde lancée, terminée ou non. */
    val operation: Operation? = null,
    val recentSources: List<String> = emptyList(),
    /** Par quels fichiers commencer. Gardé d'une carte à l'autre. */
    val order: CopyOrder = CopyOrder(),
    /** Envoyer chaque fichier dès qu'il est vérifié sur le SSD. Gardé d'une carte à l'autre. */
    val sendWhileCopying: Boolean = false,
)

/** Fichiers pas encore sauvegardés, ou à contrôler. */
internal val PreparedBackup.toCopy: List<ImportCandidate>
    get() = plan.files.filter { it.decision != PlanDecision.SKIP_QUICK }.map { it.candidate }

/** Parcours de sauvegarde : analyser la carte, dire l'intervention, démarrer. */
internal object BackupModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turn = Mutex()
    private val mutable = MutableStateFlow(BackupUi())
    private const val PAUSE_WAIT_MS = 15_000L
    private val ready = AtomicReference<PreparedBackup?>(null)

    /** Carte et SSD de l'analyse affichée. */
    @Volatile private var analysed: Pair<Uri?, Uri?>? = null

    val state: StateFlow<BackupUi> = mutable.asStateFlow()

    fun refresh(context: Context) {
        val memory = BackupMemory(context)
        mutable.update {
            it.copy(
                operation = memory.operation, recentSources = memory.recentSources,
                order = memory.order, sendWhileCopying = memory.sendWhileCopying,
            )
        }
    }

    fun setOrder(context: Context, order: CopyOrder) {
        BackupMemory(context).order = order
        mutable.update { it.copy(order = order) }
    }

    fun setSendWhileCopying(context: Context, chosen: Boolean) {
        BackupMemory(context).sendWhileCopying = chosen
        mutable.update { it.copy(sendWhileCopying = chosen) }
    }

    /** Analyse déjà faite, à utiliser une seule fois : la carte peut changer ensuite. */
    fun takePrepared(): PreparedBackup? = ready.getAndSet(null)

    fun analyse(context: Context) = act("Lecture de la carte...") {
        val memory = CopyMemory(context)
        val ssdTree = memory.ssd ?: return@act "Choisissez d'abord le SSD."
        val cardTree = presentCard(context, memory) ?: return@act "Aucune carte déjà choisie n'est branchée. Choisissez la carte."
        CopyModel.refresh(context)
        requireUsableVolumes(context.contentResolver, cardTree, ssdTree)?.let { return@act it }
        val ssd = SsdStore(context, ssdTree)
        val prepared = PreparedBackup.prepare(SdCard(context, cardTree), ssd, System.currentTimeMillis())
        if (prepared.scan.files.isEmpty() && prepared.scan.unreadable.isEmpty()) return@act "Cette carte ne contient aucun fichier."
        analysed = cardTree to ssdTree
        val new = prepared.toCopy.ifEmpty { prepared.plan.files.map { it.candidate } }
        val date = mostFrequentCaptureDate(new.map { it.mtime }, System.currentTimeMillis(), ZoneId.systemDefault())
        mutable.update { it.copy(prepared = prepared, date = date, nearby = TargetFinder(ssd).nearby(date)) }
        null
    }

    /** La dernière carte choisie, ou une autre déjà autorisée en lecture seule si c'est elle qui est branchée. */
    internal fun presentCard(context: Context, memory: CopyMemory) =
        (listOfNotNull(memory.card) + context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && !it.isWritePermission }.map { it.uri })
            .distinct()
            .firstOrNull { SdCard(context, it).isReachable() }
            ?.also { if (it != memory.card) memory.card = it }

    fun leave() = mutable.update { it.copy(prepared = null, error = null) }

    fun moveDate(context: Context, days: Long) = act("Recherche des interventions...") {
        val date = mutable.value.date.plusDays(days)
        val nearby = CopyMemory(context).ssd?.let { TargetFinder(SsdStore(context, it)).nearby(date) }.orEmpty()
        mutable.update { it.copy(date = date, nearby = nearby) }
        null
    }

    /** [existing] : intervention choisie dans la liste, ou null pour en créer une. */
    fun start(
        context: Context,
        existing: ExistingIntervention?,
        animals: String,
        place: String,
        source: String,
        send: Boolean,
        allowMobileData: Boolean,
    ) = act("Démarrage...") {
        val ui = mutable.value
        if (CopyService.isBusy) return@act CopyMessages.BUSY
        val prepared = ui.prepared ?: return@act "Analysez d'abord la carte."
        val supports = CopyMemory(context)
        val ssd = SsdStore(context, supports.ssd ?: return@act "Choisissez d'abord le SSD.")
        if (analysed != supports.card to supports.ssd) {
            mutable.update { it.copy(prepared = null) }
            return@act "La carte ou le SSD a changé depuis l'analyse. Analysez de nouveau la carte."
        }
        val finder = TargetFinder(ssd)
        val target: BackupTarget =
            if (existing != null) finder.attach(existing, source) else finder.create(ui.date, animals, place, source)
        BackupMemory(context).operation = Operation(
            target, isoInstant(System.currentTimeMillis()), prepared.fingerprint.id, send,
            // Relu maintenant : une autre sauvegarde a pu changer la fiche depuis l'analyse.
            olderSafe = matchCard(CardBook(ssd).load().orEmpty(), prepared.fingerprint)?.card?.status == CardStatus.ARCHIVED,
            // Un choix gardé d'une autre carte, et que l'écran n'a pas montré, ne compte pas.
            order = ui.order.limitedTo(prepared.toCopy.map { it.name }),
            sendWhileCopying = send && ui.sendWhileCopying,
        )
        BackupMemory(context).rememberSource(source)
        ready.set(prepared)
        launch(context, prepared, allowMobileData)
    }

    fun resume(context: Context) = act("Reprise...") {
        if (CopyService.isBusy) return@act CopyMessages.BUSY
        ready.set(null)
        launch(context, null, null)
    }

    /** L'envoi est posé tout de suite, appli visible comme Android l'exige : il attendra son premier fichier. */
    private suspend fun launch(context: Context, prepared: PreparedBackup?, allowMobileData: Boolean?): String? {
        val queue = QueueStore.get(context)
        // La copie est prioritaire : un envoi en cours s'arrête, puis reprend après elle.
        val interrupted = SendJobService.running.value && queue.state.value.hasWork
        if (interrupted) {
            SendJobService.pause(context)
            withTimeoutOrNull(PAUSE_WAIT_MS) { RunHub.runs.first { it.active.isEmpty() } }
                ?: return "L'envoi en cours tarde à s'arrêter. Réessayez dans un instant."
        }
        val send = BackupMemory(context).operation?.send == true
        CopyService.startBackup(context)
        mutable.update { it.copy(prepared = null) }
        refresh(context)
        if (!send && !interrupted) return null
        queue.updateSettings { it.copy(allowMobileData = allowMobileData ?: it.allowMobileData, paused = false, blockedBy = null) }
        val scheduled = SendJobService.schedule(context, queue, prepared?.scan?.bytes ?: 0)
        return if (scheduled) null else "La sauvegarde démarre, mais Android a refusé l'envoi. Lancez-le ensuite dans l'onglet Envoi."
    }

    /** Oublie la sauvegarde interrompue. Les fichiers déjà copiés restent sur le SSD. */
    fun forget(context: Context) {
        BackupMemory(context).operation = null
        refresh(context)
    }

    /** Une action à la fois. [action] retourne un message d'erreur, ou null. */
    private fun act(label: String, action: suspend () -> String?) {
        if (!turn.tryLock()) return
        mutable.update { it.copy(busy = label, error = null) }
        CopyModel.error(null)
        scope.launch {
            val problem = try {
                action()
            } catch (e: StorageException) {
                CopyMessages.problem(e.side, e.problem)
            } catch (_: IOException) {
                "Le téléphone n'a pas pu enregistrer cette action. Réessayez."
            } catch (e: RuntimeException) {
                "Action impossible (${e.javaClass.simpleName}). Réessayez."
            }
            mutable.update { it.copy(busy = null, error = problem) }
            turn.unlock()
        }
    }
}
