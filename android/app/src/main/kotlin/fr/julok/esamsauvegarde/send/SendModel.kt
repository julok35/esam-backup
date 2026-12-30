package fr.julok.esamsauvegarde.send

import android.content.Context
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.backup.WithdrawnStore
import fr.julok.esamsauvegarde.backup.noticeGone
import fr.julok.esamsauvegarde.backup.openFolder
import fr.julok.esamsauvegarde.backup.scheduleSend
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyMessages
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.drive.FolderState
import fr.julok.esamsauvegarde.core.naming.ParsedInterventionName
import fr.julok.esamsauvegarde.core.naming.cleanText
import fr.julok.esamsauvegarde.core.naming.findNearbyInterventions
import fr.julok.esamsauvegarde.core.naming.mostFrequentCaptureDate
import fr.julok.esamsauvegarde.core.naming.normalizeInterventionName
import fr.julok.esamsauvegarde.core.naming.parseInterventionName
import fr.julok.esamsauvegarde.core.queue.FolderMode
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.core.queue.browseOrder
import fr.julok.esamsauvegarde.core.queue.interventionsPath
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.GoogleAuth
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.ui.files
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class SendStep { QUEUE, BROWSE, REVIEW, DESTINATION }

/** Envoi arrêté par son dossier d'arrivée, à continuer dans un autre. */
internal data class Moving(
    /** Dossier désigné au départ, voir `QueueFolder`. */
    val rootId: Long,
    val from: String,
    val files: Int,
    val bytes: Long,
    /** Fichiers déjà dans l'ancien dossier. */
    val arrived: Int,
    /** État de l'ancien dossier : ses fichiers peuvent être en danger. */
    val state: FolderState,
    /** Premiers sous-dossiers des fichiers à envoyer, à retrouver ou à créer dans le nouveau. */
    val tops: List<String>,
    val guess: ParsedInterventionName?,
)

internal data class SendUi(
    val step: SendStep = SendStep.QUEUE,
    /** Phrase décrivant l'action en cours, ou null. */
    val busy: String? = null,
    val error: String? = null,
    /** Dossiers ouverts depuis la racine du SSD. */
    val path: List<LocalEntry> = emptyList(),
    val entries: List<LocalEntry> = emptyList(),
    val chosen: Set<String> = emptySet(),
    val mode: FolderMode = FolderMode.KEEP_FOLDER,
    val plan: SendPlan? = null,
    val unticked: Set<String> = emptySet(),
    /** Dossiers de Drive ouverts depuis celui de l'année. */
    val drivePath: List<DriveItem> = emptyList(),
    val driveFolders: List<DriveItem> = emptyList(),
    val date: LocalDate = LocalDate.now(),
    val moving: Moving? = null,
    /** Dernier favori ouvert : il peut être ailleurs que dans le dossier de l'année. */
    val favorite: String? = null,
) {
    val finalPlan: SendPlan? get() = plan?.without(unticked)
    val hasFolders: Boolean get() = entries.any { it.id in chosen && it.isFolder }

    /** Intervention d'où viennent les fichiers, lue dans les noms de dossiers du SSD : évite de la ressaisir. */
    val interventionGuess: ParsedInterventionName?
        get() = if (moving != null) moving.guess else (entries.filter { it.id in chosen } + path.reversed()).firstNotNullOfOrNull { parseInterventionName(it.name) }

    /** Sert à choisir le dossier de l'année, qui n'est pas toujours l'année en cours. */
    val interventionYear: Int get() = (interventionGuess?.date ?: date).year

    /**
     * Dossier où iront les fichiers. Pour un changement d'arrivée, ouvrir l'intervention elle-même revient à choisir
     * celui qui la contient : ses sous-dossiers y sont retrouvés, jamais une intervention dans une intervention.
     */
    val landing: DriveItem?
        get() = drivePath.lastOrNull().let { here ->
            if (drivePath.size > 1 && !completesFavorite && moving?.tops?.singleOrNull() == here?.name) drivePath[drivePath.size - 2] else here
        }

    /** Un favori qui est déjà l'intervention à envoyer : elle est complétée sur place, son dossier parent peut être inconnu de l'appli. */
    val completesFavorite: Boolean
        get() = drivePath.lastOrNull().let { here -> here != null && here.id == favorite && moving?.tops?.singleOrNull() == here.name }

    /** Interventions de la même date ou des trois jours précédents d'abord, puis les plus récentes. */
    val sortedDriveFolders: List<DriveItem>
        get() {
            val nearby = findNearbyInterventions(driveFolders.map { it.name }, date).map { it.name }
            return driveFolders.sortedWith(
                compareBy<DriveItem> { folder -> nearby.indexOf(folder.name).let { if (it < 0) Int.MAX_VALUE else it } }
                    .thenByDescending { it.name.lowercase(Locale.ROOT) },
            )
        }
}

