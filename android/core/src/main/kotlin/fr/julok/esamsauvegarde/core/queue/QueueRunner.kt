package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.backup.Flights
import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.DamagedCopy
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveUpload
import fr.julok.esamsauvegarde.core.drive.UploadConfig
import fr.julok.esamsauvegarde.core.drive.UploadControl
import fr.julok.esamsauvegarde.core.drive.UploadResult
import fr.julok.esamsauvegarde.core.drive.UploadSource
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.drive.UploadStateStore
import fr.julok.esamsauvegarde.core.drive.UploadStatus
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.ProgressListener
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

data class QueueConfig(
    /** Essais avant de déclarer un fichier en échec. */
    val maxAttempts: Int = 4,
    val retryBaseMs: Long = 15_000,
    val retryMaxMs: Long = 10 * 60_000L,
    /** Sans réseau depuis ce temps, l'exécution rend la main et Android la relancera. */
    val maxOfflineMs: Long = 60 * 60_000L,
    /** Au-delà, un fichier compte comme gros : un petit part toujours à côté. */
    val bigFileBytes: Long = 64L shl 20,
    val pollMs: Long = 500,
    /** Un fichier bloqué laisse vite sa place aux autres, et sera repris plus tard. */
    val upload: UploadConfig = UploadConfig(maxStallMs = 3 * 60_000L),
)

enum class QueueStatus {
    /** Plus rien en attente. Il peut rester des échecs. */
    FINISHED,

    /** Arrêté de l'extérieur. */
    STOPPED,

    /** Julok doit agir : la phrase est dans [QueueOutcome.message] et enregistrée dans la file. */
    BLOCKED,

    /** SSD débranché : reprise possible dès son retour. */
    SSD_LOST,

    /** Pas de réseau utilisable depuis trop longtemps. */
    OFFLINE,
}

data class QueueOutcome(
    val status: QueueStatus, val message: String,
    /** Fichiers faux restés dans Drive sous un vrai nom, déjà dits dans [message]. Voir [QueueRunner.damagedInDrive]. */
    val damaged: String? = null,
)

/** Ce que l'exécution demande à l'appli. */
interface QueueSupport {
    /** Ouvre un fichier du SSD, ou lève [fr.julok.esamsauvegarde.core.storage.StorageException]. */
    fun source(item: QueueItem): UploadSource

    /** Vrai si le SSD de ce fichier répond en ce moment. */
    fun isReachable(item: QueueItem): Boolean

    /**
     * Le dossier ou le fichier de Drive [driveId] est à la corbeille, ou introuvable. Au retour, ce qui y était arrivé
     * ([QueueSnapshot.lossUnder]) ne doit plus être dans la file, ni compter comme copie d'une carte. Lève une
     * IOException si ce n'est pas enregistré. Appelé d'un fil d'envoi, parfois plusieurs fois pour le même.
     */
    fun onGone(driveId: String)

    /** Pareil pour un fichier qui n'est pas forcément dans la file, de contenu [sha256] si Drive l'a dit. */
    fun onFileGone(fileId: String, sha256: String?) = onGone(fileId)
}

/**
 * Vide la file d'envoi : plusieurs fichiers à la fois, un échec n'arrête jamais les autres. Chaque
 * fichier est vérifié par son empreinte avant d'être compté. Une instance ne sert qu'à une exécution.
 */
