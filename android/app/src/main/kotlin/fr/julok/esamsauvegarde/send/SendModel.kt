package fr.julok.esamsauvegarde.send

import android.content.Context
import android.database.SQLException
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyMessages
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.naming.ParsedInterventionName
import fr.julok.esamsauvegarde.core.naming.cleanText
import fr.julok.esamsauvegarde.core.naming.findNearbyInterventions
import fr.julok.esamsauvegarde.core.naming.mostFrequentCaptureDate
import fr.julok.esamsauvegarde.core.naming.normalizeInterventionName
import fr.julok.esamsauvegarde.core.naming.parseInterventionName
import fr.julok.esamsauvegarde.core.queue.FolderMode
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.LocalEntry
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
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

internal enum class SendStep { QUEUE, BROWSE, REVIEW, DESTINATION }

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
) {
    val finalPlan: SendPlan? get() = plan?.without(unticked)
    val hasFolders: Boolean get() = entries.any { it.id in chosen && it.isFolder }

    /** Intervention d'où viennent les fichiers, lue dans les noms de dossiers du SSD : évite de la ressaisir. */
    val interventionGuess: ParsedInterventionName?
        get() = (entries.filter { it.id in chosen } + path.reversed()).firstNotNullOfOrNull { parseInterventionName(it.name) }

    /** Sert à choisir le dossier de l'année, qui n'est pas toujours l'année en cours. */
    val interventionYear: Int get() = (interventionGuess?.date ?: date).year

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
    private val turn = Mutex()
    private val mutable = MutableStateFlow(SendUi())
    private val openedQueue = MutableStateFlow<UploadQueue?>(null)
    private const val NOT_OPENED = "La file d'envoi ne s'ouvre pas : rien ne part vers Drive. Gardez les cartes. Libérez de la " +
        "place dans le téléphone, puis rouvrez l'onglet Envoi."
    private val http by lazy { DriveClient.newHttpClient() }

    val state: StateFlow<SendUi> = mutable.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val queue: Flow<QueueSnapshot> = openedQueue.filterNotNull().flatMapLatest { it.state }

    fun open(context: Context) {
        scope.launch {
            val queue = try {
                QueueStore.get(context)
            } catch (_: SQLException) {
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
                SendJobService.schedule(context, queue)
            }
        }
    }

    /** Après un échec d'ouverture. L'effacement du message montre que l'appui a compté. */
    fun reopen(context: Context) {
        mutable.update { it.copy(error = null) }
        open(context)
    }

    /** Recommence le choix, directement dans les interventions de l'année si le SSD est rangé par l'appli. */
    fun startChoosing(context: Context) = act("Lecture du SSD...") {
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

    private fun browse(context: Context, move: (List<LocalEntry>) -> List<LocalEntry>) = act("Lecture du dossier...") {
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
    fun review(context: Context, mode: FolderMode = FolderMode.KEEP_FOLDER) = act("Comptage des fichiers...") {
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

    fun chooseDestination(context: Context) = act("Lecture de Drive...") {
        val ui = mutable.value
        val year = DriveSettingsStore.get(context).settings.value.folderFor(ui.interventionYear)
            ?: return@act "Connectez-vous d'abord et choisissez le dossier de l'année."
        val client = client(context)
        val root = client.getItem(year.id)
        if (root.trashed) return@act "Le dossier « ${root.name} » est dans la corbeille de Drive. Choisissez-en un autre."
        val folders = client.listChildren(root).filter { it.isFolder }
        mutable.update { it.copy(step = SendStep.DESTINATION, drivePath = listOf(root), driveFolders = folders) }
        null
    }

    /** Range Drive sans rien envoyer : mêmes dossiers, même création, sans fichier. */
    fun organize(context: Context) = act("Lecture de Drive...") {
        val year = DriveSettingsStore.get(context).settings.value.folderFor(LocalDate.now().year)
            ?: return@act "Connectez-vous d'abord et choisissez le dossier de l'année."
        val client = client(context)
        val root = client.getItem(year.id)
        if (root.trashed) return@act "Le dossier « ${root.name} » est dans la corbeille de Drive. Choisissez-en un autre."
        val folders = client.listChildren(root).filter { it.isFolder }
        mutable.update { SendUi(SendStep.DESTINATION, it.busy, drivePath = listOf(root), driveFolders = folders) }
        null
    }

    fun openDriveFolder(context: Context, folder: DriveItem) = openDrive(context) { it + folder }

    private fun openDrive(context: Context, move: (List<DriveItem>) -> List<DriveItem>) = act("Lecture de Drive...") {
        val path = move(mutable.value.drivePath)
        val folders = client(context).listChildren(path.last()).filter { it.isFolder }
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
    fun createFolder(context: Context, input: String) = act("Création du dossier...") {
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
    fun launch(context: Context, allowMobileData: Boolean) = act("Mise en file...") {
        val ui = mutable.value
        val plan = ui.finalPlan?.takeIf { it.files.isNotEmpty() } ?: return@act "Aucun fichier coché."
        val target = ui.drivePath.last()
        val queue = QueueStore.get(context)
        queue.add(plan, TargetFolder(target.id, target.name), System.currentTimeMillis())
        queue.updateSettings { it.copy(allowMobileData = allowMobileData, paused = false, blockedBy = null) }
        mutable.update { SendUi(busy = it.busy) }
        schedule(context, queue)
    }

    fun resume(context: Context) = act("Reprise...") {
        val queue = QueueStore.get(context)
        queue.updateSettings { it.copy(paused = false, blockedBy = null) }
        queue.retryNow()
        schedule(context, queue)
    }

    /** Drive vient d'être reconnecté : l'envoi que Google avait arrêté repart. Une pause demandée reste une pause. */
    fun reconnected(context: Context) = act("Reprise...") {
        val queue = QueueStore.get(context)
        queue.updateSettings { it.copy(blockedBy = null) }
        if (queue.state.value.settings.paused) return@act null
        queue.retryNow()
        schedule(context, queue)
    }

    fun setMobileData(context: Context, allowed: Boolean) = act("Changement de réseau...") {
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

    fun pause(context: Context) = act("Mise en pause...") {
        QueueStore.get(context).updateSettings { it.copy(paused = true) }
        SendJobService.pause(context)
        null
    }

    /** Relance un échec, ou tous ceux qu'une relance peut réparer. */
    fun retry(context: Context, id: Long? = null) = act("Relance...") {
        val queue = QueueStore.get(context)
        val useless = if (id == null) failureGroups(queue.state.value.items).filterNot { it.canRetry }.flatMap { it.items } else emptyList()
        queue.retry(id)
        useless.forEach { before -> queue.modify(before.id) { before } }
        queue.updateSettings { it.copy(paused = false, blockedBy = null) }
        schedule(context, queue)
    }

    fun remove(context: Context, id: Long) = act("Retrait de la file...") {
        QueueStore.get(context).remove(setOf(id))
        null
    }

    /** Oublie toute la file. Rien n'est supprimé, ni sur le SSD ni sur Drive. */
    fun clear(context: Context) = act("Effacement de la file...") {
        SendJobService.pause(context)
        val queue = QueueStore.get(context)
        queue.clear()
        // Une sauvegarde en cours, dont aucun fichier n'était encore dans la file, aura besoin de l'envoi.
        schedule(context, queue)
    }

    private fun schedule(context: Context, queue: UploadQueue): String? = when {
        !queue.state.value.hasWork && QueueFeed.state.value == null -> null
        SendJobService.schedule(context, queue) -> null
        else -> "Android a refusé de lancer l'envoi. Gardez l'appli ouverte à l'écran, puis appuyez sur « Reprendre l'envoi »."
    }

    private fun ssd(context: Context) = CopyMemory(context).ssd?.let { SsdTree(context.contentResolver, it) }

    private fun client(context: Context) = DriveClient(GoogleAuth(context)) { http }

    /** Une action à la fois. [action] retourne un message d'erreur, ou null. */
    private fun act(label: String, action: suspend () -> String?) {
        if (!turn.tryLock()) return
        mutable.update { it.copy(busy = label, error = null) }
        scope.launch {
            val problem = try {
                action()
            } catch (e: StorageException) {
                CopyMessages.problem(StorageSide.DESTINATION, e.problem)
            } catch (e: DriveException) {
                e.userMessage
            } catch (_: IOException) {
                "Pas de réponse. Vérifiez la connexion Internet, puis réessayez."
            } catch (e: RuntimeException) {
                "Action impossible (${e.javaClass.simpleName}). Réessayez."
            }
            mutable.update { it.copy(busy = null, error = problem) }
            turn.unlock()
        }
    }
}