/** Parcours d'envoi : choisir sur le SSD, vérifier, choisir le dossier de Drive, lancer. */
internal object SendModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Nombre de pauses demandées : chaque pause a son numéro. */
    private val pauses = AtomicInteger()

    /** Numéro de la dernière pause retenue, sans les périmées. Une action demandée avant elle ne doit pas relancer l'envoi. */
    private val kept = AtomicInteger()
    private val mutable = MutableStateFlow(SendUi())
    private val openedQueue = MutableStateFlow<UploadQueue?>(null)
    private const val NOT_OPENED = "$QUEUE_CLOSED Libérez de la place dans le téléphone, puis rouvrez l'onglet Envoi."
    private val http by lazy { DriveClient.newHttpClient() }

    /** Remplacé dans les tests : le vrai interroge Google. */
    internal var askDrive: (Context) -> DriveClient = ::google

    val state: StateFlow<SendUi> = mutable.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val queue: Flow<QueueSnapshot> = openedQueue.filterNotNull().flatMapLatest { it.state }

    fun open(context: Context) {
        scope.launch {
            val queue = QueueStore.getOrNull(context) ?: run {
                // Téléphone plein, le plus souvent. Sans ceci l'appli se fermerait, et une copie avec elle. L'écran le
                // dit, et la notification aussi : on peut être dans un autre onglet.
                mutable.update { it.copy(error = NOT_OPENED) }
                RunNotifications.ensureChannels(context)
                return@launch RunNotifications.actionNeeded(context, RunKind.QUEUE, NOT_OPENED)
            }
            // Rouverte après un échec : l'ancien message serait faux.
            mutable.update { if (it.error == NOT_OPENED) it.copy(error = null) else it }
            openedQueue.value = queue
            // Appli visible, donc Android accepte : sans attendre l'essai suivant, qui peut être lointain.
            val item = queue.state.value.items.firstOrNull { it.status == ItemStatus.PENDING } ?: return@launch
            val settings = queue.state.value.settings
            if (settings.blockedBy == SendJobService.SSD_AWAY && !settings.paused && SsdSupport(context).isReachable(item)) {
                scheduleSend(context, queue)
            }
        }
    }

    /** Après un échec d'ouverture. L'effacement du message montre que l'appui a compté. */
    fun reopen(context: Context) {
        mutable.update { it.copy(error = null) }
        open(context)
    }

    /** Recommence le choix, directement dans les interventions de l'année si le SSD est rangé par l'appli. */
    fun startChoosing(context: Context) = act(context, "Lecture du SSD...") {
        val tree = ssd(context) ?: return@act "Choisissez d'abord le SSD."
        val path = interventionsPath(tree.rootId, tree)
        val entries = browseOrder(tree.children(path.lastOrNull()?.id ?: tree.rootId))
        mutable.update { SendUi(SendStep.BROWSE, it.busy, path = path, entries = entries) }
        null
    }

    fun openFolder(context: Context, folder: LocalEntry) = browse(context) { it + folder }

    /** Retour à l'écran précédent. */
    fun back(context: Context) {
        val ui = mutable.value
        when (ui.step) {
            SendStep.QUEUE -> Unit
            SendStep.BROWSE -> if (ui.path.isEmpty()) close() else browse(context) { it.dropLast(1) }
            SendStep.REVIEW -> mutable.update { it.copy(step = SendStep.BROWSE, plan = null, error = null) }
            SendStep.DESTINATION ->
                if (ui.drivePath.size > 1) openDrive(context) { it.dropLast(1) }
                else if (ui.plan == null) close()
                else mutable.update { it.copy(step = SendStep.REVIEW, error = null) }
        }
    }

    fun close() = mutable.update { SendUi(busy = it.busy) }

    private fun browse(context: Context, move: (List<LocalEntry>) -> List<LocalEntry>) = act(context, "Lecture du dossier...") {
        val tree = ssd(context) ?: return@act "Choisissez d'abord le SSD."
        val path = move(mutable.value.path)
        val entries = browseOrder(tree.children(path.lastOrNull()?.id ?: tree.rootId))
        mutable.update { it.copy(path = path, entries = entries, chosen = emptySet()) }
        null
    }

    fun toggle(entry: LocalEntry) = mutable.update {
        it.copy(chosen = if (entry.id in it.chosen) it.chosen - entry.id else it.chosen + entry.id)
    }

    fun chooseAll(all: Boolean) =
        mutable.update { it.copy(chosen = if (all) it.entries.mapTo(HashSet()) { entry -> entry.id } else emptySet()) }

    /** Parcourt tout ce qui est choisi et montre le total. */
    fun review(context: Context, mode: FolderMode = FolderMode.KEEP_FOLDER) = act(context, "Comptage des fichiers...") {
        val tree = ssd(context) ?: return@act "Choisissez d'abord le SSD."
        val ui = mutable.value
        val plan = SendPlan.build(ui.entries.filter { it.id in ui.chosen }, mode, tree, known = SsdStore(context, checkNotNull(CopyMemory(context).ssd)).knownFiles())
        val date = mostFrequentCaptureDate(
            plan.files.map { it.lastModified }, System.currentTimeMillis(), ZoneId.systemDefault(),
        )
        mutable.update { it.copy(step = SendStep.REVIEW, mode = mode, plan = plan, unticked = emptySet(), date = date) }
        null
    }

    fun tick(key: String) = mutable.update {
        it.copy(unticked = if (key in it.unticked) it.unticked - key else it.unticked + key)
    }

    fun tickAll(all: Boolean) = mutable.update {
        it.copy(unticked = if (all) emptySet() else it.plan?.files.orEmpty().mapTo(HashSet()) { file -> file.key })
    }

    fun chooseDestination(context: Context) = act(context, "Lecture de Drive...") {
        val ui = mutable.value
        val year = DriveSettingsStore.get(context).settings.value.folderFor(ui.interventionYear)
            ?: return@act "Connectez-vous d'abord et choisissez le dossier de l'année."
        val client = client(context)
        val root = client.openFolder(context, year.id, year.name, "Choisissez-en un autre.")
        val folders = client.listChildren(root).filter { it.isFolder }
        mutable.update { it.copy(step = SendStep.DESTINATION, drivePath = listOf(root), driveFolders = folders) }
        null
    }

    fun openDriveFolder(context: Context, folder: DriveItem) = openDrive(context) { it + folder }

    /** Dossier gardé en favori, qui peut être ailleurs que dans celui de l'année. */
    fun openFavorite(context: Context, id: String) = act(context, "Lecture de Drive...") {
        val client = client(context)
        val name = DriveSettingsStore.get(context).settings.value.favorites.firstOrNull { it.id == id }?.name ?: "Ce dossier"
        val folder = client.openFolder(context, id, name)
        if (folder.canAddChildren == false) return@act "Votre compte n'a pas le droit d'ajouter des fichiers dans « ${folder.name} »."
        val folders = client.listChildren(folder).filter { it.isFolder }
        mutable.update { it.copy(drivePath = it.drivePath.take(1) + folder, driveFolders = folders, favorite = folder.id) }
        null
    }

    private fun openDrive(context: Context, move: (List<DriveItem>) -> List<DriveItem>) = act(context, "Lecture de Drive...") {
        val path = move(mutable.value.drivePath)
        val client = client(context)
        val folders = client.listChildren(client.openFolder(context, path.last().id, path.last().name)).filter { it.isFolder }
        mutable.update { it.copy(drivePath = path, driveFolders = folders) }
        null
    }

    fun moveDate(days: Long) = mutable.update { it.copy(date = it.date.plusDays(days)) }

    fun createIntervention(context: Context, animals: String, place: String) {
        val name = normalizeInterventionName(mutable.value.date, animals, place)
        if (name == null) mutable.update { it.copy(error = "Indiquez au moins l'animal ou le lieu.") }
        else createFolder(context, name)
    }

    /** Crée un dossier dans celui qui est ouvert, puis l'ouvre. Un dossier du même nom est repris. */
    fun createFolder(context: Context, input: String) = act(context, "Création du dossier...") {
        val name = cleanText(input)
        if (name.isEmpty()) return@act "Donnez un nom au dossier."
        val client = client(context)
        val parent = mutable.value.drivePath.last()
        val existing = client.listChildren(parent).firstOrNull { it.isFolder && it.name == name }
        val folder = existing ?: client.createFolder(parent.id, name)
        val folders = if (existing == null) emptyList() else client.listChildren(folder).filter { it.isFolder }
        mutable.update { it.copy(drivePath = it.drivePath + folder, driveFolders = folders) }
        null
    }

    /** Met en file dans le dossier de Drive ouvert, et lance. */
    fun launch(context: Context, allowMobileData: Boolean) = act(context, "Mise en file...") {
        val ui = mutable.value
        val plan = ui.finalPlan?.takeIf { it.files.isNotEmpty() } ?: return@act "Aucun fichier coché."
        val target = ui.drivePath.last()
        val queue = QueueStore.get(context)
        queue.add(plan, TargetFolder(target.id, target.name), System.currentTimeMillis())
        queue.updateSettings { it.copy(allowMobileData = allowMobileData, paused = false, blockedBy = null) }
        mutable.update { SendUi(busy = it.busy) }
        schedule(context, queue)
    }

    /**
     * « Choisir un autre dossier » : la liste est gardée, seule son arrivée change. Ouvre le dossier de l'année de
     * l'intervention. S'il est perdu lui aussi, le plus souvent parce que c'est lui, l'écran demande d'abord d'en
     * désigner un nouveau avec Google, puis rappelle ceci.
     */
    fun chooseElsewhere(context: Context) = act(context, "Lecture de Drive...") {
        val state = QueueStore.get(context).state.value
        val left = state.items.filter { !it.status.isArrived }.sortedBy { it.status != ItemStatus.PENDING }
        if (left.isEmpty()) return@act null
        val client = client(context)
        val roots = left.map { state.pathOf(it.folderId).first() }.distinct()
        val refused = failureGroups(left).firstOrNull { it.otherFolder }?.items?.first()
        // Tous, même après le premier refus : un dossier perdu retire des copies du bilan.
        fun stateOf(id: String) = client.folderState(id).also { if (it.losesCopies) noticeGone(context, id, isFolder = true, drive = client) }
        val states = roots.associateWith { stateOf(checkNotNull(it.driveId)) }
        val root = roots.firstOrNull { states[it] != FolderState.OPEN }
            ?: refused?.let { state.pathOf(it.folderId).first() } ?: roots.first()
        val files = state.leftUnder(root.id)
        val tops = files.mapNotNull { state.pathOf(it.folderId).getOrNull(1)?.name }.distinct()
        val titles = state.batches.filter { batch -> files.any { it.batchId == batch.id } }.map { it.title }
        val moving = Moving(
            root.id, root.name, files.size, files.sumOf { it.size },
            state.arrivedIn(checkNotNull(root.driveId)), states.getValue(root), tops,
            (tops + root.name + titles).firstNotNullOfOrNull(::parseInterventionName),
        )
        val fresh = SendUi(SendStep.DESTINATION, mutable.value.busy, moving = moving, date = moving.guess?.date ?: LocalDate.now())
        val store = DriveSettingsStore.get(context)
        var year = store.settings.value.folderFor(fresh.interventionYear)
        while (year != null && stateOf(year.id) != FolderState.OPEN) {
            val lost = year.id
            // Le dossier actuel se remplace avec Google. Un ancien s'oublie, sinon la prochaine sauvegarde y retournerait.
            if (lost == store.settings.value.folder?.id) {
                year = null
            } else {
                store.update { it.forgetting(lost) }
                year = store.settings.value.folderFor(fresh.interventionYear)
            }
        }
        if (year == null) {
            mutable.value = fresh
            return@act null
        }
        val item = client.getItem(year.id)
        val folders = client.listChildren(item).filter { it.isFolder }
        mutable.value = fresh.copy(drivePath = listOf(item), driveFolders = folders)
        null
    }

    /** Continue la même liste dans le dossier de Drive ouvert. Rien n'est supprimé, ni renvoyé si c'est déjà arrivé. */
    fun moveHere(context: Context) = act(context, "Changement de dossier...") {
        val ui = mutable.value
        val moving = ui.moving ?: return@act null
        val target = ui.landing ?: return@act null
        val queue = QueueStore.get(context)
        // Tout s'enregistre d'abord : si le téléphone est plein, l'envoi en cours n'a pas été arrêté pour rien.
        val refused = failureGroups(queue.state.value.leftUnder(moving.rootId)).filter { it.otherFolder }.flatMap { it.items }
        queue.retarget(moving.rootId, TargetFolder(target.id, target.name), withoutTop = ui.completesFavorite)
        refused.forEach { queue.retry(it.id) }
        queue.updateSettings { it.copy(paused = false, blockedBy = null) }
        queue.retryNow()
        mutable.update { SendUi(busy = it.busy) }
        // Un envoi en train de s'arrêter dans l'ancien dossier ne verrait pas la nouvelle liste.
        SendJobService.pause(context)
        schedule(context, queue)
    }

    fun resume(context: Context) = act(context, "Reprise...") {
        val queue = QueueStore.get(context)
        queue.updateSettings { it.copy(paused = false, blockedBy = null) }
        queue.retryNow()
        schedule(context, queue)
    }

    /** Drive vient d'être reconnecté : l'envoi que Google avait arrêté repart. Une pause demandée reste une pause. */
    fun reconnected(context: Context) = act(context, "Reprise...") {
        val queue = QueueStore.get(context)
        queue.updateSettings { it.copy(blockedBy = null) }
        if (queue.state.value.settings.paused) return@act null
        queue.retryNow()
        schedule(context, queue)
    }

    fun setMobileData(context: Context, allowed: Boolean) = act(context, "Changement de réseau...") {
        val queue = QueueStore.get(context)
        queue.updateSettings { it.copy(allowMobileData = allowed) }
        // Android ne change pas le réseau d'un travail en cours : il faut le reposer.
        if ((queue.state.value.hasWork || QueueFeed.state.value != null) && !queue.state.value.settings.paused) {
            SendJobService.pause(context)
            schedule(context, queue)
        } else {
            null
        }
    }

    fun pause(context: Context) {
        keep(pauses.incrementAndGet())
        act(context, "Mise en pause...") {
            hold(context, QueueStore.get(context))
            null
        }
    }

    private fun keep(pause: Int) = kept.updateAndGet { maxOf(it, pause) }

    private fun hold(context: Context, queue: UploadQueue) {
        try {
            queue.updateSettings { it.copy(paused = true) }
        } finally {
            // Téléphone plein : la pause ne survivra pas à l'appli, mais l'envoi s'arrête maintenant.
            SendJobService.pause(context)
        }
        RunNotifications.paused(context, pausedText(queue.state.value), SendOrderReceiver.resume(context))
    }

    private fun pausedText(queue: QueueSnapshot): String {
        val left = queue.items.count { it.status == ItemStatus.PENDING }
        return if (left == 0) "Il reprendra où il en était." else "Reste ${files(left)}. L'envoi reprendra où il en était."
    }

    /** Vrai s'il reste quelque chose à envoyer, ou une copie en cours qui va remplir la file. */
    private fun expectsWork(context: Context, queue: UploadQueue) =
        queue.state.value.hasWork || QueueFeed.state.value != null || BackupMemory(context).operation?.awaitsBackup == true

    /**
     * « Mettre en pause » dans la notification. Tout de suite, sans attendre l'action en cours dans l'appli : elle peut
     * attendre Google une minute. [done] est toujours appelé, une fois l'ordre exécuté ou écarté.
     */
    fun pauseFromNotification(context: Context, done: () -> Unit) {
        val pause = pauses.incrementAndGet()
        scope.launch {
            val problem = try {
                problemOf {
                    val queue = QueueStore.get(context)
                    // Dernier fichier arrivé entre-temps : la pause resterait posée sur le prochain envoi, que personne n'a voulu arrêter.
                    if (expectsWork(context, queue)) {
                        // Avant de la poser : une action qui la lèverait au même instant la remettra en finissant.
                        keep(pause)
                        hold(context, queue)
                    }
                    null
                }
            } finally {
                done()
            }
            if (problem != null) mutable.update { it.copy(error = problem) }
        }
    }

    /** Après un redémarrage du téléphone, Android a effacé la notification : rien ne dirait plus que l'envoi attend un geste. */
    fun remindPause(context: Context, done: () -> Unit) {
        scope.launch {
            try {
                val queue = QueueStore.getOrNull(context) ?: return@launch
                val settings = queue.state.value.settings
                // SSD absent : Android garde l'envoi et le relancera seul.
                val waits = settings.paused || settings.blockedBy != null && !SendJobService.isPending(context)
                if (waits && queue.state.value.hasWork) showPaused(context, queue)
            } finally {
                done()
            }
        }
    }

    private fun showPaused(context: Context, queue: UploadQueue) {
        val settings = queue.state.value.settings
        val cause = settings.blockedBy
        // Une cause qui demande un geste dans l'appli ne se lève pas depuis la notification.
        if (cause != null) RunNotifications.paused(context, "$cause Appuyez ici pour ouvrir l'appli.", resume = null, if (settings.paused) "Envoi en pause" else "Envoi arrêté")
        else RunNotifications.paused(context, pausedText(queue.state.value), SendOrderReceiver.resume(context))
    }

    /** « Reprendre » dans la notification. Ne lève que la pause, et seulement si Android accepte l'envoi. */
    fun resumeFromNotification(context: Context, done: () -> Unit) = order(context, "Reprise...", done) {
        val queue = QueueStore.get(context)
        val settings = queue.state.value.settings
        if (!settings.paused || !expectsWork(context, queue)) {
            // Déjà repris dans l'appli, ou plus rien à envoyer.
            RunNotifications.clearPaused(context)
            return@order null
        }
        if (settings.blockedBy != null) {
            showPaused(context, queue)
            return@order null
        }
        queue.updateSettings { it.copy(paused = false) }
        queue.retryNow()
        val accepted = try {
            SendJobService.schedule(context, queue)
        } catch (_: RuntimeException) {
            false
        }
        if (accepted) return@order null
        // Appli hors de l'écran, Android peut refuser. La pause est remise : sinon plus rien ne dirait que l'envoi est arrêté.
        queue.updateSettings { it.copy(paused = true) }
        RunNotifications.paused(context, REFUSED_FROM_NOTIFICATION, resume = null)
        null
    }

    private const val REFUSED_FROM_NOTIFICATION = "Android n'a pas laissé repartir l'envoi d'ici. Appuyez ici pour ouvrir l'appli, puis sur « Reprendre l'envoi »."

    /** Relance un échec, ou tous ceux qu'une relance peut réparer. */
    fun retry(context: Context, id: Long? = null) = act(context, "Relance...") {
        val queue = QueueStore.get(context)
        val useless = if (id == null) failureGroups(queue.state.value.items).filterNot { it.canRetry }.flatMap { it.items } else emptyList()
        queue.retry(id)
        useless.forEach { before -> queue.modify(before.id) { before } }
        queue.updateSettings { it.copy(paused = false, blockedBy = null) }
        schedule(context, queue)
    }

    /** [onRemoved] reçoit le fichier une fois son retrait enregistré, pour pouvoir l'annuler. */
    fun remove(context: Context, id: Long, onRemoved: (QueueItem) -> Unit) = act(context, "Retrait de la file...") {
        val queue = QueueStore.get(context)
        queue.remove(setOf(id)).firstOrNull()?.let(onRemoved)
        if (!queue.state.value.hasWork) RunNotifications.clearPaused(context)
        null
    }

    /** Remet un fichier retiré il y a quelques secondes. L'envoi a pu se terminer sans lui : il repart, sauf en pause. */
    fun restore(context: Context, item: QueueItem) = order(context, "Remise dans la file...") {
        val queue = QueueStore.get(context)
        // Arrivé juste avant son retrait, puis mis à la corbeille : remis dans la file, il rendrait sa copie à la carte.
        if (item.status.isArrived && item.upload.sha256 in WithdrawnStore(context).hashes) return@order "La copie de ce fichier dans Drive ne compte plus : choisissez-le de nouveau pour le renvoyer."
        if (!queue.restore(item)) return@order "La file a changé entre-temps : ce fichier n'y a pas été remis. Il est sur le SSD, vous pouvez le choisir de nouveau."
        val settings = queue.state.value.settings
        if (queue.item(item.id)?.status != ItemStatus.PENDING || settings.paused || settings.blockedBy != null) null else schedule(context, queue)
    }

    /** Oublie toute la file. Rien n'est supprimé, ni sur le SSD ni sur Drive. */
    fun clear(context: Context) = act(context, "Effacement de la file...") {
        SendJobService.pause(context)
        val queue = QueueStore.get(context)
        queue.clear()
        RunNotifications.clearPaused(context)
        // Une sauvegarde en cours, dont aucun fichier n'était encore dans la file, aura besoin de l'envoi.
        schedule(context, queue)
    }

    private fun schedule(context: Context, queue: UploadQueue): String? = when {
        !queue.state.value.hasWork && QueueFeed.state.value == null -> null
        SendJobService.schedule(context, queue) -> null
        else -> "Android a refusé de lancer l'envoi. Gardez l'appli ouverte à l'écran, puis appuyez sur « Reprendre l'envoi »."
    }

    private fun ssd(context: Context) = CopyMemory(context).ssd?.let { SsdTree(context.contentResolver, it) }

    private fun client(context: Context) = askDrive(context)

    private fun google(context: Context) = DriveClient(GoogleAuth(context)) { http }

    /** Une action à la fois, ignorée si l'écran est déjà occupé. [action] retourne un message d'erreur, ou null. */
    private fun act(context: Context, label: String, action: suspend () -> String?) {
        val asked = pauses.get()
        if (claim(label)) scope.launch { perform(context, asked, action) }
    }

    /** Attend la fin de l'action en cours au lieu d'être ignoré : pour un geste qui ne pourra pas être refait. */
    private fun order(context: Context, label: String, done: () -> Unit = {}, action: suspend () -> String?) {
        val asked = pauses.get()
        scope.launch {
            try {
                while (!claim(label)) mutable.first { it.busy == null }
                perform(context, asked, action)
            } finally {
                done()
            }
        }
    }

    /** Vrai si la place était libre. Un seul changement d'état : dès que l'écran se dit libre, un appui compte. */
    private fun claim(label: String): Boolean {
        while (true) {
            val before = mutable.value
            if (before.busy != null) return false
            if (mutable.compareAndSet(before, before.copy(busy = label, error = null))) return true
        }
    }

    /** À appeler une fois la place prise ; la rend toujours. [asked] : pauses déjà demandées au moment de l'appui. */
    private suspend fun perform(context: Context, asked: Int, action: suspend () -> String?) {
        var problem: String? = "Action interrompue. Réessayez."
        var seen = asked
        try {
            problem = problemOf(action)
            // Une pause demandée depuis a pu être levée par cette action, commencée avant elle : la plus récente gagne.
            seen = kept.get()
            if (seen > asked) {
                problemOf {
                    val queue = QueueStore.get(context)
                    if (expectsWork(context, queue)) hold(context, queue)
                    null
                }?.let { problem = it }
            }
        } finally {
            mutable.update { it.copy(busy = null, error = problem) }
            // Pause touchée entre le dernier regard et la libération de l'écran : refusée par [claim], elle serait perdue.
            if (kept.get() > maxOf(seen, asked)) act(context, "Mise en pause...") {
                val queue = QueueStore.get(context)
                if (expectsWork(context, queue)) hold(context, queue)
                null
            }
        }
    }

    private suspend fun problemOf(action: suspend () -> String?): String? = try {
        action()
    } catch (e: StorageException) {
        CopyMessages.problem(StorageSide.DESTINATION, e.problem)
    } catch (e: DriveException) {
        e.userMessage
    } catch (_: QueueNotSavedException) {
        "La file ne s'enregistre pas. Libérez de la place dans le téléphone, puis réessayez."
    } catch (_: IOException) {
        "Pas de réponse. Vérifiez la connexion Internet, puis réessayez."
    } catch (e: RuntimeException) {
        "Action impossible (${e.javaClass.simpleName}). Réessayez."
    }
}
