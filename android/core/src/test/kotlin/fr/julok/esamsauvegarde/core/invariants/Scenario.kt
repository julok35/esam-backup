// Une histoire tirée au sort : des cartes, des SSD, des pannes, un Drive capricieux, et la vérité de chaque contenu.
package fr.julok.esamsauvegarde.core.invariants

import fr.julok.esamsauvegarde.core.backup.BackupListener
import fr.julok.esamsauvegarde.core.backup.BackupReport
import fr.julok.esamsauvegarde.core.backup.BackupRunner
import fr.julok.esamsauvegarde.core.backup.BackupStatus
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardBalance
import fr.julok.esamsauvegarde.core.backup.CardBook
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.backup.CardState
import fr.julok.esamsauvegarde.core.backup.FakeCard
import fr.julok.esamsauvegarde.core.backup.IndexStore
import fr.julok.esamsauvegarde.core.backup.Killed
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.backup.SteppedStore
import fr.julok.esamsauvegarde.core.backup.isoInstant
import fr.julok.esamsauvegarde.core.backup.withdrawn
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.copy.CopySettings
import fr.julok.esamsauvegarde.core.copy.TEMPORARY_SUFFIX
import fr.julok.esamsauvegarde.core.copy.ioError
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveOrganizer
import fr.julok.esamsauvegarde.core.drive.DriveUpload
import fr.julok.esamsauvegarde.core.drive.FakeDrive
import fr.julok.esamsauvegarde.core.drive.FakeDrive.Companion.sha256
import fr.julok.esamsauvegarde.core.drive.FakeTokens
import fr.julok.esamsauvegarde.core.drive.UploadConfig
import fr.julok.esamsauvegarde.core.drive.UploadSource
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.Loss
import fr.julok.esamsauvegarde.core.queue.MemoryPersistence
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.QueueConfig
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueOutcome
import fr.julok.esamsauvegarde.core.queue.QueueRunner
import fr.julok.esamsauvegarde.core.queue.QueueStatus
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.QueueSupport
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Collections
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.MockResponse
import okhttp3.OkHttpClient

/** Un invariant du cahier des charges n'est pas tenu. */
internal class Broken(message: String) : AssertionError(message)

/**
 * [withDrive] : l'envoi passe par le vrai moteur et le faux Drive. Sinon, la sauvegarde seule, cent fois plus rapide.
 *
 * Deux choses que le moteur ne peut pas voir sans tout relire sont tirées au sort, mais notées par le scénario :
 *  - [damaged] : copie du SSD modifiée à taille égale après coup. Elle ne doit jamais arriver dans Drive ;
 *  - un fichier de la carte remplacé sous le même chemin, à la même taille et à la même date n'est pas tiré
 *    (voir le dernier essai d'`InvariantCasesTest`).
 */