class QueueRunner(
    private val queue: UploadQueue,
    private val support: QueueSupport,
    private val tokens: AccessTokens,
    private val progress: ProgressListener,
    private val journal: Journal,
    private val config: QueueConfig = QueueConfig(),
    private val baseUrl: HttpUrl = DriveClient.GOOGLE_URL,
    private val now: () -> Long = System::currentTimeMillis,
    /**
     * Ce qu'une sauvegarde en cours va encore ajouter à la file, ou null si elle est complète. Tant qu'il
     * reste quelque chose, une file vide attend au lieu de se terminer.
     */
    private val coming: () -> Coming? = { null },
    private val http: () -> OkHttpClient,
) {
    private class Flight(val control: UploadControl, val big: Boolean, val folderId: Long, val content: Any?, first: UploadState) {
        /** Dernier état de cet envoi, même si sa ligne a été retirée ou part ailleurs. */
        @Volatile var upload = first
        @Volatile var progress: FileProgress? = null
    }

    private val clock = { System.nanoTime() / 1_000_000 }
    private val flights = ConcurrentHashMap<Long, Flight>()
    private val folderControl = UploadControl()
    private val client = DriveClient(tokens, baseUrl, folderControl, minOf(config.upload.checksumPollMs, DriveClient.CONFIRM_MS), http)
    private val destination = Destination(queue, client, flights::containsKey, support)
    private val hashed = AtomicLong()
    private val sent = AtomicLong()
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    /** Première raison d'arrêter toute la file. */
    @Volatile private var ending: QueueOutcome? = null
    @Volatile private var lastAnswer = clock()

    private val looseCheck = LooseCheck(queue, client, destination, journal, config.upload.checksumWaitMs, config.upload.checksumPollMs, clock)

    val limit = ParallelLimit(clock)

    /** Fichiers en cours, pour l'écran. */
    fun live(): Map<Long, FileProgress> = buildMap {
        flights.forEach { (id, flight) -> put(id, flight.progress ?: FileProgress(FileProgress.Stage.PREPARING, 0)) }
    }

    /** Arrête tout. L'avancement est déjà enregistré. */
    fun stop() = end(QueueStatus.STOPPED, "Envoi arrêté. Il reprendra où il en était.")

    /** Change de réseau : [switch] est exécuté avant toute nouvelle requête. */
    fun restartConnections(switch: () -> Unit) {
        switch()
        (flights.values.map { it.control } + folderControl).forEach { it.restartConnection() }
    }

    /** Appel bloquant, jusqu'à la fin de la file ou un arrêt. */
    fun run(): QueueOutcome {
        journal.log("queue_started", counts())
        while (true) {
            val before = sent.get()
            launchReady()
            if (flights.isEmpty()) {
                val outcome = ending ?: if (coming() == null && nothingLeft() && looseIsOver()) finished() else null
                // Attendre le prochain fichier copié n'est pas une panne de réseau.
                if (!queue.state.value.hasWork) lastAnswer = clock()
                if (outcome != null) {
                    journal.log("queue_ended", counts() + ("status" to outcome.status.name))
                    return outcome.takeIf { it.status == QueueStatus.FINISHED }
                        ?: outcome.copy(damaged = damagedInDrive(queue.state.value.items, queue.state.value.loose))
                }
            }
            lock.withLock { changed.awaitNanos(config.pollMs * 1_000_000) }
            limit.onBytes(sent.get() - before, flights.size >= limit.value)
            // Un fichier retiré de la file, ou envoyé ailleurs, s'arrête aussitôt.
            flights.forEach { (id, flight) -> if (queue.item(id)?.folderId != flight.folderId) flight.control.cancel() }
            report()
        }
    }

    private fun counts(): Map<String, Any?> = queue.state.value.items.groupingBy { it.status }.eachCount()
        .entries.associate { it.key.name.lowercase() to it.value }

    private fun end(status: QueueStatus, message: String) {
        lock.withLock {
            if (ending == null) ending = QueueOutcome(status, message)
            changed.signalAll()
        }
        flights.values.forEach { it.control.cancel() }
        folderControl.cancel()
    }

    private fun launchReady() {
        while (ending == null && flights.size < limit.value) {
            val item = next() ?: return
            val flight = Flight(UploadControl(), item.size > config.bigFileBytes, item.folderId, content(item), item.upload)
            flights[item.id] = flight
            queue.startOver(item.id)
            // Un arrêt demandé à l'instant n'a peut-être pas vu ce nouvel envoi.
            if (ending != null) flight.control.cancel()
            thread(name = "esam-envoi-${item.id}") { work(item, flight) }
        }
    }

    /**
     * Dans l'ordre de la file, les fichiers jamais essayés d'abord. Un petit passe à côté des gros, sans rien
     * leur coûter ; l'inverse ferait attendre les petits que Julok a choisi d'envoyer en premier. Ceux qui ont déjà attendu
     * passent dans l'ordre de leur rendez-vous : sinon, un fichier dont le contenu est déjà en route passerait sans fin
     * devant celui qu'il attend.
     */
    private fun next(): QueueItem? {
        val time = now()
        val leaving = flights.values.mapNotNullTo(HashSet()) { it.content }
        val ready = queue.state.value.items.filter {
            it.status == ItemStatus.PENDING && isDue(it, time) && !flights.containsKey(it.id) && content(it) !in leaving
        }.sortedWith(compareBy({ it.attempts > 0 || it.retryAtMs != 0L }, { it.retryAtMs }))
        val onlyBig = flights.isNotEmpty() && flights.values.all { it.big }
        val small = if (onlyBig) ready.firstOrNull { it.size <= config.bigFileBytes } else null
        return small ?: ready.firstOrNull()
    }

    /**
     * Le même contenu vers le même dossier, depuis deux SSD ou deux copies : l'un après l'autre, sinon aucun des deux
     * ne verrait l'autre déjà arrivé, et Drive le garderait en double. Null si l'empreinte n'est pas encore connue.
     */
    private fun content(item: QueueItem): Any? = (item.upload.expectedSha256 ?: item.upload.sha256)?.let { (queue.folder(item.folderId)?.driveId ?: item.folderId) to it }

    /** Une attente plus longue que la plus longue possible : l'heure du téléphone a reculé, le délai ne veut plus rien dire. */
    private fun isDue(item: QueueItem, time: Long) = item.retryAtMs <= time || item.retryAtMs - time > config.retryMaxMs

    /** En fin de file, redonne une dernière chance à chaque échec. Vrai s'il ne reste vraiment rien. */
    private fun nothingLeft(): Boolean {
        val items = queue.state.value.items
        if (items.any { it.status == ItemStatus.PENDING }) return false
        val failed = items.filter { it.status == ItemStatus.FAILED && !it.lastPassDone }
        if (failed.isEmpty()) return true
        journal.log("queue_last_pass", mapOf("files" to failed.size))
        saving {
            failed.forEach { item ->
                queue.modify(item.id) {
                    it.copy(
                        status = ItemStatus.PENDING, attempts = config.maxAttempts - 1, retryAtMs = 0, lastPassDone = true,
                    )
                }
            }
        }
        return false
    }

    /** Dernier essai de renommage des fichiers faux que Google avait refusé de renommer. */
    private fun setDamagedAside() {
        saving {
            queue.state.value.loose.filter { it.isWrong }.forEach { copy ->
                if (copy.asDamaged?.let(destination::setAside) == true) queue.settled(copy.upload)
            }
        }
        queue.state.value.items.filter { it.upload.damaged.isNotEmpty() }.forEach(::setDamagedAside)
    }

    private fun setDamagedAside(item: QueueItem) {
        val left = item.upload.damaged.filterNot(destination::setAside)
        journal.log("damaged_left_in_drive", mapOf("item" to item.id, "files" to left.size))
        if (left.size < item.upload.damaged.size) {
            saving { queue.modify(item.id) { it.copy(upload = it.upload.copy(damaged = left)) } }
        }
    }

    private fun looseIsOver(): Boolean {
        var over = false
        saving { over = looseCheck.isOver() }
        return over && ending == null
    }

    private fun finished(): QueueOutcome {
        setDamagedAside()
        ending?.let { return it }
        val items = queue.state.value.items
        val loose = queue.state.value.loose
        val totals = QueueTotals.of(items)
        val text = when (totals.filesFailed) {
            0 -> "Envoi terminé : ${totals.filesArrived} fichier(s) dans Drive, " + if (loose.any { !it.isWrong }) "vérifiés." else "tous vérifiés."
            else -> "${totals.filesArrived} fichier(s) dans Drive, vérifiés. ${totals.filesFailed} en échec, à relancer."
        }
        val damaged = damagedInDrive(items, loose)
        return QueueOutcome(QueueStatus.FINISHED, listOfNotNull(text, incompleteFlights(items), damaged).joinToString(" "), damaged)
    }

    private fun work(item: QueueItem, flight: Flight) {
        try {
            val result = try {
                upload(item, flight)
            } catch (e: StorageException) {
                UploadResult(UploadStatus.SOURCE_LOST, SSD_LOST, e.problem.name)
            }
            journal.log(
                "file_result",
                mapOf("item" to item.id, "bytes" to item.size, "status" to result.status.name, "reason" to result.reason),
            )
            saving { settle(item, flight.upload, result) }
        } catch (e: Exception) {
            // Même une IOException oubliée : dans ce fil, elle fermerait l'appli.
            journal.log("file_crash", mapOf("item" to item.id, "type" to e.javaClass.simpleName))
            saving { retryLater(item, "Erreur imprévue (${e.javaClass.simpleName}).") }
        } finally {
            flights.remove(item.id)
            lock.withLock { changed.signalAll() }
        }
    }

    private fun upload(item: QueueItem, flight: Flight): UploadResult = DriveUpload(
        source = support.source(item),
        store = ItemStore(item, flight),
        tokens = tokens,
        control = flight.control,
        progress = { phase, done, _ -> onFileProgress(flight, phase, done) },
        journal = tagged(item.id),
        config = config.upload,
        baseUrl = baseUrl,
        arrange = { state -> destination.arrange(item, state) },
        onFolderGone = { folderSeenGone(item) },
        onAbandoned = { queue.leave(it) },
        onRefusal = { refusal ->
            if (!refusal.noAnswer) lastAnswer = clock()
            if (refusal.httpCode == 403 || refusal.httpCode == 429) limit.onThrottled()
        },
        http = http,
    ).run(item.upload)

    private fun onFileProgress(flight: Flight, phase: Phase, done: Long) {
        val old = flight.progress
        val stage = when (phase) {
            Phase.UPLOAD -> FileProgress.Stage.SENDING
            Phase.WAITING -> if (old?.stage == FileProgress.Stage.SENDING) old.stage else FileProgress.Stage.CHECKING
            else -> FileProgress.Stage.PREPARING
        }
        flight.progress = FileProgress(stage, done)
        val gained = if (old?.stage == stage) (done - old.bytesDone).coerceAtLeast(0) else 0
        if (stage == FileProgress.Stage.SENDING) {
            if (gained > 0) lastAnswer = clock()
            sent.addAndGet(gained)
        } else if (stage == FileProgress.Stage.PREPARING) {
            hashed.addAndGet(gained)
        }
    }

    /** Une seule progression pour toute la file, à partir de celle de chaque fichier. */
    private fun report() {
        val live = live()
        val stages = live.values.map { it.stage }
        val totals = QueueTotals.of(queue.state.value.items, live, coming())
        when {
            FileProgress.Stage.SENDING in stages -> progress.onProgress(Phase.UPLOAD, totals.bytesSent, totals.bytesToSend)
            FileProgress.Stage.PREPARING in stages -> progress.onProgress(Phase.HASH, hashed.get(), totals.bytesToSend)
            else -> progress.onProgress(Phase.WAITING, totals.bytesSent, totals.bytesToSend)
        }
    }

    /** Ce que cet envoi a fait ne concerne plus un fichier qui part maintenant vers un autre dossier : null, et rien ne change. */
    private fun change(item: QueueItem, change: (QueueItem) -> QueueItem): QueueItem? =
        queue.modify(item.id) { if (it.folderId == item.folderId) change(it) else it }?.takeIf { it.folderId == item.folderId }

    /** [upload] : où en est vraiment cet envoi. La ligne, elle, a pu être retirée, remise ou envoyée ailleurs entre-temps. */
    private fun settle(item: QueueItem, upload: UploadState, result: UploadResult) {
        when (result.status) {
            UploadStatus.VERIFIED -> {
                if (!arrive(item, upload, ItemStatus.SENT)) {
                    if (queue.isOvertaken(item.id, upload)) return overtaken(item)
                    // Drive a bien reçu ce que le SSD contient, mais ce n'est plus le fichier de la carte.
                    setAside(item, upload)
                    return fail(item, DriveUpload.NOT_THE_CARD_COPY_TEXT)
                }
                queue.settled(upload)
                destination.arrived(item.folderId, item.id, upload)
            }
            UploadStatus.ALREADY_THERE -> {
                // L'envoi commencé ici ne sert plus. Drive l'a peut-être reçu quand même : à contrôler.
                queue.leave(upload)
                // Le fichier reconnu n'est pas à cet envoi : noté seulement sur une ligne arrivée, il n'est jamais repris ni renommé.
                val known = upload.redirected().copy(fileId = result.recognizedId)
                if (!arrive(item, known, ItemStatus.ALREADY_THERE)) {
                    if (queue.isOvertaken(item.id, known)) overtaken(item) else fail(item, DriveUpload.NOT_THE_CARD_COPY_TEXT)
                }
            }
            // Drive a pu tout recevoir juste avant l'arrêt : le prochain envoi relit la liste au lieu d'envoyer un double.
            UploadStatus.CANCELLED -> destination.forget(item.folderId)
            UploadStatus.AUTHORIZATION_REQUIRED -> end(QueueStatus.BLOCKED, result.message)
            UploadStatus.SOURCE_LOST -> sourceLost(item, result)
            UploadStatus.STALLED -> when (result.reason) {
                DriveUpload.NETWORK -> offline(item)
                DriveUpload.FOLDER_GONE -> folderGone(item)
                else -> retryLater(item, SLOW_DRIVE)
            }
            UploadStatus.SOURCE_CHANGED -> retryLater(item, "Le fichier du SSD a changé pendant l'envoi.")
            UploadStatus.SENT_UNVERIFIED -> {
                // Un envoi commencé finit dans l'ancien dossier, peut-être à la corbeille avec d'autres fichiers déjà comptés.
                destination.look(item.folderId)
                retryLater(item, "Envoyé, mais Drive n'a pas confirmé son contenu.")
            }
            UploadStatus.MISMATCH -> {
                setAside(item, upload)
                retryLater(item, "Le fichier reçu par Drive était différent. Il est renvoyé en entier.")
            }
            UploadStatus.ACTION_REQUIRED -> when (result.reason) {
                Destination.SAME_CONTENT -> change(item) { it.copy(retryAtMs = now() + config.retryBaseMs) }
                in BLOCKING -> end(QueueStatus.BLOCKED, result.message)
                else -> fail(item, result.message)
            }
        }
    }

    /** Drive dit ce fichier bon, mais un autre écran vient de voir son dossier perdu : il repart, vers un dossier vivant. */
    private fun overtaken(item: QueueItem) {
        change(item) { it.copy(upload = it.upload.redirected()) }
        folderGone(item)
    }

    /** Le dossier a quitté Drive pendant cet envoi : rien n'y compte. */
    private fun folderGone(item: QueueItem) {
        folderSeenGone(item)
        // Une seconde fois de suite : quelqu'un le retire de Drive. Insister renverrait tout, peut-être en données mobiles.
        if (queue.item(item.id)?.problem == GONE) fail(item, GONE, lastPassDone = true) else retryLater(item, GONE)
    }

    /**
     * Seul endroit prévenu qu'un dossier a quitté Drive pendant un envoi, à la reprise comme à la vérification. Le chemin
     * est relu avant tout octet par [Destination]. Les cartes dont les fichiers étaient là repassent au rouge tout de suite,
     * et non à la fin du renvoi.
     */
    private fun folderSeenGone(item: QueueItem) {
        destination.forgetAll()
        destination.look(item.folderId)
    }

    /** Faux si l'empreinte de la carte, apprise par la file pendant l'envoi, en dément le contenu, ou si le dossier a été vu perdu : la ligne ne change pas. */
    private fun arrive(item: QueueItem, upload: UploadState, status: ItemStatus): Boolean {
        val line = change(item) {
            val known = it.upload.withProgressOf(upload)
            if (known.differsFromCard) it else it.copy(status = status, problem = null, upload = known)
        } ?: return true
        if (line.status != status && !queue.isOvertaken(item.id, upload)) journal.log("source_differs_from_card", mapOf("item" to item.id))
        return line.status == status
    }

    /**
     * D'abord le renommage : si l'appli est tuée entre les deux, la vérification le refera. C'est l'exemplaire de Drive
     * qui est faux : il perd son nom même si la ligne n'est plus là.
     */
    private fun setAside(item: QueueItem, upload: UploadState) {
        val wrong = upload.fileId?.let { DamagedCopy(it, upload.name) }
        val renamed = wrong != null && destination.setAside(item.folderId, wrong)
        journal.log("mismatch_set_aside", mapOf("item" to item.id, "renamed" to renamed))
        val left = wrong.takeUnless { renamed }
        // En une fois : l'appli tuée au milieu oublierait que ce fichier est faux.
        val line = queue.modify(item.id) {
            val again = if (it.folderId == item.folderId) it.copy(upload = it.upload.restarted()) else it
            if (left != null) again.withDamaged(left) else again
        }
        if (left != null && line == null) queue.leave(upload, isWrong = true) else queue.settled(upload)
    }

    private fun QueueItem.withDamaged(copy: DamagedCopy) = copy(upload = upload.copy(damaged = (upload.damaged + copy).distinct()))

    private fun sourceLost(item: QueueItem, result: UploadResult) {
        if (!support.isReachable(item)) return end(QueueStatus.SSD_LOST, SSD_LOST)
        // Le SSD répond : seul ce fichier pose problème.
        if (result.reason == StorageProblem.DISCONNECTED.name) fail(item, "Fichier introuvable sur le SSD.")
        else retryLater(item, "Lecture impossible sur le SSD.")
    }

    /** Une coupure de réseau n'est la faute d'aucun fichier : elle ne compte pas comme un essai raté. */
    private fun offline(item: QueueItem) {
        change(item) { it.copy(retryAtMs = now() + config.retryBaseMs) }
        if (clock() - lastAnswer >= config.maxOfflineMs) {
            end(QueueStatus.OFFLINE, "Pas de réseau depuis trop longtemps. L'envoi reprendra tout seul.")
        }
    }

    private fun retryLater(item: QueueItem, problem: String) {
        // Reçu mais pas confirmé : un autre envoi du même contenu doit relire la liste pour le voir.
        if (queue.item(item.id)?.upload?.fileId != null) destination.forget(item.folderId)
        change(item) {
            // Drive a gardé de nouveaux octets : le fichier avance, ses essais ratés d'avant ne comptent plus.
            val before = if (it.upload.confirmedBytes > item.upload.confirmedBytes) 0 else it.attempts
            val attempts = before + 1
            val delay = (config.retryBaseMs shl before.coerceAtMost(20)).coerceAtMost(config.retryMaxMs)
            if (attempts >= config.maxAttempts) it.copy(status = ItemStatus.FAILED, attempts = attempts, problem = problem)
            else it.copy(attempts = attempts, retryAtMs = now() + delay, problem = problem)
        }
    }

    /** Réessayer tout de suite ne servirait à rien. */
    private fun fail(item: QueueItem, problem: String, lastPassDone: Boolean = item.lastPassDone) {
        destination.forget(item.folderId)
        change(item) { it.copy(status = ItemStatus.FAILED, attempts = it.attempts + 1, problem = problem, lastPassDone = lastPassDone) }
    }

    /** La file ne s'enregistre plus : continuer empêcherait une reprise sûre. */
    private fun saving(action: () -> Unit) = try {
        action()
    } catch (e: IOException) {
        journal.log("queue_not_saved", mapOf("type" to e.javaClass.simpleName))
        end(QueueStatus.BLOCKED, "Impossible d'enregistrer l'avancement. Libérez de la place dans le téléphone.")
    }

    private fun tagged(id: Long) = object : Journal {
        override fun log(event: String, data: Map<String, Any?>) = journal.log(event, data + ("item" to id))
    }

    /** Avancement d'un fichier, gardé dans la file. */
    private inner class ItemStore(private val item: QueueItem, private val flight: Flight) : UploadStateStore {
        override fun load(): UploadState = flight.upload

        override fun save(state: UploadState) {
            val before = flight.upload
            flight.upload = state
            // Renvoyé ailleurs parce que son dossier est perdu : ce que Drive en avait déjà reçu n'a jamais été contrôlé.
            if (before.attemptId != state.attemptId && before.sha256 != null && before.sha256 == state.sha256 && (before.fileId != null || before.sessionUri != null)) queue.leave(before)
            // La taille suit le fichier, qui a pu changer depuis la mise en file : le total reste exact.
            change(item) { it.copy(upload = it.upload.withProgressOf(state), size = state.size ?: it.size) } ?: queue.leave(state)
        }

        /** L'état du fichier dans la file est décidé par [settle]. */
        override fun clear() = Unit
    }

    companion object {
        /** Vols DJI dont une partie n'est pas arrivée dans Drive, en une phrase, ou null. */
        fun incompleteFlights(items: List<QueueItem>): String? {
            val replaced = replacedCopies(items)
            val flights = Flights.incomplete(items.filter { it.status == ItemStatus.FAILED && it.id !in replaced }.map { it.name })
            if (flights.isEmpty()) return null
            val more = flights.size - MAX_FLIGHTS
            return "Dans Drive : " + flights.take(MAX_FLIGHTS).joinToString(". ") +
                if (more > 0) ". Et $more autre(s) vol(s) incomplet(s)." else "."
        }

        /** Fichiers faux restés dans Drive sous un vrai nom, en une phrase qui dit quoi faire, ou null. */
        fun damagedInDrive(items: List<QueueItem>, loose: List<LooseCopy> = emptyList()): String? {
            val known = items.flatMap { item -> item.upload.damaged.map { it to item } }
            val alone = loose.filter { it.isWrong }.mapNotNull { it.asDamaged }.filter { copy -> known.none { it.first.id == copy.id } }
            val wrong: List<Pair<DamagedCopy, QueueItem?>> = known + alone.map { it to null }
            return listOfNotNull(wrongText(wrong), uncheckedInDrive(loose)).joinToString(" ").ifEmpty { null }
        }

        /** Envois abandonnés en route, que Drive a pu recevoir quand même : ni bons ni faux tant qu'il ne répond pas. */
        fun uncheckedInDrive(loose: List<LooseCopy>): String? {
            val names = loose.filterNot { it.isWrong }.map { it.upload.name }.distinct()
            if (names.isEmpty()) return null
            val more = names.size - MAX_FLIGHTS
            return "Dans Drive, l'appli n'a pas pu contrôler " + names.take(MAX_FLIGHTS).joinToString(", ") { "« $it »" } +
                (if (more > 0) " et $more autre(s) fichier(s)" else "") + ", d'un envoi abandonné : ne vous y fiez pas. Elle réessaiera quand un envoi se terminera."
        }

        private fun wrongText(wrong: List<Pair<DamagedCopy, QueueItem?>>): String? {
            if (wrong.isEmpty()) return null
            val named = wrong.take(MAX_FLIGHTS).joinToString(" ") { (copy, item) ->
                val good = if (item?.status == ItemStatus.SENT) " Le bon est « ${item.upload.name} »." else ""
                "Dans Drive, « ${copy.name} » est abîmé : ne l'utilisez pas et supprimez-le vous-même.$good"
            }
            val more = wrong.size - MAX_FLIGHTS
            return named + if (more > 0) " Et $more autre(s) fichier(s) abîmé(s)." else ""
        }

        /** Au-delà, la notification devient illisible : la liste complète est dans la file. */
        private const val MAX_FLIGHTS = 3

        const val SSD_LOST = "SSD débranché. Rebranchez-le : l'envoi reprendra où il en était."
        private const val GONE = "Mis à la corbeille ou supprimé dans Drive pendant l'envoi."
        private const val SLOW_DRIVE = "Google ne répond pas correctement pour ce fichier."

        /** Causes qui toucheraient tous les fichiers suivants. */
        private val BLOCKING = setOf(
            DriveUpload.STATE_NOT_SAVED, Destination.TARGET_UNAVAILABLE, "storageQuotaExceeded", "quotaExceeded",
            "teamDriveFileLimitExceeded", "activeItemCreationLimitExceeded", "teamDriveMembershipRequired",
            "domainPolicy", "admin_policy_enforced", "accessNotConfigured", "SERVICE_DISABLED", "dailyLimitExceeded",
        )
    }
}
