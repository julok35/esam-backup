// État de l'onglet Fichiers : support affiché, dossier ouvert, et voyants de chaque fichier.
package fr.julok.esamsauvegarde.files

import android.content.Context
import fr.julok.esamsauvegarde.backup.BackupJob
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.backup.CopyLive
import fr.julok.esamsauvegarde.backup.SdCard
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyMessages
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.UnplugWatcher
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.presence.Activity
import fr.julok.esamsauvegarde.core.presence.Inventory
import fr.julok.esamsauvegarde.core.presence.Level
import fr.julok.esamsauvegarde.core.presence.Place
import fr.julok.esamsauvegarde.core.presence.Presence
import fr.julok.esamsauvegarde.core.presence.PresenceBook
import fr.julok.esamsauvegarde.core.presence.SeenFile
import fr.julok.esamsauvegarde.core.presence.SeenFolder
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.GoogleAuth
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import fr.julok.esamsauvegarde.send.SendModel
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SeenRow(val file: SeenFile, val presences: Map<Place, Presence>)

internal data class FilesUi(
    val place: Place = Place.CARD,
    /** Dossiers ouverts depuis la racine du support. */
    val path: List<SeenFolder> = emptyList(),
    val folders: List<SeenFolder> = emptyList(),
    val rows: List<SeenRow> = emptyList(),
    /** Supports en cours de lecture, ou pas encore lus : l'écran ne doit pas les dire vides. */
    val loading: Set<Place> = Place.entries.toSet(),
    /** Pourquoi un support n'est pas lu, en français simple. */
    val problems: Map<Place, String> = emptyMap(),
    /** Dossiers et fichiers que la carte refuse de donner. */
    val unreadable: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = folders.isEmpty() && rows.isEmpty()
}

/** Lit les trois supports en parallèle, puis tient les voyants à jour pendant une copie ou un envoi. */
internal object FilesModel {
    private class NotReady(message: String) : Exception(message)

    /** Ce qui a été lu d'un support, ou la raison pour laquelle rien n'a pu l'être. */
    private data class Side<T>(
        val content: T? = null, val loading: Boolean = false, val problem: String? = null,
        /** Relecture demandée pendant une lecture : celle-ci décrit peut-être un autre support, et ne sera pas montrée. */
        val again: Boolean = false,
    )

    private data class Sources(val card: Side<CardView>, val ssd: Side<SsdView>, val drive: Side<DriveView>)

    private data class Position(val place: Place = Place.CARD, val paths: Map<Place, List<SeenFolder>> = emptyMap()) {
        val path: List<SeenFolder> get() = paths[place].orEmpty()
    }