internal class Scenario(
    seed: Long,
    private val withDrive: Boolean,
    private val http: OkHttpClient?,
    private val mistake: Mistake? = null,
) : AutoCloseable {
    /** Erreur glissée exprès, pour prouver que les contrôles la voient. */
    enum class Mistake {
        /** Un dossier perdu est vu, mais ses copies comptent toujours sur les cartes. */
        KEEPS_LOST_COPIES,

        /** « Vider la file » oublie où ses fichiers étaient arrivés. */
        FORGETS_PAST_ARRIVALS,

        /** Un dossier ouvert ne demande pas ce qui y manque : fichier seul jeté. */
        IGNORES_MISSING_FILES,

        /** Un dossier ouvert ne demande pas les sous-dossiers qui y manquent, et le contrôle avant de partir ne relit rien. */
        IGNORES_MISSING_FOLDERS,

        /** Un dossier du dessus est vu perdu, puis oublié parce que la file ne le connaît pas. */
        FORGETS_UNKNOWN_LOSS,

        /** Un fichier déplacé par l'appli est toujours cru dans son premier dossier. */
        FORGETS_MOVES,
    }

    private val random = Random(seed)

    /** Récit, affiché en cas d'échec. */
    val story: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private class Disk(val number: Int) {
        val store = SteppedStore()
        var foreign: Map<String, ByteArray> = emptyMap()

        /** Ce que contenait le SSD après l'étape précédente, sans les fichiers de l'appli ni les copies en cours. */
        var before: Map<String, ByteArray> = emptyMap()
        val dates = HashMap<String, Long>()
        val changesSeen = AtomicInteger()
    }

    private val disks = listOf(Disk(0), Disk(1))
    private var disk = disks[0]
    private val ssd get() = disk.store
    private val cards = mutableListOf<FakeCard>()
    private var clock = NOON

    /** Début d'opération, gardé d'une reprise à l'autre. */
    private var operation = isoInstant(clock)
    private var target = TARGETS[0]

    /** Contenus dont une copie du SSD a été modifiée à taille égale par le scénario. */
    private val damaged = HashSet<String>()

    /** Ce que le scénario a fait et qui rend une seconde copie légitime. */
    private var duplicatesAllowed = false
    private var resendsAllowed = false

    private val drive = if (withDrive) FakeDrive(prompt = true) else null
    private val tokens = drive?.let(::FakeTokens)
    private val persistence = MemoryPersistence()
    private var queue = UploadQueue(persistence) { clock }
    private var driveCount = 0

    /** Dossier de Drive désigné en ce moment. */
    private var root = ROOT

    /** Copie des notes que l'appli garde sur le téléphone, `Delivery` dans `BackupMemory`. */
    private data class Delivery(val cardId: String, val batchAtMs: Long, val hashes: Set<String>, val arrived: Set<String> = emptySet())
    private var deliveries = emptyList<Delivery>()

    /** Dernier bilan de fin d'envoi, et la carte telle qu'elle était. */
    private data class Promise(val safety: CardSafety, val batchAtMs: Long, val hashes: Set<String>, val elsewhere: Set<String>, val contents: List<ByteArray>)
    private var promise: Promise? = null

    /** Contenu de chaque carte à sa dernière sauvegarde complète. */
    private val lastSaved = HashMap<String, List<ByteArray>>()

    override fun close() {
        drive?.close()
    }

    private fun chance(percent: Int) = random.nextInt(100) < percent
    private fun <T> pick(from: List<T>): T = from[random.nextInt(from.size)]
    private fun tell(text: String) {
        story += text
    }

    private fun broken(invariant: Int, detail: String): Nothing = throw Broken("Invariant $invariant : $detail")

    fun play() {
        drive?.let {
            it.folders[ABOVE] = FakeDrive.Folder(ABOVE, "ESAM", "drive-1")
            it.folders[ROOT] = FakeDrive.Folder(ROOT, "2026", ABOVE)
        }
        repeat(if (chance(35)) 2 else 1) { cards += newCard() }
        disks.forEach(::fillDisk)
        repeat(2 + random.nextInt(6)) {
            clock += pick(listOf(1_000L, 60_000L, 86_400_000L))
            if (withDrive && chance(20)) loseFolder()
            if (withDrive && chance(25)) tidyDrive()
            when (random.nextInt(12)) {
                0, 1, 2, 3, 4 -> backup(pick(cards), withFaults = chance(55))
                5, 6, 7 -> if (withDrive) send(withFaults = chance(60)) else backup(pick(cards), withFaults = chance(40))
                8, 9 -> changeCard(pick(cards))
                10 -> tamper()
                else -> if (chance(20)) swap() else tamper()
            }
            check()
        }
        finish()
    }

    // --- Tirages ---

    private fun content(): ByteArray {
        val size = pick(SIZES)
        // Peu de variantes : les contenus identiques et les tailles égales sont la règle.
        return Random(size * 10L + random.nextInt(4)).let { ByteArray(size).also(it::nextBytes) }
    }

    private fun date(): Long? = if (chance(6)) null else SHOT + pick(SHIFTS)

    private fun freePath(card: FakeCard): String? {
        repeat(20) {
            val path = pick(FOLDERS) + pick(NAMES)
            if (card.files.keys.none { it.equals(path, ignoreCase = true) }) return path
        }
        return null
    }

    /** Empreinte de chaque fichier déjà vu : volume, chemin, taille et date. */
    private val seen = HashMap<List<Any?>, String>()

    /** Un même fichier vu deux fois à la même date a toujours le même contenu : sinon rien ne le montrerait. */
    private fun place(card: FakeCard, path: String, bytes: ByteArray, date: Long?): Long? {
        var at = date
        while (at != null && seen.getOrPut(listOf(card.label, path, bytes.size, at)) { sha256(bytes) } != sha256(bytes)) at++
        card.put(path, bytes, at)
        return at?.minus(SHOT)
    }

    private fun addFile(card: FakeCard) {
        val path = freePath(card) ?: return
        val date = date()
        val bytes = content()
        val at = place(card, path, bytes, date)
        tell("  carte ${cards.indexOf(card)} : $path, ${describe(bytes)}, date $at")
    }

    private fun newCard(): FakeCard {
        val card = FakeCard(if (chance(70)) "SD_CARD" else "1234-ABCD")
        tell("carte « ${card.label} »")
        cards += card
        repeat(if (chance(70)) 1 + random.nextInt(6) else 1 + random.nextInt(30)) { addFile(card) }
        cards -= card
        return card
    }

    private fun describe(bytes: ByteArray) = "${bytes.size} o ${sha256(bytes).take(6)}"

    /** Fichiers posés sans l'appli, dont certains ressemblent à ceux des cartes. */
    private fun fillDisk(disk: Disk) {
        if (chance(50)) return
        repeat(1 + random.nextInt(4)) {
            val path = pick(TARGETS).path.joinToString("/") + "/" + pick(NAMES)
            if (disk.store.files.keys.none { it.equals(path, ignoreCase = true) }) {
                disk.store.files[path] = content()
                tell("SSD ${disk.number} : déjà là $path, ${describe(disk.store.files.getValue(path))}")
            }
        }
        disk.foreign = disk.store.files.toMap()
        disk.before = disk.foreign
    }

    private fun changeCard(card: FakeCard) {
        tell("carte ${cards.indexOf(card)} modifiée")
        changed = true
        when (random.nextInt(6)) {
            0, 1 -> repeat(1 + random.nextInt(3)) { addFile(card) }
            2 -> if (card.files.size > 1) pick(card.files.keys.toList()).let { card.files.remove(it); tell("  $it supprimé") }
            3 -> if (card.files.isNotEmpty()) {
                // Même nom et même taille, autre contenu, à une date proche.
                val path = pick(card.files.keys.toList())
                val old = card.files.getValue(path)
                if (old.bytes.isNotEmpty()) {
                    val bytes = Random(random.nextLong()).let { ByteArray(old.bytes.size).also(it::nextBytes) }
                    val date = old.mtime?.plus(pick(listOf(1_000L, 2_000L, 3_000L, 60_000L)))
                    val at = place(card, path, bytes, date)
                    tell("  $path remplacé, ${describe(bytes)}, date $at")
                }
            }
            4 -> if (card.files.isNotEmpty()) {
                // Déplacé, et un autre prend parfois sa place : même nom, même taille, même date, autre dossier.
                val path = pick(card.files.keys.toList())
                val to = pick(FOLDERS) + path.substringAfterLast('/')
                if (card.files.keys.none { it.equals(to, ignoreCase = true) }) {
                    val old = card.files.getValue(path)
                    if (chance(50)) card.files.remove(path)
                    val bytes = if (chance(50)) old.bytes else Random(random.nextLong()).let { ByteArray(old.bytes.size).also(it::nextBytes) }
                    val at = place(card, to, bytes, old.mtime)
                    tell("  $path vers $to, ${describe(bytes)}, date $at")
                }
            }
            else -> {
                card.files.clear()
                tell("  formatée")
                repeat(1 + random.nextInt(8)) { addFile(card) }
            }
        }
    }

    /** Ce qui arrive au SSD hors de l'appli. */
    private fun tamper(only: Disk = disk) {
        val files = only.store.files
        val copies = files.keys.filter { it in only.before && it !in only.foreign }
        when (random.nextInt(8)) {
            0, 1 -> if (copies.isNotEmpty()) pick(copies).let {
                files.remove(it)
                duplicatesAllowed = true
                tell("SSD : $it effacé")
            }
            2 -> if (copies.isNotEmpty()) pick(copies).let {
                val old = files.getValue(it)
                if (old.isEmpty()) return
                files[it] = old.copyOf(old.size - 1)
                duplicatesAllowed = true
                tell("SSD : $it tronqué")
            }
            3 -> if (copies.isNotEmpty()) pick(copies).let {
                val old = files.getValue(it)
                if (old.isEmpty()) return
                files[it] = old.copyOf().also { bytes -> bytes[random.nextInt(bytes.size)]++ }
                if (chance(50)) only.dates[it] = clock
                damaged += sha256(old)
                duplicatesAllowed = true
                resendsAllowed = true
                tell("SSD : $it modifié à taille égale")
            }
            4 -> damageSystem(only, "index-empreintes.json", both = chance(30))
            5 -> damageSystem(only, "cartes.json", both = chance(30))
            6 -> forgetHashes(only)
            else -> {
                files.keys.removeAll { it.startsWith("$SYSTEM/index-empreintes") && (chance(50)) }
                duplicatesAllowed = true
                tell("SSD : exemplaires de l'index effacés, reste ${files.keys.filter { it.startsWith("$SYSTEM/index") }}")
            }
        }
        only.before = snapshot(only)
    }

    private fun damageSystem(disk: Disk, name: String, both: Boolean) {
        val copy = name.replace(".json", ".copie.json")
        for (it in if (both) listOf(name, copy) else listOf(pick(listOf(name, copy)))) {
            val old = disk.store.files["$SYSTEM/$it"] ?: continue
            disk.store.files["$SYSTEM/$it"] = old.copyOf(random.nextInt(old.size + 1))
            tell("SSD : $it tronqué")
        }
        duplicatesAllowed = true
        if (name == "cartes.json") cutCards += disk
    }

    private val cutCards = HashSet<Disk>()

    /** Des fiches abîmées des deux côtés ne sont jamais refaites toutes seules : décision de l'appli, elle le dit à l'écran. */
    private val lostCards get() = disk in cutCards && CardBook(ssd).isUnreadable()

    /** Fiches au format d'avant les empreintes par carte. */
    private fun forgetHashes(disk: Disk) {
        for (name in listOf("cartes.json", "cartes.copie.json")) {
            val old = disk.store.files["$SYSTEM/$name"]?.decodeToString() ?: continue
            disk.store.files["$SYSTEM/$name"] =
                old.replace(Regex(",\"(contents|onDrive|proven)\":\\[[^]]*]"), "").encodeToByteArray()
        }
        resendsAllowed = true
        tell("SSD : fiches ramenées à l'ancien format")
    }

    private fun swap() {
        disk = disks.first { it !== disk }
        // Interrompue sur l'un, reprise sur l'autre : les copies que le premier n'a pas eu le temps de noter y restent inconnues.
        if (interrupted) duplicatesAllowed = true
        tell("SSD ${disk.number} branché")
    }

    // --- Sauvegarde ---

    private val listener = object : BackupListener {
        override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
        override fun log(event: String, data: Map<String, Any?>) = Unit
    }

    private var interrupted = false
    private var lastCard: FakeCard? = null

    /** Une carte a changé depuis la dernière sauvegarde. */
    private var changed = false

    private fun backup(card: FakeCard, withFaults: Boolean): BackupReport? {
        if (!withFaults || chance(50)) {
            operation = isoInstant(clock)
            val before = target
            target = pick(TARGETS)
            // Interrompue avant d'avoir noté l'index, puis recommencée ailleurs : les copies d'avant sont inconnues.
            if (interrupted && target != before) duplicatesAllowed = true
        }
        if (interrupted) duplicatesAllowed = duplicatesAllowed || card !== lastCard || changed
        lastCard = card
        changed = false
        tell("sauvegarde de la carte ${cards.indexOf(card)} sur le SSD ${disk.number}, vers ${target.intervention} / ${target.source}")
        distrustChanged()
        val interruptions = HashMap<String, Int>()
        var report: BackupReport? = null
        // Comme BackupJob : un support débranché puis rebranché reprend tout seul.
        for (attempt in 1..3) {
            val cancel = CancelSignal()
            if (withFaults) inject(card, cancel)
            val slow = if (chance(50)) 40_000L else 10L
            report = try {
                val prepared = PreparedBackup.prepare(card, ssd, clock)
                if (withFaults && chance(12)) {
                    // Entre l'analyse et la copie.
                    if (chance(30)) swap() else tamper()
                }
                BackupRunner(
                    card, ssd, target, operation, cancel, listener, now = { clock += slow; clock }, interruptions = interruptions,
                    settings = CopySettings(bufferSize = 4096, bufferCount = 2, freeSpaceMargin = 0),
                ).run(prepared).also { close(card, prepared, it) }
            } catch (_: Killed) {
                tell("  appli tuée")
                // La fiche a pu être écrite juste avant : seul ce qui est commun aux deux états de la carte est promis.
                lastSaved.replaceAll { _, contents -> contents.filter { old -> card.files.values.any { it.bytes.contentEquals(old) } } }
                null
            } catch (e: StorageException) {
                tell("  support perdu : ${e.side} ${e.problem}")
                null
            }
            heal(card)
            if (report?.status == BackupStatus.COMPLETE) interrupted = false
            else if (report == null || report.status == BackupStatus.SSD_LOST || report.warnings.isNotEmpty()) {
                interrupted = true
                // Limite acceptée : le même contenu sous deux noms, dont une copie que l'index n'a pas eu le temps de noter. La
                // reconnaître sous l'autre nom demanderait de relire tout le SSD.
                if (card.hasContentUnderTwoNames()) duplicatesAllowed = true
            }
            if (report != null) tell("  ${report.status} : ${report.message}${report.failed.map { it.path + " " + it.reason }}${report.warnings}")
            report?.interruptedOn?.let { interruptions.merge(it, 1, Int::plus) }
            clock += 1_000
            checkDisks()
            if (report == null || report.status != BackupStatus.CARD_LOST && report.status != BackupStatus.SSD_LOST) break
        }
        if (report?.status == BackupStatus.COMPLETE) checkSaved(card, "« ${report.message} »")
        return report
    }

    private fun FakeCard.hasContentUnderTwoNames() = files.entries.filter { it.value.bytes.isNotEmpty() }
        .groupBy({ sha256(it.value.bytes) }, { it.key.substringAfterLast('/').lowercase() }).values.any { it.distinct().size > 1 }

    /** Une panne, à une opération tirée au sort du SSD ou à une lecture de la carte. */
    private fun inject(card: FakeCard, cancel: CancelSignal) {
        val at = random.nextInt(pick(listOf(15, 60, 250)))
        val kind = random.nextInt(10)
        val sticky = chance(25)
        val seen = AtomicInteger()
        val store = ssd
        fun due() = seen.getAndIncrement().let { if (sticky) it >= at else it == at }
        when (kind) {
            0, 1 -> store.before = { op, path -> if (due()) { tell("  tuée à $op $path"); store.killed = true } }
            2 -> store.before = { op, path -> if (due()) { tell("  SSD retiré à $op $path"); store.plugged = false } }
            // Une copie illisible un instant est refaite à côté : voulu.
            3 -> store.before = { op, path -> if (due()) { tell("  erreur du SSD à $op $path"); duplicatesAllowed = true; throw ioError(StorageSide.DESTINATION) } }
            4 -> store.before = { op, path -> if (due()) { tell("  SSD plein à $op $path"); duplicatesAllowed = true; throw ioError(StorageSide.DESTINATION, StorageProblem.NO_SPACE) } }
            5 -> store.before = { op, path ->
                val bytes = store.files[path]
                if (op == "ouvrir pour relire" && bytes != null && bytes.isNotEmpty() && chanceAt(path, at)) {
                    tell("  mal écrit : $path")
                    store.files[path] = bytes.copyOf().also { it[at % it.size]++ }
                }
            }
            6 -> card.beforeRead = { path, _ -> if (due()) { tell("  lecture de $path en erreur"); throw ioError(StorageSide.SOURCE) } }
            7 -> card.beforeRead = { path, _ -> if (due()) { tell("  carte retirée à $path"); card.plugged = false } }
            8 -> store.before = { op, _ -> if (due()) { tell("  arrêt demandé à $op"); cancel.cancel() } }
            else -> {
                val folder = pick(FOLDERS).removeSuffix("/")
                if (folder.isNotEmpty() && card.files.keys.any { it.startsWith("$folder/") }) {
                    card.unreadableFolders += folder
                    // Ses copies d'avant la coupure ne peuvent pas être reconnues, et l'une d'elles peut être refaite ailleurs.
                    if (interrupted) duplicatesAllowed = true
                    tell("  dossier $folder illisible sur la carte")
                }
                val hidden = pick(TARGETS).path.joinToString("/")
                store.before = { op, path -> if (op == "lister" && path == hidden && at % 2 == 0) throw ioError(StorageSide.DESTINATION) }
                if (at % 2 == 0) { duplicatesAllowed = true; tell("  dossier $hidden illisible sur le SSD") }
            }
        }
    }

    private fun chanceAt(path: String, at: Int) = (path.hashCode() + at) % 3 == 0

    private fun heal(card: FakeCard) {
        disks.forEach {
            it.store.before = { _, _ -> }
            it.store.killed = false
            it.store.plugged = true
        }
        card.beforeRead = { _, _ -> }
        card.plugged = true
        card.unreadableFolders.clear()
    }

    /** Suite de BackupJob.close et de QueueFeeder : mise en file de ce qui est sur le SSD, puis bilan. */
    private fun close(card: FakeCard, prepared: PreparedBackup, report: BackupReport) {
        if (report.status == BackupStatus.COMPLETE) lastSaved[key(disk, prepared)] = card.files.values.map { it.bytes }
        if (report.status != BackupStatus.COMPLETE && report.status != BackupStatus.INCOMPLETE) return
        if (!withDrive) return
        // L'appli envoie d'abord ce qui est dans le dossier du jour, puis propose le reste dossier par dossier.
        val batchAtMs = clock
        val entries = report.saved.distinctBy { it.path }.filterNot { it.sha256 in report.onDrive.orEmpty() }
        if (entries.isEmpty()) return
        val plan = SendPlan("essai", entries.map(::planned))
        queue.add(plan, TargetFolder(root, "2026"), batchAtMs) ?: return tell("  rien à mettre en file")
        val hashes = entries.mapTo(HashSet()) { it.sha256 }
        val known = CardBook(ssd).load().orEmpty().firstOrNull { it.fingerprint.id == prepared.fingerprint.id }?.id
        deliveries = deliveries + Delivery(known ?: prepared.known?.id ?: prepared.fingerprint.id, batchAtMs, hashes)
        val elsewhere = report.saved.map { it.sha256 }.filterNotTo(HashSet()) { it in hashes }
        val safety = CardSafety(
            report.status == BackupStatus.COMPLETE, report.saved.size, toSend = hashes.size,
            older = report.onDrive?.let { sure -> elsewhere.count { it !in sure } } ?: elsewhere.size,
        )
        promise = Promise(safety, batchAtMs, hashes, elsewhere, card.files.values.map { it.bytes })
        tell("  ${entries.size} fichiers en file")
    }

    private fun key(disk: Disk, prepared: PreparedBackup) = "${disk.number} ${prepared.known?.id ?: prepared.fingerprint.id}"

    private fun planned(entry: IndexEntry): PlannedFile {
        val steps = entry.path.split('/')
        return PlannedFile(
            steps.subList(2, steps.size - 1), steps.last(), listOf(SourcePart("${disk.number}:${entry.path}", entry.size)), entry.size,
            disk.dates[entry.path] ?: 1_000, "video/mp4", entry.sha256,
        )
    }

    // --- Envoi ---

    private inner class StoreSource(private val from: Disk, private val path: String, private val lostAt: AtomicInteger?) : UploadSource {
        override val name = path.substringAfterLast('/')
        private fun bytes(): ByteArray {
            if (lostAt != null && lostAt.decrementAndGet() == 0) from.store.plugged = false
            if (!from.store.plugged) throw ioError(StorageSide.SOURCE, StorageProblem.DISCONNECTED)
            return from.store.files[path] ?: throw ioError(StorageSide.SOURCE, StorageProblem.DISCONNECTED)
        }
        override val declaredSize get() = bytes().size.toLong()
        override fun lastModified(): Long { bytes(); return from.dates[path] ?: 1_000 }
        override fun open(): ReadChannel {
            val content = bytes()
            return object : ReadChannel {
                private var position = 0
                override val size = content.size.toLong()
                override fun read(buffer: ByteBuffer): Int {
                    bytes()
                    if (position >= content.size) return -1
                    val count = minOf(buffer.remaining(), content.size - position)
                    buffer.put(content, position, count)
                    position += count
                    return count
                }
                override fun seek(position: Long) { this.position = position.toInt() }
                override fun close() = Unit
            }
        }
    }

    /** Appelé quand l'envoi d'un fichier commence, avant toute lecture. */
    @Volatile private var preparing: ((QueueItem) -> Unit)? = null

    private fun send(withFaults: Boolean, everywhere: Boolean = false) {
        val drive = drive ?: return
        disks.forEach { disk -> disk.store.files.values.mapTo(genuine, ::sha256) }
        tell("envoi")
        val lostAt = if (withFaults && chance(20)) AtomicInteger(1 + random.nextInt(60)).also { tell("  SSD retiré pendant l'envoi") } else null
        val support = object : QueueSupport {
            private fun diskOf(item: QueueItem) = disks[item.parts.single().uri.substringBefore(':').toInt()]
            override fun source(item: QueueItem): UploadSource {
                preparing?.invoke(item)
                val from = diskOf(item)
                if (from !== disk && !everywhere) throw ioError(StorageSide.SOURCE, StorageProblem.DISCONNECTED)
                return StoreSource(from, item.parts.single().uri.substringAfter(':'), lostAt)
            }
            override fun onGone(driveId: String) = goneSeen(driveId, isFolder = true)
            override fun onFileGone(fileId: String, sha256: String?) = goneSeen(fileId, sha256)
            override fun isReachable(item: QueueItem) = (diskOf(item) === disk || everywhere) && diskOf(item).store.plugged
        }
        // Dans l'appli, un fichier retiré ou déplacé peut continuer une demi-seconde.
        val lazy = chance(25)
        val runner = QueueRunner(queue, support, tokens!!, { _, _, _ -> }, listener, if (lazy) CONFIG.copy(pollMs = 60) else CONFIG, drive.url, now = { clock += 1; clock }) { http!! }
        if (lazy) tell("  arrêts constatés en retard")
        if (withFaults) upset(drive, runner)
        val undo = if (!everywhere && chance(30)) hesitate(drive) else null
        val outcome = runner.run()
        tell("  ${outcome.status} : ${outcome.message}")
        if (!withFaults && outcome.status == QueueStatus.FINISHED) checkNothingSilent(drive, outcome)
        // L'appli tuée ou non, la file repart de ce qui était enregistré.
        persistence.writesLeft = null
        calm(drive)
        preparing = null
        disks.forEach { it.store.plugged = true }
        undo?.invoke()
        if (withFaults) queue = UploadQueue(persistence) { clock }
        settle()
        promise?.let { promise ->
            val arrived = arrivedHashes(queue.state.value, promise.batchAtMs)
            val safety = promise.safety.copy(sent = arrived.count { it in promise.hashes })
            if (safety.copies == 2) promise.contents.forEach {
                if (!inDrive(it)) broken(2, "bilan de fin d'envoi « ${safety.message} », mais ${describe(it)} n'est pas dans Drive")
            }
        }
        checkDisks()
    }

    /**
     * Un fichier retiré de la file puis remis, à des moments tirés au sort de l'envoi. Retourne de quoi l'annuler après
     * l'envoi, si ce n'est pas déjà fait. Entre les deux, il n'est compté nulle part.
     */
    private fun hesitate(drive: FakeDrive): (() -> Unit)? {
        val item = queue.state.value.items.filter { !it.status.isArrived }.ifEmpty { return null }.let(::pick)
        val removeAt = drive.requests.size + if (chance(40)) 0 else random.nextInt(30)
        val undoAt = removeAt + random.nextInt(20)
        val late = chance(40)
        val early = chance(40)
        tell("  ${item.name} retiré de la file${if (early) " pendant sa préparation" else ""}, puis remis ${if (late) "après" else "pendant"} l'envoi")
        var gone: QueueItem? = null
        var done = false
        // Constaté dans le fil du faux Drive, dit dans celui de l'histoire.
        var lost: String? = null
        fun remove() {
            done = true
            // Arrivé entre-temps : l'appli ne propose plus de le retirer.
            if (queue.item(item.id)?.status?.isArrived != false) return
            gone = try { queue.remove(setOf(item.id)).singleOrNull() } catch (_: IOException) { null }
        }
        fun undo() {
            val back = gone ?: return
            gone = null
            if (queue.item(back.id) != null) lost = "${back.name} encore dans la file après son retrait"
            val restored = try { queue.restore(back) } catch (_: IOException) { return }
            if (!restored) lost = "${back.name} n'a pas pu être remis dans la file"
        }
        if (early) {
            // Lu par le fil de l'envoi, alors que la file se vide dans les autres.
            preparing = { starting -> synchronized(drive) { if (!done && starting.id == item.id) remove() } }
        } else if (removeAt == drive.requests.size) {
            remove()
        }
        val normal = drive.describe
        drive.describe = { file ->
            if (!done && !early && drive.requests.size > removeAt) remove()
            if (done && !late && drive.requests.size > undoAt) undo()
            normal(file)
        }
        return {
            val waiting = gone != null
            if (waiting) { settle(); check() }
            undo()
            lost?.let { broken(6, it) }
        }
    }

    /**
     * Le dossier d'arrivée disparaît ou refuse les fichiers, puis « Choisir un autre dossier » : parfois pendant que
     * l'envoi s'arrête encore, parfois après « Vider la file ».
     *
     * L'appli ne sait que ce qu'elle regarde : entre la disparition et ce regard, sa promesse est fausse, et c'est écrit
     * dans ses limites. Cette fonction est le seul endroit qui l'admet : elle rend la main après le regard ([moveTo]).
     * Avant lui, seule la fin d'un envoi est contrôlée, et cet envoi a regardé.
     */
    private fun loseFolder() {
        val drive = drive ?: return
        val old = root
        val hurry = chance(30)
        val refuses = chance(30)
        val missing = !refuses && chance(50)
        if (!hurry && chance(30)) {
            queue.clear()
            if (mistake == Mistake.FORGETS_PAST_ARRIVALS) queue.lose(Loss(emptySet(), queue.state.value.past, emptySet()))
            tell("file vidée")
        }
        if (!hurry) when {
            refuses -> drive.folders.getValue(old).open = false
            missing -> drive.lost += old
            else -> drive.folders.getValue(old).trashed = true
        }
        tell("dossier « $old » ${if (hurry) "remplacé pendant l'envoi" else if (refuses) "refuse les fichiers" else if (missing) "introuvable" else "à la corbeille"}")
        val before = queue.state.value
        // Un ancien dossier rétabli peut être choisi de nouveau : ce qui y est déjà ne doit pas y revenir.
        val next = synchronized(drive.folders) { drive.folders.values.filter { it.parent == "drive-1" && it.id != old && it.id != ABOVE }.map { it.id } }.firstOrNull { chance(40) }
            ?: "racine-${drive.folders.size}".also { drive.folders[it] = FakeDrive.Folder(it, "2026", "drive-1") }
        drive.folders.getValue(next).let { it.open = true; it.trashed = false }
        drive.lost -= next
        if (hurry) {
            val after = drive.requests.size + random.nextInt(30)
            var done = false
            val normal = drive.describe
            drive.describe = { file ->
                if (!done && drive.requests.size > after) { done = true; moveTo(old, next) }
                normal(file)
            }
            send(withFaults = false)
        } else if (chance(70) && queue.state.value.hasWork) {
            // Sans rien à envoyer, l'appli ne lance pas d'envoi : elle n'apprend la corbeille qu'en regardant ce dossier.
            send(withFaults = false)
        }
        moveTo(old, next)
        root = next
        val now = queue.state.value.items.associateBy { it.id }
        val gone = isGone(old)
        if (gone) queue.state.value.arrivedUnder(old).firstOrNull()?.let { broken(3, "${it.name} compte encore comme envoyé, dans un dossier perdu") }
        val lost = if (gone) before.arrivedUnder(old).toSet() else emptySet()
        before.items.filter { it.status.isArrived && it !in lost }.forEach {
            // Seule différence permise : un ancien fichier abîmé que Drive a enfin laissé renommer.
            val after = now[it.id] ?: broken(3, "${it.name}, arrivé avant le changement de dossier, n'est plus dans la file")
            val same = after.copy(upload = after.upload.copy(damaged = it.upload.damaged)) == it
            if (!same || !it.upload.damaged.containsAll(after.upload.damaged)) {
                broken(3, "${it.name}, arrivé avant le changement de dossier, n'est plus compté pareil")
            }
        }
        queue.state.value.let { state ->
            state.items.filter { !it.status.isArrived && state.pathOf(it.folderId).first().driveId == old }
                .forEach { broken(6, "${it.name} irait encore dans le dossier perdu") }
        }
    }

    /**
     * Quelqu'un range dans Google Drive : un fichier, un sous-dossier ou un dossier du dessus part à la corbeille ou devient
     * introuvable, parfois après un déplacement par l'appli. Puis l'appli regarde, comme le demandent ses instructions : avant
     * ce regard, sa promesse est fausse, et c'est écrit dans ses limites.
     */
    private fun tidyDrive() {
        val drive = drive ?: return
        if (chance(20)) { queue.clear(); tell("file vidée") }
        val alive = synchronized(drive.files) { drive.files.values.filter { it.attempt != null && it.content.isNotEmpty() && "abîmé" !in it.name && !drive.isGone(it.id) } }
        if (alive.isEmpty()) return
        val file = pick(alive)
        fun lose(id: String) {
            val missing = chance(50)
            if (missing) drive.lost += id else drive.files[id]?.let { it.trashed = true } ?: run { drive.folders.getValue(id).trashed = true }
            tell("« $id » ${if (missing) "introuvable" else "à la corbeille"}")
        }
        // Le dossier du dessus ne sert qu'une fois par histoire : plus souvent tiré tant qu'il est là.
        when (if (root == ROOT && chance(40)) 2 else random.nextInt(4)) {
            0 -> { lose(file.id); browse(file.parent) }
            1 -> {
                val folder = drive.folders.getValue(file.parent)
                if (folder.id == root || folder.id == ROOT) return
                lose(folder.id)
                if (chance(50) && !drive.isGone(folder.parent) && folder.parent in drive.folders) browse(folder.parent) else checkArrivals()
            }
            2 -> {
                if (drive.isGone(ROOT) || root != ROOT) return
                lose(ABOVE)
                goneSeen(ABOVE, isFolder = true)
                // Sans attendre que « Choisir un autre dossier » regarde aussi celui de l'année.
                check()
                val next = "racine-${drive.folders.size}"
                drive.folders[next] = FakeDrive.Folder(next, "2026", "drive-1")
                moveTo(ROOT, next)
                root = next
            }
            else -> {
                val old = file.parent
                val shelf = "rangement-${drive.folders.size}"
                drive.folders[shelf] = FakeDrive.Folder(shelf, "Rangement", "drive-1")
                move(file, shelf)
                // Le premier dossier de l'année se perd avec [loseFolder], qui en choisit un autre.
                if (chance(60) || old == root || old == ROOT) lose(shelf) else lose(old)
                if (chance(50) && drive.isGone(shelf)) goneSeen(shelf, isFolder = true) else checkArrivals()
            }
        }
    }

    /** Même enchaînement que `noteMove` dans l'appli. */
    private fun move(file: FakeDrive.StoredFile, folder: String) {
        val client = DriveClient(tokens!!, drive!!.url) { http!! }
        val report = DriveOrganizer(client, tokens, drive.url, { id, sha256 -> goneSeen(id, sha256) }) { http!! }.move(listOf(file.id), client.getItem(folder)) { sent ->
            val noted = if (mistake == Mistake.FORGETS_MOVES) emptySet() else queue.remember(sent.id, sent.sha256, folder)
            ({ moved -> if (mistake != Mistake.FORGETS_MOVES) if (moved) queue.relocate(sent.id, sent.sha256, TargetFolder(folder, "Rangement")) else queue.forget(noted) })
        }
        if (report.done != 1) broken(6, "déplacement refusé : ${report.problems}")
        tell("« ${file.id} » déplacé dans « $folder » par l'appli")
    }

    /** Même enchaînement que `checkMissing` dans l'appli : un dossier ouvert dans le rangement. */
    private fun browse(folder: String) {
        val drive = drive ?: return
        tell("dossier « $folder » ouvert dans le rangement")
        val state = queue.state.value
        val shown = synchronized(drive.files) { drive.files.values.filter { it.parent == folder && !drive.isGone(it.id) } }
        if (mistake != Mistake.IGNORES_MISSING_FILES) for (sha256 in state.unidentifiedIn(folder) - shown.map { sha256(it.content) }.toSet()) synchronized(deliveriesLock) {
            val loss = queue.state.value.lossUnder("", sha256)
            forget(loss)
            queue.lose(loss)
        }
        for (id in state.expectedIn(folder)) {
            if (!drive.isGone(id)) continue
            val file = drive.files[id]
            if (mistake == if (file != null) Mistake.IGNORES_MISSING_FILES else Mistake.IGNORES_MISSING_FOLDERS) continue
            goneSeen(id, file?.takeIf { id !in drive.lost }?.let { sha256(it.content) }, isFolder = file == null)
        }
    }

    /** Même enchaînement que `SendCheck.checkArrivals` dans l'appli. */
    private fun checkArrivals() {
        tell("contrôle avant de partir")
        if (mistake == Mistake.IGNORES_MISSING_FOLDERS) return
        for (id in queue.state.value.arrivalFolders()) if (drive!!.isGone(id)) goneSeen(id, isFolder = true)
    }

    private fun isGone(folder: String) = drive != null && drive.isGone(folder)

    private fun moveTo(old: String, next: String) {
        // « Choisir un autre dossier » regarde d'abord où en est l'ancien.
        if (isGone(old)) goneSeen(old, isFolder = true)
        val from = queue.state.value.folders.firstOrNull { it.parentId == null && it.driveId == old } ?: return
        val moved = queue.retarget(from.id, TargetFolder(next, "2026"))
        tell("  ${moved.size} fichiers iront dans « $next »")
    }

    private fun upset(drive: FakeDrive, runner: QueueRunner) {
        fun onOpen(what: String, answer: () -> MockResponse) {
            tell("  Drive : $what à l'ouverture")
            drive.onOpen += answer
        }
        fun onData(what: String, answer: (FakeDrive.Session, ByteArray) -> MockResponse?) {
            tell("  Drive : $what")
            drive.onData += answer
        }
        repeat(1 + random.nextInt(4)) {
            when (random.nextInt(12)) {
                0 -> onOpen("503") { FakeDrive.error(503, "backendError") }
                1 -> onOpen("429") { FakeDrive.error(429, "rateLimitExceeded") }
                2 -> onData("500 à l'envoi") { _, _ -> FakeDrive.error(500, "internalError") }
                3 -> {
                    resendsAllowed = true
                    onData("octets abîmés") { session, body ->
                        if (body.isEmpty()) return@onData null
                        session.received.write(body.copyOf().also { it[0]++ })
                        if (session.received.size == session.total) drive.finish(session)
                        drive.status(session)
                    }
                }
                4 -> onData("308 décalé, une partie seulement est gardée") { session, body ->
                    if (body.size < 2) return@onData null
                    session.received.write(body, 0, body.size / 2)
                    drive.status(session)
                }
                5 -> onData("réponse perdue") { session, body ->
                    session.received.write(body)
                    if (session.received.size == session.total) drive.finish(session)
                    FakeDrive.lostAnswer()
                }
                6 -> {
                    tell("  Drive : session perdue")
                    val expire: (FakeDrive.Session) -> MockResponse? = { it.expired = true; null }
                    drive.onQuestion += expire
                }
                7 -> {
                    val left = AtomicInteger(1 + random.nextInt(4))
                    val normal = drive.describe
                    drive.describe = { file -> if (left.getAndDecrement() > 0) normal(file).replace(HASH, "") else normal(file) }
                    tell("  Drive : empreinte en retard")
                }
                8 -> {
                    drive.getFailure = { FakeDrive.error(503, "backendError") }
                    tell("  Drive : vérification impossible")
                }
                9 -> {
                    drive.renameFailure = { FakeDrive.error(403, "insufficientFilePermissions") }
                    tell("  Drive : renommage refusé")
                }
                10 -> {
                    persistence.writesLeft = random.nextInt(40)
                    tell("  appli tuée après ${persistence.writesLeft} écritures")
                }
                else -> {
                    val after = drive.requests.size + random.nextInt(30)
                    val normal = drive.describe
                    drive.describe = { file -> if (drive.requests.size > after) runner.stop(); normal(file) }
                    tell("  envoi arrêté en route")
                }
            }
        }
    }

    private fun calm(drive: FakeDrive) = synchronized(drive) {
        drive.onOpen.clear()
        drive.onData.clear()
        drive.onQuestion.clear()
        drive.getFailure = null
        drive.renameFailure = null
        drive.describe = normalDescribe!!
    }

    private val normalDescribe = drive?.describe

    /** Même enchaînement que `BackupMemory.settle` dans l'appli : à garder pareil. */
    private fun settle() {
        distrustChanged()
        settleWithdrawn()
        val state = queue.state.value
        deliveries = deliveries.map { d -> d.copy(arrived = d.arrived + arrivedHashes(state, d.batchAtMs).filter { it in d.hashes }) }
        deliveries.filter { it.arrived.isNotEmpty() }.forEach { CardBook(ssd).confirmOnDrive(it.cardId, it.arrived, isoInstant(clock)) }
    }

    private fun arrivedHashes(queue: QueueSnapshot, sinceMs: Long): Set<String> {
        val batches = queue.batches.filter { it.createdAtMs >= sinceMs }.mapTo(HashSet()) { it.id }
        return queue.items.filter { it.batchId in batches && it.status.isArrived }.mapNotNullTo(HashSet()) { it.upload.sha256 } - withdrawn
    }

    /** Contenus vus à la corbeille, et éléments pas encore décomptés : `WithdrawnStore` dans l'appli. Survivent à une coupure. */
    private var withdrawn = emptySet<String>()
        set(value) {
            field = value
            disks.forEach { it.store.withdrawn = value }
        }
    private data class Lost(val driveId: String, val sha256: String?, val isFolder: Boolean)
    private var seenGone = emptySet<Lost>()

    /** Même enchaînement que `BackupMemory.goneSeen`, puis `reread`, dans l'appli : à garder pareil. */
    private fun goneSeen(driveId: String, sha256: String? = null, isFolder: Boolean = false): Unit = synchronized(deliveriesLock) {
        seenGone += Lost(driveId, sha256, isFolder)
        if (settleGone() && mistake != Mistake.FORGETS_UNKNOWN_LOSS) {
            queue.state.value.arrivalFolders().firstOrNull { drive!!.isGone(it) }?.let { goneSeen(it, isFolder = true) }
        }
    }

    /** Vrai s'il faut relire les autres dossiers d'arrivée. */
    private fun settleGone(): Boolean {
        var reread = false
        for (lost in seenGone) {
            val known = queue.state.value.isKnownFile(lost.driveId)
            var found = false
            forget(Loss(emptySet(), emptySet(), queue.state.value.receivedUnder(lost.driveId)))
            do {
                val loss = queue.state.value.lossUnder(lost.driveId, lost.sha256)
                forget(loss)
                queue.lose(loss, lost.driveId)
                found = found || !loss.isEmpty
            } while (!loss.isEmpty)
            if (!found && !lost.isFolder && lost.sha256 == null) queue.state.value.unidentifiedLoss().let { forget(it); queue.lose(it) }
            if (!known && lost.sha256 == null) reread = true
            seenGone -= lost
        }
        return reread
    }

    private fun forget(loss: Loss) {
        if (loss.hashes.isEmpty()) return
        if (mistake != Mistake.KEEPS_LOST_COPIES) {
            withdrawn += loss.hashes
            deliveries = deliveries.map { it.copy(arrived = it.arrived - loss.hashes) }
            promise = promise?.let { it.copy(safety = loss.hashes.fold(it.safety) { left, hash -> left.withdrawn(sent = hash in it.hashes, older = hash in it.elsewhere) }, elsewhere = it.elsewhere - loss.hashes) }
        }
        tell("  ${loss.hashes.size} contenus qui ont quitté Drive, décomptés, dont ${loss.past.size} connus d'avant « Vider la file »")
    }

    private val deliveriesLock = Any()

    /** Même enchaînement que `BackupMemory.settleWithdrawn` dans l'appli. */
    private fun settleWithdrawn() = synchronized(deliveriesLock) {
        settleGone()
        withdrawn -= queue.state.value.items.filter { it.status.isArrived }.mapNotNull { it.upload.sha256 }.toSet()
        if (withdrawn.isNotEmpty()) CardBook(ssd).withdraw(withdrawn)
    }

    /** Même règle que `BackupMemory.distrustChanged` dans l'appli : à garder pareille. */
    private fun distrustChanged() {
        val changed = queue.state.value.items.filter { it.status == ItemStatus.FAILED && it.problem == DriveUpload.NOT_THE_CARD_COPY_TEXT }
        if (changed.isEmpty()) return
        val indexes = IndexStore(ssd)
        val index = indexes.peek()
        val now = isoInstant(clock)
        val kept = index.entries.filterNot { entry ->
            changed.any {
                entry.sha256 == it.upload.expectedSha256 && entry.path.substringAfterLast('/') == it.name &&
                    (entry.importedAt <= isoInstant(it.upload.startedAtMs) || entry.importedAt > now)
            }
        }
        if (kept.size != index.entries.size) {
            indexes.save(MediaIndex(kept))
            tell("  ${index.entries.size - kept.size} copie abîmée écartée de l'index")
        }
    }

    // --- Vérité ---

    /** Tout ce que les SSD ont contenu au départ d'un envoi. Autre chose dans Drive est arrivé abîmé. */
    private val genuine = HashSet<String>()

    private val outOfSight = HashSet<String>()

    /** Un fichier faux sous un vrai nom ne se tait jamais : une ligne, ou la liste des exemplaires sans ligne, s'en souvient. */
    private fun checkWrongNames(drive: FakeDrive) {
        val state = queue.state.value
        val uploads = state.items.map { it.upload } + state.loose.map { it.upload }
        synchronized(drive.files) { drive.files.values.filter { "abîmé" !in it.name && sha256(it.content) !in genuine } }.forEach { file ->
            val known = uploads.any { it.fileId == file.id || it.attemptId == file.attempt || it.damaged.any { copy -> copy.id == file.id } }
            // Google le dit introuvable : l'appli ne peut ni le renommer ni le montrer, et cesse de le suivre, même si l'accès revient.
            if (!known && drive.isLost(file)) outOfSight += file.id
            if (!known && file.id !in outOfSight) broken(3, "${file.name} est faux dans Drive, garde son nom, et l'appli ne le sait plus")
        }
        // Arrivé ou reconnu : la ligne désigne un fichier au bon contenu, que l'appli n'a pas renommé.
        for (item in state.items.filter { it.status.isArrived }) {
            val file = item.upload.fileId?.let { drive.files[it] } ?: broken(3, "${item.name} dit arrivé, sans fichier dans Drive")
            if ("abîmé" in file.name || sha256(file.content) != item.upload.sha256) broken(3, "${item.name} dit arrivé, mais ${file.name} est faux")
        }
    }

    /**
     * Fin d'envoi sans panne : l'appli a pu tout contrôler. Un fichier faux sous un vrai nom est alors dit, pas seulement
     * retenu, ni laissé « pas contrôlé ». Seule exception : sa propre ligne, reçue mais jamais vérifiée, annoncée « en échec, à relancer ».
     */
    private fun checkNothingSilent(drive: FakeDrive, outcome: QueueOutcome) {
        val wrong = synchronized(drive.files) { drive.files.values.filter { "abîmé" !in it.name && sha256(it.content) !in genuine } }
            // Introuvable, ou l'a été : même limite que dans [checkWrongNames]. À la corbeille, il reste exigé.
            .filterNot { drive.isLost(it) || it.id in outOfSight }
        val said = outcome.damaged.orEmpty()
        val failed = queue.state.value.items.filter { it.status == ItemStatus.FAILED }.mapNotNull { it.upload.fileId }
        wrong.firstOrNull { "« ${it.name} » est abîmé" !in said && "autre(s) fichier(s) abîmé(s)" !in said && !(it.id in failed && "en échec" in outcome.message) }
            ?.let { broken(3, "${it.name} est faux dans Drive, garde son nom, et la fin d'envoi ne le dit pas : ${outcome.message}") }
    }

    private fun snapshot(disk: Disk) = disk.store.files.filterKeys { !it.startsWith("$SYSTEM/") && it !in disk.store.noted }

    private fun onSsd(bytes: ByteArray, disk: Disk = this.disk) = disk.store.files.any { (path, content) ->
        !path.startsWith("$SYSTEM/") && !path.endsWith(TEMPORARY_SUFFIX) && content.contentEquals(bytes)
    }

    private fun inDrive(bytes: ByteArray): Boolean = drive != null &&
        synchronized(drive.files) { drive.files.values.any { "abîmé" !in it.name && it.content.contentEquals(bytes) && !drive.isTrashed(it) && !drive.isLost(it) } }

    private fun checkSaved(card: FakeCard, claim: String) = card.files.forEach { (path, file) ->
        if (!onSsd(file.bytes) && sha256(file.bytes) !in damaged) broken(1, "$claim, mais $path (${describe(file.bytes)}) n'est pas sur le SSD")
    }

    /** Invariant 4, et 5 pour le SSD. */
    private fun checkDisks() = disks.forEach { disk ->
        val now = snapshot(disk)
        for ((path, content) in disk.before) {
            val found = disk.store.files[path] ?: broken(4, "$path a disparu du SSD")
            if (!found.contentEquals(content)) broken(4, "$path a été modifié sur le SSD")
        }
        val changes = disk.store.changes
        for (i in disk.changesSeen.get() until changes.size) {
            val (operation, path) = changes[i]
            val allowed = when (operation) {
                "système" -> path.startsWith("$SYSTEM/")
                "effacer", "créer", "écrire" -> path.endsWith(TEMPORARY_SUFFIX) && path !in disk.before
                else -> operation == "nommer" && path !in disk.before
            }
            if (!allowed) broken(4, "« $operation » sur $path")
        }
        disk.changesSeen.set(changes.size)
        disk.before = now
        if (!duplicatesAllowed) {
            now.filterKeys { it !in disk.foreign && !it.endsWith(TEMPORARY_SUFFIX) }.filterValues { it.isNotEmpty() }
                .entries.groupBy { sha256(it.value) }.values.firstOrNull { it.size > 1 }
                ?.let { same -> broken(5, "même contenu copié ${same.size} fois : ${same.map { it.key }}") }
        }
    }

    private fun check() {
        checkDisks()
        for (card in cards) {
            val balance = PreparedBackup.inspect(card, ssd, clock).balance
            if (balance.copies >= 1) checkSaved(card, "bilan « ${balance.advice} »")
            if (balance.copies == 2 || balance.canFormat) card.files.forEach { (path, file) ->
                if (drive != null && !inDrive(file.bytes)) broken(2, "bilan « ${balance.advice} », mais $path (${describe(file.bytes)}) n'est pas dans Drive")
            }
            if (drive == null && balance.copies == 2) broken(2, "deux copies sans aucun envoi")
        }
        for (balance in CardBalance.all(ssd)) {
            if (balance.canFormat) broken(2, "carte absente dite formatable")
            if (balance.copies < 1) continue
            lastSaved["${disk.number} ${balance.cardId}"].orEmpty().forEach {
                if (!onSsd(it) && sha256(it) !in damaged) broken(1, "carte absente « ${balance.advice} », mais ${describe(it)} n'est pas sur le SSD")
                if (balance.copies == 2 && !inDrive(it)) broken(2, "carte absente « ${balance.advice} », mais ${describe(it)} n'est pas dans Drive")
            }
        }
        val drive = drive ?: return
        for (item in queue.state.value.items) {
            if (!item.status.isArrived) continue
            val hash = item.upload.expectedSha256 ?: broken(3, "fichier envoyé sans empreinte de la carte")
            if (synchronized(drive.files) { drive.files.values.none { "abîmé" !in it.name && sha256(it.content) == hash } }) {
                broken(3, "${item.name} compté envoyé, contenu absent de Drive")
            }
        }
        if (drive.files.size < driveCount) broken(4, "fichier supprimé de Drive")
        driveCount = drive.files.size
        checkWrongNames(drive)
        // Un envoi arrêté peut encore recevoir sa réponse : le faux Drive écrit pendant ce contrôle.
        synchronized(drive.requests) { drive.requests.firstOrNull { it.method !in setOf("GET", "POST", "PUT", "PATCH") } }?.let { broken(4, "demande ${it.method} à Drive") }
        if (!resendsAllowed) {
            synchronized(drive.files) { drive.files.values.filter { it.content.isNotEmpty() && !drive.isGone(it.id) } }.groupBy { it.parent to sha256(it.content) }.values.firstOrNull { it.size > 1 }
                ?.let { same -> broken(5, "même contenu envoyé ${same.size} fois : ${same.map { it.name }}") }
        }
    }

    /** Invariant 6 : plus aucune panne, tout doit finir en un nombre borné d'étapes. */
    private fun finish() {
        tell("plus de panne")
        for (card in cards) {
            if (card.files.isEmpty()) continue
            var last: BackupReport? = null
            for (round in 1..4) {
                clock += 60_000
                val report = backup(card, withFaults = false)
                last = report
                check()
                if (report?.status != BackupStatus.COMPLETE) continue
                if (!withDrive) break
                queue.retry()
                send(withFaults = false, everywhere = true)
                check()
                if (balance(card).state == CardState.TWO_COPIES || lostCards && queue.state.value.items.none { it.status == ItemStatus.FAILED }) break
            }
            if (last?.status != BackupStatus.COMPLETE) broken(6, "sauvegarde jamais complète : ${last?.message}")
            val balance = balance(card)
            val wanted = if (withDrive) CardState.TWO_COPIES else CardState.ONE_COPY
            // Un fichier sans date est relu à chaque fois : la carte n'est jamais dite formatable, par prudence.
            val undated = card.files.values.any { (it.mtime ?: 0) <= 0 }
            if (balance.state != wanted && !lostCards && !undated) broken(6, "bilan ${balance.state} au lieu de $wanted : $balance")
            // Une sauvegarde de plus, sans changement : rien ne doit être copié ni envoyé.
            val copies = snapshot(disk).count { it.value.isNotEmpty() }
            val sent = sentCount()
            clock += 60_000
            val again = backup(card, withFaults = false)
            if (again?.status != BackupStatus.COMPLETE || again.copied.any { it.size > 0 } || snapshot(disk).count { it.value.isNotEmpty() } != copies) {
                broken(5, "seconde sauvegarde sans changement : ${again?.message}")
            }
            if (withDrive) {
                send(withFaults = false, everywhere = true)
                if (sentCount() != sent) broken(5, "second envoi sans changement : ${sentCount()} fichiers au lieu de $sent")
            }
            check()
        }
    }

    /** Sans les fichiers vides, recopiés dans chaque dossier : ils n'ont aucun contenu à garder. */
    private fun sentCount() = drive?.files?.let { files -> synchronized(files) { files.values.count { it.content.isNotEmpty() } } }

    private fun balance(card: FakeCard) = PreparedBackup.inspect(card, ssd, clock).balance

    private companion object {
        const val ROOT = "racine"
        const val ABOVE = "dessus"
        const val SYSTEM = SteppedStore.SYSTEM
        const val SHOT = 1_790_000_000_000
        const val NOON = 1_792_100_000_000
        val HASH = Regex(",\"sha256Checksum\":\"[0-9a-f]+\"")
        val SIZES = listOf(0, 1, 40, 40, 41, 300, 300, 4096, 9_000)
        val SHIFTS = listOf(0L, 0L, 0L, 500L, 1_000L, 2_000L, 2_001L, 3_000L, 4_000L, 86_400_000L)
        val FOLDERS = listOf("", "DCIM/100MEDIA/", "DCIM/101MEDIA/", "PRIVATE/")
        private val LONG = "V".repeat(240) + ".MP4"
        val NAMES = listOf(
            "DJI_0001.MP4", "DJI_0001.MP4", "DJI_0001.MP4", "DJI_0002.MP4", "DJI_0002.MP4", "DJI_0001_2.MP4", "dji_0001.mp4", "DJI_0003.JPG",
            "DJI_0004.JPG", "Été.JPG", "SansExtension", LONG, LONG.replaceFirst('V', 'W'),
        )
        val TARGETS = listOf(
            BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone M30T"),
            BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Kévin"),
        )
        val CONFIG = QueueConfig(
            maxAttempts = 3, retryBaseMs = 1, retryMaxMs = 5, maxOfflineMs = 300, bigFileBytes = 5_000, pollMs = 5,
            upload = UploadConfig(
                backoffBaseMs = 1, backoffMaxMs = 4, maxStallMs = 60, checksumWaitMs = 40, checksumPollMs = 2,
                searchAttempts = 1, searchPauseMs = 1, bufferSize = 4096, finalAnswerTimeoutMs = 5_000,
            ),
        )
    }
}
