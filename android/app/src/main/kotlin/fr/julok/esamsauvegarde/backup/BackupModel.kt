package fr.julok.esamsauvegarde.backup

import android.content.Context
import android.database.SQLException
import android.net.Uri
import android.provider.DocumentsContract
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyMessages
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.CopyService
import fr.julok.esamsauvegarde.copy.UnplugWatcher
import fr.julok.esamsauvegarde.copy.requireUsableVolumes
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardBalance
import fr.julok.esamsauvegarde.core.backup.CardState
import fr.julok.esamsauvegarde.core.backup.CopyOrder
import fr.julok.esamsauvegarde.core.backup.ExistingIntervention
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.backup.TargetFinder
import fr.julok.esamsauvegarde.core.backup.isoInstant
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.PlanDecision
import fr.julok.esamsauvegarde.core.naming.RESCUE_FOLDER
import fr.julok.esamsauvegarde.core.naming.mostFrequentCaptureDate
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.SendReadiness
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.drive.JobNetwork
import fr.julok.esamsauvegarde.run.Lane
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.send.QUEUE_CLOSED
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendCheck
import fr.julok.esamsauvegarde.send.SendJobService
import fr.julok.esamsauvegarde.ui.Tone
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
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
    /** Carte branchée en ce moment, reconnue à son contenu. Tenue à jour par [BackupModel.watchCard]. */
    val plugged: PluggedCard = PluggedCard.Unchecked,
    /** Toutes les cartes connues du SSD branché, la plus récente d'abord. */
    val cards: List<CardBalance> = emptyList(),
    /** Fichiers de la carte analysée déjà sur le SSD, mais ni dans Drive ni en file d'envoi : dossier et nombre. */
    val unsent: Map<BackupTarget, Int> = emptyMap(),
    /** Fichiers de la carte analysée encore dans la file d'envoi, en échec compris. */
    val inQueue: Int = 0,
    /** Contrôle avant départ de la dernière sauvegarde lancée avec envoi. */
    val departure: Departure? = null,
    /** Avance à chaque copie retirée de Drive : ce qui a été lu avant ne vaut plus. */
    val era: Int = 0,
) {
    /** Sauvegarde commencée et pas encore terminée : elle peut reprendre avec sa carte. */
    val interrupted: Operation? get() = operation?.takeIf { it.safety == null }

    /** La copie se fait, mais rien ne permet de promettre que l'envoi suivra. */
    val sendBlocked: Boolean get() = error == WITHOUT_QUEUE || error == NOT_SAVED

    /** Rien n'a échoué pour ces messages : ils disent quoi faire. */
    val errorTone: Tone
        get() = if (error in setOf(EMPTY_CARD, SUPPORTS_CHANGED, DRIVE_CHANGED, SEND_REFUSED) || sendBlocked) Tone.WARNING else Tone.FAILURE
}

internal const val EMPTY_CARD = "Rien à sauvegarder : cette carte est vide. " +
    "Si l'appareil y montre des fichiers, ne la formatez pas : rebranchez-la et analysez de nouveau."
internal const val SEND_REFUSED = "La sauvegarde continue, mais Android a refusé l'envoi. Lancez-le ensuite dans l'onglet Envoi."
internal const val WITHOUT_QUEUE = "$QUEUE_CLOSED La copie vers le SSD marche quand même."
private const val NOT_SAVED = "La copie continue, mais le téléphone n'a pas pu enregistrer ce choix pour l'envoi. Libérez de la place, puis réessayez."
internal const val SUPPORTS_CHANGED = "La carte ou le SSD a changé depuis l'analyse. Analysez de nouveau la carte."
private const val UNKNOWN_LOSS = "des fichiers ne sont plus dans Drive, et la file d'envoi ne dit pas lesquels. Libérez de la place dans le téléphone, puis rouvrez l'appli."
private const val TO_REREAD = "un dossier a quitté Drive, et l'appli n'a pas encore pu contrôler les autres. Avec du réseau, ouvrez « Ranger dans Drive », puis le dossier de l'année."
private const val ABSENT = "des fichiers envoyés ne sont plus à leur place dans Drive, et l'appli n'a pas encore pu les contrôler. Avec du réseau, ouvrez « Ranger dans Drive », puis le dossier de l'année."
internal const val DRIVE_CHANGED = "Des copies dans Drive ne comptent plus. Analysez de nouveau la carte."