    private data class Moves(
        val queue: QueueSnapshot, val sending: Map<Long, FileProgress>, val copy: CopyLive, val arrivedBefore: Set<String>?,
        val backupRunning: Boolean,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val card = MutableStateFlow(Side<CardView>())
    private val ssd = MutableStateFlow(Side<SsdView>())
    private val drive = MutableStateFlow(Side<DriveView>())
    private val arrivedBefore = MutableStateFlow<Set<String>?>(null)
    private val position = MutableStateFlow(Position())
    private val http by lazy { DriveClient.newHttpClient() }

    /** Supports choisis lors de la dernière lecture : un autre choix périme tout. */
    @Volatile private var readFrom: List<Any?>? = null
    @Volatile private var readAtMs = 0L

    /** [UnplugWatcher.changes] à la dernière lecture : une autre carte peut avoir la même adresse. */
    @Volatile private var readChanges = 0

    val state: StateFlow<FilesUi> = combine(
        combine(card, ssd, drive, ::Sources),
        position,
        combine(queue(), SendJobService.live, BackupJob.live, arrivedBefore, backupRunning(), ::Moves),
        ::Triple,
    ).conflate().transform { (sources, position, moves) ->
        emit(compute(sources, position, moves))
        // Une copie donne des nouvelles à chaque instant : l'écran n'en a pas besoin autant.
        delay(SCREEN_PERIOD_MS)
    }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), FilesUi())

    /** La file s'ouvre après coup : ne pas l'attendre pour montrer les fichiers. */
    private fun queue(): Flow<QueueSnapshot> = SendModel.queue.onStart { emit(QueueSnapshot()) }

    private fun backupRunning(): Flow<Boolean> = RunHub.runs.map { it.active(RunKind.BACKUP) != null }.distinctUntilChanged()

    fun show(place: Place) = position.update { it.copy(place = place) }

    /** Un second appui, avant que l'écran ait changé, n'ouvre pas le dossier une deuxième fois. */
    fun open(folder: SeenFolder) = move { if (it.lastOrNull()?.key == folder.key) it else it + folder }

    fun back() = move { it.dropLast(1) }

    private fun move(change: (List<SeenFolder>) -> List<SeenFolder>) =
        position.update { it.copy(paths = it.paths + (it.place to change(it.path))) }

    /** Relit les trois supports. [ifOld] : seulement si la dernière lecture ne vaut plus. */
    fun refresh(context: Context, ifOld: Boolean = false) {
        val app = context.applicationContext
        val choices = choices(app)
        val old = choices != readFrom || System.currentTimeMillis() - readAtMs > OLD_AFTER_MS
        if (ifOld && !old) return
        if (choices != readFrom) {
            // Un autre support : ses dossiers ne sont pas ceux d'avant.
            readFrom?.let { before ->
                position.update { it.copy(paths = it.paths.filterKeys { place -> choices[place.ordinal] == before[place.ordinal] }) }
                // Ni ses fichiers, même le temps de la lecture : l'écran donne déjà le nom du nouveau.
                Place.entries.filter { choices[it.ordinal] != before[it.ordinal] }.forEach(::forget)
            }
        }
        readFrom = choices
        readAtMs = System.currentTimeMillis()
        readChanges = UnplugWatcher.changes
        readCard(app)
        readSsd(app)
        readDrive(app)
    }

    private fun forget(place: Place) = when (place) {
        Place.CARD -> card.update { it.copy(content = null) }
        Place.SSD -> ssd.update { it.copy(content = null) }
        Place.DRIVE -> drive.update { it.copy(content = null) }
    }

    /** Un support débranché ou rebranché doit se voir sans rien toucher : à appeler régulièrement. */
    suspend fun watch(context: Context) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        UnplugWatcher.start(app)
        if (choices(app) != readFrom) return@withContext refresh(app)
        val changes = UnplugWatcher.changes
        if (changes != readChanges) {
            readChanges = changes
            forget(Place.CARD)
            forget(Place.SSD)
            readCard(app)
            readSsd(app)
            return@withContext
        }
        val memory = CopyMemory(app)
        val cardThere = memory.card?.let { SdCard(app, it).isReachable() } == true
        // Pendant une lecture, le contenu n'est pas encore connu : en demander une autre à chaque passage n'en finirait pas.
        if (!card.value.loading && cardThere != (card.value.content != null)) readCard(app)
        val ssdThere = memory.ssd?.let { SsdStore(app, it).isReachable() } == true
        if (!ssd.value.loading && ssdThere != (ssd.value.content != null)) readSsd(app)
    }

    /** Dans l'ordre des [Place]. */
    private fun choices(context: Context): List<Any?> = CopyMemory(context).let {
        listOf(it.card, it.ssd, DriveSettingsStore.get(context).settings.value.folder?.id)
    }

    private fun readCard(app: Context) = read(card, StorageSide.SOURCE) {
        val tree = BackupModel.presentCard(app, CopyMemory(app))
            ?: throw NotReady("Carte non branchée, ou pas encore choisie dans l'onglet Carte.")
        // La carte branchée peut être une autre, déjà autorisée.
        readFrom?.let { before ->
            if (before[Place.CARD.ordinal] != tree) {
                forget(Place.CARD)
                position.update { it.copy(paths = it.paths - Place.CARD) }
            }
            readFrom = listOf(tree) + before.drop(1)
        }
        CopyModel.refresh(app)
        CardView(app, tree)
    }

    private fun readSsd(app: Context) = read(ssd, StorageSide.DESTINATION) {
        SsdView(app, CopyMemory(app).ssd ?: throw NotReady("Choisissez d'abord le SSD dans l'onglet Carte."))
    }

    private fun readDrive(app: Context) = read(drive, StorageSide.DESTINATION) {
        // Avant la lecture : un envoi qui arrive pendant celle-ci peut manquer dans la liste.
        val arrived = QueueStore.get(app).state.value.items.filter { it.status.isArrived }.mapTo(HashSet()) { it.upload.attemptId }
        try {
            val folder = DriveSettingsStore.get(app).settings.value.folder
                ?: throw NotReady("Drive non connecté. Connectez-le dans l'onglet Envoi.")
            DriveView(DriveClient(GoogleAuth(app)) { http }, folder.id)
        } finally {
            arrivedBefore.value = arrived
        }
    }

    private fun <T> read(side: MutableStateFlow<Side<T>>, storage: StorageSide, action: () -> T) {
        val before = side.getAndUpdate { if (it.loading) it.copy(again = true) else it.copy(loading = true, again = false) }
        if (before.loading) return
        scope.launch {
            while (true) {
                val result = try {
                    Side(action())
                } catch (e: NotReady) {
                    Side(problem = e.message)
                } catch (e: StorageException) {
                    Side(problem = CopyMessages.problem(storage, e.problem))
                } catch (e: DriveException) {
                    Side(problem = e.userMessage)
                } catch (_: IOException) {
                    Side(problem = "Pas de réponse de Drive. Vérifiez la connexion Internet, puis appuyez sur « Actualiser ».")
                } catch (e: RuntimeException) {
                    Side(problem = "Lecture impossible (${e.javaClass.simpleName}). Appuyez sur « Actualiser ».")
                }
                if (!side.getAndUpdate { if (it.again) it.copy(again = false) else result }.again) return@launch
            }
        }
    }

    private fun compute(sources: Sources, position: Position, moves: Moves): FilesUi {
        val sides = mapOf(Place.CARD to sources.card, Place.SSD to sources.ssd, Place.DRIVE to sources.drive)
        val problems = sides.mapNotNull { (place, side) -> side.problem?.let { place to it } }.toMap()
        val ui = FilesUi(
            position.place, position.path,
            loading = sides.filterValues { it.loading || (it.content == null && it.problem == null) }.keys, problems = problems,
            unreadable = if (position.place == Place.CARD) sources.card.content?.unreadable.orEmpty() else emptyList(),
        )
        val level = try {
            when (position.place) {
                Place.CARD -> sources.card.content?.level(position.path)
                Place.SSD -> sources.ssd.content?.level(position.path)
                Place.DRIVE -> sources.drive.content?.level(position.path)
            } ?: Level()
        } catch (e: StorageException) {
            return ui.copy(problems = problems + (position.place to CopyMessages.problem(StorageSide.DESTINATION, e.problem)))
        }
        val book = PresenceBook(
            Inventory(sources.card.content?.files, sources.ssd.content?.files(moves.copy.saved), sources.drive.content?.files),
            Activity(moves.copy.current, moves.queue.items, moves.sending, moves.arrivedBefore, moves.backupRunning),
        )
        return ui.copy(folders = level.folders, rows = level.files.map { SeenRow(it, book.of(it)) })
    }

    private const val SCREEN_PERIOD_MS = 250L
    private const val STOP_AFTER_MS = 5_000L
    private const val OLD_AFTER_MS = 30_000L
}