/** Dossier de Drive où ira cette sauvegarde. Un nom de dossier qui n'est pas une année compte pour l'année en cours. */
internal val BackupTarget.yearNumber: Int get() = year.toIntOrNull() ?: LocalDate.now().year

private const val OTHER_SSD = "Ne pas formater : ses fichiers ne sont pas sur le SSD branché. Branchez celui de la dernière sauvegarde."

/** La carte branchée, par rapport aux bilans connus. Seul [Known] peut autoriser à la formater. */
internal sealed interface PluggedCard {
    /** Pas encore regardé, ou lecture en cours. */
    data object Unchecked : PluggedCard

    data object Absent : PluggedCard

    /** Sans le SSD, rien ne dit ce qui est sauvegardé. */
    data object SsdAbsent : PluggedCard

    /** La carte ou le SSD ne se lit pas. [reason] : phrase à afficher. */
    data class Unreadable(val reason: String) : PluggedCard

    /**
     * [isLast] : c'est la carte du bilan affiché ([BackupUi.operation]). Sinon, ce bilan ne la concerne pas.
     * [savedBefore] : cette sauvegarde est allée au bout avec au moins un fichier sur un SSD. Interrompue, ou sans rien
     * de copié, elle ne dit pas que le SSD branché en est un autre.
     */
    data class Known(val balance: CardBalance, val isLast: Boolean, val savedBefore: Boolean = false) : PluggedCard {
        /** Sa sauvegarde existe, mais le SSD branché ne la montre pas. Seule définition de « autre SSD ». */
        val onOtherSsd: Boolean get() = isLast && savedBefore && balance.state == CardState.NEVER_SAVED
    }

    val advice: String
        get() = when (this) {
            Unchecked -> "Ne pas formater : lecture de la carte en cours."
            Absent -> "Aucune carte branchée."
            SsdAbsent -> "Ne pas formater : branchez le SSD pour contrôler cette carte."
            is Unreadable -> "Ne pas formater : $reason"
            // Sauvegardée, mais ailleurs : dire que rien n'est sur ce SSD ferait croire la sauvegarde perdue.
            is Known -> if (onOtherSsd) OTHER_SSD else balance.advice
        }
}

/** Ce qui était branché, et où en étaient sauvegarde et envoi, à la dernière lecture de la carte. */
internal data class Watched(
    val card: Any?, val ssd: Any?, val operation: Any?, val arrived: Int, val atMs: Long,
    /** [UnplugWatcher.changes] à cet instant : une autre carte peut avoir la même adresse. */
    val changes: Int = 0,
) {
    fun sameSupports(now: Watched) = card == now.card && ssd == now.ssd && changes == now.changes

    /** Rien à relire. Un envoi confirme parfois plusieurs fichiers par seconde : il ne fait pas relire la carte à chaque fois. */
    fun covers(now: Watched): Boolean =
        sameSupports(now) && operation == now.operation && now.atMs - atMs in 0..(if (arrived == now.arrived) READ_AGAIN_MS else ARRIVED_AGAIN_MS)

    companion object {
        const val READ_AGAIN_MS = 60_000L
        const val ARRIVED_AGAIN_MS = 30_000L
    }
}

/** Fichiers pas encore sauvegardés, ou à contrôler. */
internal val PreparedBackup.toCopy: List<ImportCandidate>
    get() = plan.files.filter { it.decision != PlanDecision.SKIP_QUICK }.map { it.candidate }

/** Parcours de sauvegarde : analyser la carte, dire l'intervention, démarrer. */
internal object BackupModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turn = Mutex()

    /** À part de [turn] : regarder la carte ne doit jamais faire ignorer un appui. */
    private val watching = Mutex()
    private val mutable = MutableStateFlow(BackupUi())
    private const val PAUSE_WAIT_MS = 15_000L
    private val ready = AtomicReference<PreparedBackup?>(null)

    /** Carte et SSD de l'analyse affichée. */
    @Volatile private var analysed: Pair<Uri?, Uri?>? = null

    val state: StateFlow<BackupUi> = mutable.asStateFlow()

    /** L'écran a été caché depuis l'analyse : la carte a pu resservir sans que personne ne la voie partir. */
    @Volatile private var hiddenSinceAnalysis = false

    /** [UnplugWatcher.changes] au début de l'analyse affichée. */
    @Volatile private var changesAtAnalysis = 0

    /** Ce que [watchCard] a lu la dernière fois. */
    private var watched: Watched? = null

    /**
     * Reconnaît la carte branchée et calcule son bilan. À appeler toutes les quelques secondes tant que l'écran est
     * visible : la carte n'est parcourue que si quelque chose a changé, ou si la dernière lecture a vieilli.
     * [fresh] : l'écran vient de revenir, la lecture d'avant ne vaut plus rien.
     */
    suspend fun watchCard(context: Context, fresh: Boolean = false) = withContext(Dispatchers.IO) {
        if (!watching.tryLock()) return@withContext
        try {
            UnplugWatcher.start(context)
            if (fresh) notWatched()
            // Pendant une copie, toute la vitesse du lecteur est pour elle.
            if (hasPriorityWork()) notWatched() else look(context.applicationContext)
        } catch (e: RuntimeException) {
            if (e is CancellationException) throw e
            // Base de la file illisible, support qui répond n'importe quoi : aucun bilan, et l'appli reste ouverte.
            watched = null
            mutable.update { it.copy(plugged = PluggedCard.Unreadable("le bilan de cette carte n'a pas pu être fait. Rebranchez la carte et le SSD.")) }
        } finally {
            watching.unlock()
        }
    }

    /** Écran caché : ce qui a été lu ne doit pas réapparaître tel quel au retour. */
    fun stopWatching() {
        hiddenSinceAnalysis = true
        mutable.update { it.copy(plugged = PluggedCard.Unchecked) }
    }

    /** Une carte ou un SSD vient d'être branché ou retiré : le bilan affiché ne vaut plus rien, sans attendre le prochain contrôle. */
    fun supportsChanged() = mutable.update { it.copy(plugged = PluggedCard.Unchecked) }

    private fun hasPriorityWork() = CopyService.isBusy || mutable.value.busy != null

    private fun notWatched() {
        watched = null
        mutable.update { it.copy(plugged = PluggedCard.Unchecked) }
    }

    private fun look(context: Context) {
        val memory = CopyMemory(context)
        val changes = UnplugWatcher.changes
        val card = presentCard(context, memory)
        val ssd = memory.ssd?.let { SsdStore(context, it) }?.takeIf { it.isReachable() }
        val queue = QueueStore.getOrNull(context)?.state?.value
        // Rouverte depuis : ce message serait faux.
        if (queue != null) mutable.update { if (it.error == WITHOUT_QUEUE) it.copy(error = null) else it }
        val mine = BackupMemory(context)
        val now = System.currentTimeMillis()
        val analysis = mutable.value.prepared
        val era = mutable.value.era
        // Retirée, elle peut resservir et revenir : ce qui a été lu avant ne vaut plus rien.
        if (card == null) dropAnalysis(analysis)
        val seen = Watched(
            card, memory.ssd.takeIf { ssd != null },
            // Le nombre de copies : le passage à deux se voit aussitôt, chaque fichier envoyé non.
            listOf(era) + mine.operation?.let { listOf(it.startedAt, it.safety?.copies) }.orEmpty(),
            queue?.items.orEmpty().count { it.status.isArrived }, now, changes,
        )
        if (watched?.covers(seen) == true) return
        if (watched?.sameSupports(seen) != true) mutable.update { it.copy(plugged = PluggedCard.Unchecked) }
        val plugged = try {
            if (ssd != null && queue != null) mine.settle(context, queue)
            when {
                card == null -> PluggedCard.Absent
                ssd == null -> PluggedCard.SsdAbsent
                mine.hasUnknownLoss -> PluggedCard.Unreadable(if (mine.hasToReread) TO_REREAD else if (mine.hasAbsent) ABSENT else UNKNOWN_LOSS)
                else -> {
                    val read = PreparedBackup.inspect(SdCard(context, card), ssd, now, ::hasPriorityWork)
                    // Une action vient de démarrer : cette lecture ne dit pas tout.
                    if (read.scan.isPartial) return notWatched()
                    if (analysis != null && analysed?.first == card && !analysis.hasSameFiles(read)) dropAnalysis(analysis)
                    mine.operation.let { last ->
                        PluggedCard.Known(read.balance, isLast = last.isAbout(read), savedBefore = (last?.safety?.saved ?: 0) > 0)
                    }
                }
            }
        } catch (e: StorageException) {
            PluggedCard.Unreadable(CopyMessages.problem(e.side, e.problem))
        }
        val cards = try {
            if (mine.hasUnknownLoss) emptyList() else ssd?.let(CardBalance::all).orEmpty()
        } catch (_: StorageException) {
            emptyList()
        }
        watched = seen.takeIf { plugged !is PluggedCard.Unreadable }
        // Un support a bougé pendant la lecture : ce bilan est peut-être celui de la carte d'avant.
        val sure = if (UnplugWatcher.changes == changes) plugged else PluggedCard.Unchecked
        // Une copie a quitté Drive pendant cette lecture : elle a pu être comptée.
        mutable.update { if (it.era == era) it.copy(plugged = sure, cards = cards, operation = mine.operation) else it }
    }

    /** Sauf si un appui l'utilise déjà : la sauvegarde relira la carte elle-même. */
    private fun dropAnalysis(analysis: PreparedBackup?) {
        if (analysis != null) mutable.update { if (it.prepared === analysis && it.busy == null) it.copy(prepared = null, error = SUPPORTS_CHANGED) else it }
    }

    private fun PreparedBackup.hasSameFiles(other: PreparedBackup) = scan.files.map { it.candidate } == other.scan.files.map { it.candidate }

    private fun Operation?.isAbout(card: PreparedBackup): Boolean =
        this != null && (fingerprint == card.fingerprint.id || cardId != null && cardId == card.known?.id)

    /** Une copie vient d'être retirée de Drive : rien de ce qui a été lu avant ne vaut encore. */
    fun copiesChanged(context: Context) {
        mutable.update {
            // L'analyse affichée disparaît parfois pendant un envoi, sans aucun appui : dire pourquoi.
            it.copy(era = it.era + 1, plugged = PluggedCard.Unchecked, cards = emptyList(), prepared = null, error = if (it.prepared != null) DRIVE_CHANGED else it.error)
        }
        refresh(context)
    }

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
        val era = mutable.value.era
        val memory = CopyMemory(context)
        val ssdTree = memory.ssd ?: return@act "Choisissez d'abord le SSD."
        val cardTree = presentCard(context, memory) ?: return@act "Aucune carte déjà choisie n'est branchée. Choisissez la carte."
        CopyModel.refresh(context)
        mutable.update { it.copy(prepared = null) }
        requireUsableVolumes(context.contentResolver, cardTree, ssdTree)?.let { return@act it }
        val ssd = SsdStore(context, ssdTree)
        val queue = QueueStore.getOrNull(context)?.state?.value
        // D'abord ce que Drive a confirmé : rien de déjà arrivé ne doit être proposé à l'envoi.
        if (queue != null) BackupMemory(context).settle(context, queue)
        hiddenSinceAnalysis = false
        changesAtAnalysis = UnplugWatcher.changes
        val prepared = PreparedBackup.prepare(SdCard(context, cardTree), ssd, System.currentTimeMillis())
        if (prepared.scan.files.isEmpty() && prepared.scan.unreadable.isEmpty()) return@act EMPTY_CARD
        analysed = cardTree to ssdTree
        val new = prepared.toCopy.ifEmpty { prepared.plan.files.map { it.candidate } }
        val date = mostFrequentCaptureDate(new.map { it.mtime }, System.currentTimeMillis(), ZoneId.systemDefault())
        val nearby = TargetFinder(ssd).nearby(date)
        val (waiting, unsent) = missingOnDrive(prepared).partition { entry -> queue?.isWaiting(entry.sha256) == true }
        mutable.update {
            if (it.era != era) it
            else it.copy(
                prepared = prepared, date = date, nearby = nearby, inQueue = waiting.size,
                unsent = unsent.mapNotNull(::targetOf).groupingBy { target -> target }.eachCount(),
            )
        }
        if (mutable.value.era != era) DRIVE_CHANGED else if (queue == null) WITHOUT_QUEUE else null
    }

    private fun missingOnDrive(prepared: PreparedBackup): List<IndexEntry> {
        val onDrive = prepared.known?.onDrive.orEmpty()
        return prepared.plan.files.filter { it.decision == PlanDecision.SKIP_QUICK }.mapNotNull { it.match }.filter { it.sha256 !in onDrive }
    }

    private fun QueueSnapshot.isWaiting(sha256: String) = items.any { it.upload.sha256 == sha256 && !it.status.isArrived }

    /** Dossier d'une sauvegarde faite par l'appli, ou null si le fichier est rangé autrement. */
    private fun targetOf(entry: IndexEntry): BackupTarget? = entry.path.split('/')
        .takeIf { it.size > 4 && it.first() == RESCUE_FOLDER }?.let { (_, year, intervention, source) -> BackupTarget(year, intervention, source) }

    /** La dernière carte choisie, ou une autre déjà autorisée en lecture seule si c'est elle qui est branchée. */
    internal fun presentCard(context: Context, memory: CopyMemory): Uri? {
        val chosen = memory.card
        // Un fichier choisi pour l'essai d'envoi garde lui aussi une autorisation en lecture seule : ce n'est pas une carte.
        val found = (listOfNotNull(chosen) + context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && !it.isWritePermission }.map { it.uri })
            .distinct()
            .filter(DocumentsContract::isTreeUri)
            .firstOrNull { SdCard(context, it).isReachable() }
        // Interroger les cartes prend du temps : l'utilisateur a pu en choisir une autre pendant ce temps.
        if (found != null && found != chosen) memory.replaceCard(chosen, found)
        return found
    }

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
    ) = begin(context, send, allowMobileData, source) { ui, ssd ->
        val finder = TargetFinder(ssd)
        if (existing != null) finder.attach(existing, source) else finder.create(ui.date, animals, place, source)
    }

    /** Envoie vers Drive ce que cette carte a déjà dans [target] sur le SSD. Rien n'est recopié. */
    fun sendSaved(context: Context, target: BackupTarget, allowMobileData: Boolean) =
        begin(context, send = true, allowMobileData, source = null) { _, _ -> target }

    /** [source] : appareil à proposer la prochaine fois, ou null. */
    private fun begin(
        context: Context, send: Boolean, allowMobileData: Boolean, source: String?, target: (BackupUi, SsdStore) -> BackupTarget,
    ) = act("Démarrage...") {
        val ui = mutable.value
        if (CopyService.isBusy) return@act CopyMessages.BUSY
        val prepared = ui.prepared ?: return@act "Analysez d'abord la carte."
        val supports = CopyMemory(context)
        val ssd = SsdStore(context, supports.ssd ?: return@act "Choisissez d'abord le SSD.")
        if (analysed != supports.card to supports.ssd) {
            mutable.update { it.copy(prepared = null) }
            return@act SUPPORTS_CHANGED
        }
        BackupMemory(context).operation = Operation(
            target(ui, ssd), isoInstant(System.currentTimeMillis()), prepared.fingerprint.id, send,
            // Un choix gardé d'une autre carte, et que l'écran n'a pas montré, ne compte pas.
            order = ui.order.limitedTo(prepared.toCopy.map { it.name }),
            sendWhileCopying = send && ui.sendWhileCopying,
        )
        if (source != null) BackupMemory(context).rememberSource(source)
        ready.set(prepared.takeUnless { hiddenSinceAnalysis || changesAtAnalysis != UnplugWatcher.changes })
        launch(context, prepared, allowMobileData)
    }

    fun resume(context: Context) = act("Reprise...") {
        if (CopyService.isBusy) return@act CopyMessages.BUSY
        ready.set(null)
        launch(context, null, null)
    }

    /** L'envoi est posé tout de suite, appli visible comme Android l'exige : il attendra son premier fichier. */
    private suspend fun launch(context: Context, prepared: PreparedBackup?, allowMobileData: Boolean?): String? {
        // La copie vers le SSD se passe de la file.
        val queue = QueueStore.getOrNull(context)
        // La copie est prioritaire : un envoi en cours s'arrête, puis reprend après elle.
        val interrupted = SendJobService.running.value && queue != null && queue.state.value.hasWork
        if (interrupted) {
            SendJobService.pause(context)
            withTimeoutOrNull(PAUSE_WAIT_MS) { RunHub.runs.first { it.active.isEmpty() } }
                ?: return "L'envoi en cours tarde à s'arrêter. Réessayez dans un instant."
        }
        val operation = BackupMemory(context).operation
        val send = operation?.send == true
        // Lu avant la copie : ne vaut plus rien après elle.
        mutable.update { it.copy(plugged = PluggedCard.Unchecked) }
        CopyService.startBackup(context)
        mutable.update { it.copy(prepared = null, departure = null) }
        refresh(context)
        if (!send && !interrupted) return null
        if (queue == null) return WITHOUT_QUEUE
        try {
            queue.updateSettings { it.copy(allowMobileData = allowMobileData ?: it.allowMobileData, paused = false, blockedBy = null) }
        } catch (_: IOException) {
            return NOT_SAVED
        }
        if (send) checkDeparture(context, operation.target.yearNumber, queue.state.value.settings.allowMobileData)
        val scheduled = scheduleSend(context, queue, prepared?.scan?.bytes ?: 0)
        return if (scheduled) null else SEND_REFUSED
    }

    /** Remplaçable dans les tests : le vrai contrôle interroge Google. */
    @Volatile internal var askDrive: suspend (Context, Boolean, Int) -> SendReadiness =
        { context, allowMobileData, year -> SendCheck.run(context, allowMobileData, year) }

    @Volatile private var checking: Job? = null

    /** À côté de la copie, qui n'attend jamais cette réponse. */
    private fun checkDeparture(context: Context, year: Int, allowMobileData: Boolean) {
        checking?.cancel()
        mutable.update { it.copy(departure = Departure.Checking) }
        checking = scope.launch {
            val readiness = try {
                askDrive(context, allowMobileData, year)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                SendReadiness(SendReadiness.Level.WARNING, SendReadiness.UNVERIFIED)
            } catch (_: RuntimeException) {
                SendReadiness(SendReadiness.Level.WARNING, SendReadiness.UNVERIFIED)
            }
            ensureActive()
            val mobileWouldHelp = !allowMobileData && JobNetwork.departureWarning(context, allowMobileData = false) != null &&
                JobNetwork.departureWarning(context, allowMobileData = true) == null
            mutable.update { it.copy(departure = Departure.Checked(readiness, mobileWouldHelp)) }
            // Le téléphone est peut-être déjà verrouillé : il est encore temps d'agir avant de partir.
            if (readiness.level == SendReadiness.Level.ACTION) {
                RunNotifications.ensureChannels(context)
                RunNotifications.actionNeeded(context, RunKind.QUEUE, "L'envoi vers Drive ne suivra pas. ${readiness.text}")
            }
        }
    }

    /** Depuis l'avertissement de départ : l'onglet Envoi ne propose ce choix qu'une fois des fichiers en file. */
    fun allowMobileData(context: Context) {
        launchSafely {
            val operation = BackupMemory(context).operation?.takeIf { it.send } ?: return@launchSafely
            val queue = QueueStore.get(context)
            queue.updateSettings { it.copy(allowMobileData = true) }
            // Android ne change pas le réseau d'un travail déjà posé : il faut le reposer.
            // Une pause demandée dans l'onglet Envoi reste une pause.
            if (!queue.state.value.settings.paused) {
                SendJobService.pause(context)
                if (!scheduleSend(context, queue)) {
                    mutable.update { it.copy(error = SEND_REFUSED) }
                    return@launchSafely
                }
            }
            checkDeparture(context, operation.target.yearNumber, allowMobileData = true)
        }
    }

    /** Le Drive vient d'être reconnecté : contrôle refait, et envoi reposé s'il avait été refusé. */
    fun reconnected(context: Context) {
        launchSafely {
            val operation = BackupMemory(context).operation?.takeIf { it.send } ?: return@launchSafely
            RunNotifications.clearFinished(context, Lane.SEND)
            val queue = QueueStore.get(context)
            queue.updateSettings { it.copy(blockedBy = null) }
            if (!queue.state.value.settings.paused && (queue.state.value.hasWork || operation.safety == null)) scheduleSend(context, queue)
            checkDeparture(context, operation.target.yearNumber, queue.state.value.settings.allowMobileData)
        }
    }

    /** Oublie la sauvegarde interrompue. Les fichiers déjà copiés restent sur le SSD. */
    fun forget(context: Context) {
        BackupMemory(context).operation = null
        checking?.cancel()
        mutable.update { it.copy(departure = null) }
        refresh(context)
    }

    /** Pendant la copie : un téléphone plein ou une file d'envoi illisible fermerait l'appli, et la copie avec elle. */
    private fun launchSafely(action: () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (_: IOException) {
                mutable.update { it.copy(error = NOT_SAVED) }
            } catch (_: SQLException) {
                mutable.update { it.copy(error = NOT_SAVED) }
            }
        }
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

/** Android peut aussi refuser par une erreur, par exemple si trop de travaux attendent : c'est un refus comme un autre. */
internal fun scheduleSend(context: Context, queue: UploadQueue, expectedBytes: Long = 0): Boolean = try {
    SendJobService.schedule(context, queue, expectedBytes)
} catch (_: RuntimeException) {
    false
}
