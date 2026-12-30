package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardAction
import fr.julok.esamsauvegarde.core.card.CardRecord
import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.card.ImportStats
import fr.julok.esamsauvegarde.core.card.ProvenFile
import fr.julok.esamsauvegarde.core.card.createCardRecord
import fr.julok.esamsauvegarde.core.card.recordImportStats
import fr.julok.esamsauvegarde.core.card.transitionCard
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.copy.CopyEngine
import fr.julok.esamsauvegarde.core.copy.CopyFailure
import fr.julok.esamsauvegarde.core.copy.CopyListener
import fr.julok.esamsauvegarde.core.copy.CopyReport
import fr.julok.esamsauvegarde.core.copy.CopyResult
import fr.julok.esamsauvegarde.core.copy.CopySettings
import fr.julok.esamsauvegarde.core.copy.FailureReason
import fr.julok.esamsauvegarde.core.copy.ReadProof
import fr.julok.esamsauvegarde.core.index.HashDecision
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.index.PlanDecision
import fr.julok.esamsauvegarde.core.index.addEntry
import fr.julok.esamsauvegarde.core.index.decideAfterHash
import fr.julok.esamsauvegarde.core.index.planCard
import fr.julok.esamsauvegarde.core.index.storedPaths
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.ProgressListener
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.percentDone
import fr.julok.esamsauvegarde.core.naming.nameKey
import fr.julok.esamsauvegarde.core.naming.resolveFileNameCollision
import fr.julok.esamsauvegarde.core.naming.splitExtension
import fr.julok.esamsauvegarde.core.storage.AppendOnlyFolder
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.ReadableFile
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Étape du fichier annoncé par [BackupProgress]. */
enum class CopyStage { COPYING, CHECKING, DONE }

data class BackupProgress(
    /** Chemin du fichier depuis la racine de la carte. */
    val path: String,
    val stage: CopyStage,
    /** Fichiers terminés, ceux déjà sauvegardés compris. */
    val filesDone: Int,
    val files: Int,
    /** Octets copiés et octets relus, additionnés : chaque fichier compte deux fois. */
    val workDone: Long,
    val work: Long,
    /** Fichiers pas encore traités, celui en cours compris. */
    val filesLeft: Int = 0,
    val bytesLeft: Long = 0,
) {
    val text: String
        get() = "${percentDone(workDone, work) ?: 100} % - $detail"

    /** Le même avancement, sans le pourcentage. */
    val detail: String
        get() = "$filesDone ${if (files > 1) "fichiers" else "fichier"} sur $files - " +
            "${formatBytes(workDone / 2)} sur ${formatBytes(work / 2)}"
}

interface BackupListener : ProgressListener, Journal {
    fun onBackup(progress: BackupProgress) = Unit

    /**
     * Fichiers désormais sur le SSD et vérifiés : d'abord en une fois ceux qui y étaient déjà, puis chacun
     * dès sa vérification. Appelé dans le fil de la copie, qui attend le retour.
     */
    fun onSaved(entries: List<IndexEntry>) = Unit
}

enum class BackupStatus {
    /** Tous les fichiers de la carte sont sur le SSD, vérifiés. */
    COMPLETE,

    /** Au moins un fichier en échec, illisible ou dont la relecture n'est pas prouvée. */
    INCOMPLETE,
    CANCELLED,

    /** Support débranché : à reprendre dès son retour. */
    CARD_LOST,
    SSD_LOST,
    NO_SPACE,
}

class FailedFile(val name: String, val path: String, val reason: String)

class BackupReport(
    val status: BackupStatus,
    /** Fichiers copiés et vérifiés depuis le début de l'opération, reprises comprises. */
    val copied: List<IndexEntry>,
    /** Fichiers dont une copie était déjà sur le SSD. */
    val alreadySaved: List<IndexEntry>,
    val failed: List<FailedFile>,
    /** Copies identiques dont rien ne prouve que la relecture vient du SSD. */
    val unproven: List<String>,
    val unreadable: List<String>,
    /** Fichiers non tentés. */
    val left: List<String>,
    val warnings: List<String>,
    /** Fichier en cours quand un support s'est débranché : chemin sur la carte. */
    val interruptedOn: String? = null,
) {
    /** Empreintes de cette carte déjà confirmées par Drive. Null : pas de fiche, ou fiche d'une version plus ancienne. */
    var onDrive: Set<String>? = null
        internal set

    /** Tout ce qui est en sécurité sur le SSD. */
    val saved: List<IndexEntry> get() = copied + alreadySaved
    val incompleteFlights: List<String> get() = Flights.incomplete(
            failed.map { it.name } + unproven + left + unreadable.map { it.substringAfterLast('/') },
        )

    val message: String
        get() = when (status) {
            BackupStatus.CARD_LOST -> "Carte débranchée. Rebranchez-la : la sauvegarde reprendra toute seule."
            BackupStatus.SSD_LOST -> "SSD débranché. Rebranchez-le : la sauvegarde reprendra toute seule."
            BackupStatus.NO_SPACE -> "Le SSD est plein. Branchez-en un autre ou faites de la place, puis reprenez la sauvegarde. $summary"
            BackupStatus.CANCELLED -> "Sauvegarde arrêtée. Reprenez-la pour copier la suite. $summary"
            BackupStatus.COMPLETE ->
                if (copied.isEmpty()) "Rien de nouveau : les ${alreadySaved.size} fichiers de cette carte sont déjà sur le SSD."
                else "Sauvegarde terminée. $summary"
            BackupStatus.INCOMPLETE -> "Sauvegarde incomplète. Gardez la carte. $summary"
        }

    private val summary: String
        get() = listOfNotNull(
            "${count(copied.size, "copié et vérifié", "copiés et vérifiés")}, " +
                "${alreadySaved.size} déjà ${if (alreadySaved.size > 1) "sauvegardés" else "sauvegardé"}, " +
                "${failed.size} ${if (failed.size > 1) "échecs" else "échec"}.",
            left.size.takeIf { it > 0 }?.let { "${count(it, "pas encore copié", "pas encore copiés")}." },
            unreadable.size.takeIf { it > 0 }?.let { "$it ${if (it > 1) "éléments illisibles" else "élément illisible"} sur la carte." },
            unproven.size.takeIf { it > 0 }?.let {
                "${count(it, "copié à contrôler", "copiés à contrôler")} : débranchez et rebranchez le SSD, puis appuyez sur « Analyser la carte »."
            },
        ).joinToString(" ")

    private fun count(n: Int, one: String, many: String) = if (n > 1) "$n fichiers $many" else "$n fichier $one"
}

/**
 * Sauvegarde d'une carte entière. Chaque fichier finit dans une seule catégorie : copié et vérifié,
 * déjà sauvegardé, à contrôler, en échec, ou non traité. Bloque le fil appelant.
 *
 * [operationStart] : début de l'opération, gardé d'une reprise à l'autre pour un bilan juste.
 * [order] : par quels fichiers commencer. Tous sont copiés dans tous les cas.
 * [interruptions] : nombre de débranchements pendant chaque fichier, par chemin. Un fichier abîmé peut faire
 * décrocher le lecteur à chaque essai : il passe après les autres, puis est abandonné au bout de [MAX_INTERRUPTIONS].
 */
class BackupRunner(
    private val card: CardSource,
    private val ssd: BackupStore,
    private val target: BackupTarget,
    private val operationStart: String,
    private val cancel: CancelSignal,
    private val listener: BackupListener,
    private val now: () -> Long = System::currentTimeMillis,
    settings: CopySettings = CopySettings(),
    private val order: CopyOrder = CopyOrder(),
    private val interruptions: Map<String, Int> = emptyMap(),
) {
    private val engine = CopyEngine(settings)
    private val indexes = IndexStore(ssd)
    private val folderPath = target.path.joinToString("/")

    private var index = MediaIndex()

    /** Voir [PreparedBackup.unread]. */
    private var unread = emptyList<IndexEntry>()

    /** Voir [PreparedBackup.gone]. */
    private var gone = emptyList<IndexEntry>()
    private val copied = mutableListOf<Kept>()
    private val alreadySaved = mutableListOf<Kept>()
    private val failed = LinkedHashMap<String, FailedFile>()
    private val unproven = mutableListOf<String>()
    private val warnings = mutableListOf<String>()

    /** Noms pris dans le dossier d'arrivée, avec leur taille si c'est un fichier entier. */
    private val names = LinkedHashMap<String, StoredEntry?>()
    private var cardId: String? = null
    private var fileCount = 0
    private var bytesTotal = 0L
    private var bytesCopied = 0L
    private var bytesVerified = 0L
    private var filesLeft = 0
    private var bytesLeft = 0L
    private var lastSave = 0L

    /** Fiche de la carte, si elle a déjà été sauvegardée. */
    private var record: CardRecord? = null
    private var current: String? = null

    /** Fichier de la carte, et la copie qui le met en sécurité. */
    private class Kept(val file: ImportCandidate, val entry: IndexEntry)

    private class Stop(val status: BackupStatus) : Exception()

    /** Lève StorageException seulement si la carte ou le SSD ne répond pas dès le départ. */
    fun run(analysed: PreparedBackup): BackupReport {
        val startMs = now()
        // Entre l'analyse et le démarrage, un fichier a pu être effacé du SSD, ou le SSD changé.
        val prepared = analysed.against(ssd)
        index = prepared.index
        unread = prepared.unread
        gone = prepared.gone
        record = prepared.record
        cardId = prepared.record?.id ?: prepared.fingerprint.id
        fileCount = prepared.scan.files.size
        lastSave = startMs
        val unsorted = mutableListOf<ScannedFile>()
        prepared.plan.files.zip(prepared.scan.files).forEach { (planned, file) ->
            val match = planned.match
            if (planned.decision != PlanDecision.SKIP_QUICK || match == null) unsorted += file
            else if (match.importedAt >= operationStart && match.path.startsWith("$folderPath/")) copied += Kept(file.candidate, match)
            else alreadySaved += Kept(file.candidate, match)
        }
        val (abandoned, wanted) = unsorted.partition { times(it) >= MAX_INTERRUPTIONS }
        for (file in abandoned) failed[file.candidate.relativePath] = FailedFile(file.candidate.name, file.candidate.relativePath, UNPLUGS)
        val todo = inOrder(wanted)
        filesLeft = todo.size
        bytesLeft = todo.sumOf { it.candidate.size }
        val present = (copied + alreadySaved).map { it.entry }
        if (present.isNotEmpty()) listener.onSaved(order.sort(present, { it.name }, { it.mtime }))
        // Tout le volume de l'opération, pour un pourcentage qui ne repart pas de zéro à la reprise.
        record = record?.let { card ->
            // Fiche d'une version plus ancienne : « archivée » voulait dire que tous ses fichiers étaient aussi dans
            // Drive. Ses fichiers à elle, et à ce moment-là : pas ceux copiés depuis, ni ceux d'une autre carte.
            val until = listOfNotNull(card.archivedConfirmedAt, card.lastImportAt).minOrNull()
            if (card.onDrive != null || card.status != CardStatus.ARCHIVED || until == null) card
            else card.copy(onDrive = present.filter { it.cardId == card.id && it.importedAt <= until }.mapTo(LinkedHashSet()) { it.sha256 } - ssd.withdrawn)
        }
        val before = copied.sumOf { it.entry.size }
        bytesTotal = before + bytesLeft
        bytesCopied = before
        bytesVerified = before
        listener.log("backup_plan", mapOf("files" to fileCount, "todo" to todo.size, "bytes" to bytesTotal, "unreadable" to prepared.scan.unreadable.size))

        var stopped: BackupStatus? = null
        if (cancel.isCancelled) stopped = BackupStatus.CANCELLED
        else {
            try {
                cleanLeftovers()
            } catch (stop: Stop) {
                stopped = stop.status
            }
        }
        if (stopped == null && todo.isNotEmpty()) {
            try {
                val folder = ssd.folder(target.path)
                ssd.list(target.path).forEach { reserve(it.name, it) }
                process(todo) {
                    save(it, folder)
                    filesLeft--
                    bytesLeft -= it.candidate.size
                    publish(it.candidate, CopyStage.DONE)
                }
                // Second passage : un contact qui bouge ou une relecture ratée passent souvent mieux ensuite.
                val again = inOrder(wanted.filter { it.candidate.relativePath in failed })
                if (again.isNotEmpty()) {
                    listener.log("backup_last_pass", mapOf("files" to again.size))
                    // Un nom définitif a pu être donné sans que le SSD ne le confirme : la copie est alors déjà là.
                    refreshNames()
                }
                process(again) { file ->
                    val before = failed.remove(file.candidate.relativePath)
                    try {
                        save(file, folder)
                    } catch (stop: Stop) {
                        if (before != null) failed[before.path] = before
                        throw stop
                    }
                }
                if (again.isNotEmpty()) cleanLeftovers()
            } catch (stop: Stop) {
                stopped = stop.status
            } catch (e: StorageException) {
                stopped = lostSupport() ?: throw e
            }
        }
        return close(prepared, todo.map { it.candidate.name }, stopped, startMs)
    }

    private fun inOrder(files: List<ScannedFile>) =
        ArrayDeque(order.sort(files, { it.candidate.name }, { it.candidate.mtime }).sortedBy(::times))

    private fun times(file: ScannedFile) = interruptions[file.candidate.relativePath] ?: 0

    /** Un reste impossible à effacer n'empêche pas de sauvegarder. */
    private fun cleanLeftovers() {
        try {
            ssd.cleanLeftovers()
        } catch (e: StorageException) {
            listener.log("backup_leftover_kept", mapOf("problem" to e.problem.name))
            lostSupport()?.let { throw Stop(it) }
        }
    }

    private fun refreshNames() {
        try {
            ssd.list(target.path).forEach { reserve(it.name, it) }
        } catch (e: StorageException) {
            listener.log("backup_names_failed", mapOf("problem" to e.problem.name))
            lostSupport()?.let { throw Stop(it) }
        }
    }

    /**
     * De nouveaux fichiers rejoignent le SSD : la carte n'a plus deux copies de tout. Noté dès maintenant, car
     * une sauvegarde interrompue ne mettrait plus sa fiche à jour, et la fin d'un envoi précédent l'archiverait à
     * tort. Un échec est retenté au fichier suivant.
     */
    private fun noteNewContent() {
        val card = record?.takeIf { it.status != CardStatus.SAVED || !it.pendingNewContent } ?: return
        try {
            val noted = transitionCard(card, CardAction.NewContentSeen(isoInstant(now())))
            CardBook(ssd).save(noted)
            record = noted
        } catch (e: StorageException) {
            listener.log("backup_card_failed", mapOf("problem" to e.problem.name))
        }
    }

    /** Un fichier n'est retiré de [files] qu'une fois traité : le reste est « non traité ». */
    private fun process(files: ArrayDeque<ScannedFile>, action: (ScannedFile) -> Unit) {
        while (files.isNotEmpty()) {
            if (cancel.isCancelled) throw Stop(BackupStatus.CANCELLED)
            action(files.first())
            files.removeFirst()
            current = null
            if (now() - lastSave >= SAVE_EVERY_MS) saveIndex()
        }
    }

    private fun save(file: ScannedFile, folder: AppendOnlyFolder) {
        val candidate = file.candidate
        val source = card.file(file.entry)
        current = candidate.relativePath
        publish(candidate, CopyStage.COPYING)
        val startCopied = bytesCopied
        val startVerified = bytesVerified
        try {
            // Même taille qu'un contenu connu, ou même nom et même taille sur place : l'empreinte
            // tranche avant toute écriture. Rare, donc sans effet sur la vitesse.
            val twins = twins(candidate)
            if (candidate.size == 0L) {
                // Rien à comparer : un fichier vide du même nom est le même fichier.
                twins.firstOrNull()?.let { return adopt(candidate, it, EMPTY_SHA256) }
            } else if (twins.isNotEmpty() || index.entries.any { it.size == candidate.size }) {
                val sha256 = source.open().use(::hash)
                val decision = decideAfterHash(index, candidate.name, sha256, emptyList())
                if (decision is HashDecision.Duplicate) {
                    if (decision.existing.cardId != cardId) noteNewContent()
                    alreadySaved += Kept(candidate, decision.existing)
                    listener.onSaved(listOf(decision.existing))
                    return
                }
                // Copie terminée juste avant une coupure, que l'index ne connaît pas encore.
                for (twin in twins) {
                    val proven = sameOnSsd(twin, sha256) ?: continue
                    if (proven) return adopt(candidate, twin, sha256)
                    listener.log("backup_adopt_unproven")
                    unproven += candidate.name
                    return
                }
            }
            copy(file, source, folder, startCopied, startVerified)
        } catch (e: StorageException) {
            if (cancel.isCancelled) throw Stop(BackupStatus.CANCELLED)
            fail(file, e.problem, if (e.side == StorageSide.SOURCE) UNREADABLE else NOT_WRITTEN)
        } finally {
            // Copié, écarté ou en échec : ce fichier ne reste pas dans ce qui est à faire.
            bytesCopied = startCopied + candidate.size
            bytesVerified = startVerified + candidate.size
            publish(candidate, CopyStage.DONE)
        }
    }

    /** Copies déjà en place qui pourraient être ce fichier : même taille, même nom, avec ou sans suffixe « _2 ». */
    private fun twins(file: ImportCandidate): List<StoredEntry> {
        val (base, extension) = splitExtension(nameKey(file.name))
        return names.values.filterNotNull().filter { stored ->
            if (stored.isFolder || stored.size != file.size) return@filter false
            val key = nameKey(stored.name)
            key == base + extension || key.startsWith(base) && key.endsWith(extension) && key.length > base.length + extension.length &&
                COLLISION_SUFFIX.matches(key.substring(base.length, key.length - extension.length))
        }
    }

    private fun adopt(file: ImportCandidate, twin: StoredEntry, sha256: String) {
        listener.log("backup_adopted")
        noteNewContent()
        val entry = entry(file, twin.name, sha256)
        record(entry)
        alreadySaved += Kept(file, entry)
        listener.onSaved(listOf(entry))
    }

    /** Ce que l'index disait de cet emplacement est périmé : le fichier vient d'y être lu. */
    private fun record(entry: IndexEntry) {
        index = addEntry(MediaIndex(index.entries.filterNot { it.sha256 != entry.sha256 && it.path.equals(entry.path, ignoreCase = true) }), entry)
    }

    private fun copy(
        file: ScannedFile,
        source: ReadableFile,
        folder: AppendOnlyFolder,
        startCopied: Long,
        startVerified: Long,
    ) {
        val candidate = file.candidate
        noteNewContent()
        val name = resolveFileNameCollision(candidate.name, names.values.mapNotNull { it?.name } + partOwners() + staleNames(candidate))
        val progress = object : CopyListener {
            override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) {
                if (phase == Phase.COPY) bytesCopied = startCopied + bytesDone
                else if (phase == Phase.VERIFY) {
                    bytesCopied = startCopied + candidate.size
                    bytesVerified = startVerified + bytesDone
                }
                listener.onProgress(phase, if (phase == Phase.COPY) bytesCopied else bytesVerified, this@BackupRunner.bytesTotal)
                publish(candidate, if (phase == Phase.VERIFY) CopyStage.CHECKING else CopyStage.COPYING)
            }
        }
        when (val result = engine.copy(source, folder, name, cancel, progress)) {
            is CopyResult.Verified -> {
                logCopy(result.report, "verified")
                val entry = entry(candidate, result.finalName, result.sha256)
                record(entry)
                copied += Kept(candidate, entry)
                reserve(result.finalName, StoredEntry(result.finalName, false, candidate.size))
                listener.onSaved(listOf(entry))
            }
            is CopyResult.MatchUnproven -> {
                // Pas dans l'index : la prochaine sauvegarde relira cette copie au lieu de l'écarter.
                logCopy(result.report, "unproven")
                unproven += candidate.name
                reserve(result.finalName, StoredEntry(result.finalName, false, candidate.size))
            }
            is CopyResult.Cancelled -> throw Stop(BackupStatus.CANCELLED)
            is CopyResult.Failed -> {
                logCopy(result.report, "failed")
                fail(file, result.failure.problem, reason(result.failure, candidate.size))
            }
        }
    }

    private fun fail(file: ScannedFile, problem: StorageProblem, reason: String) {
        listener.log("backup_file_failed", mapOf("problem" to problem.name, "reason" to reason))
        lostSupport()?.let { throw Stop(it) }
        if (problem == StorageProblem.NO_SPACE) throw Stop(BackupStatus.NO_SPACE)
        val candidate = file.candidate
        failed[candidate.relativePath] = FailedFile(candidate.name, candidate.relativePath, reason)
    }

    private fun lostSupport(): BackupStatus? = when {
        !ssd.isReachable() -> BackupStatus.SSD_LOST
        !card.isReachable() -> BackupStatus.CARD_LOST
        else -> null
    }

    private fun reason(failure: CopyFailure, size: Long) = when {
        failure.reason == FailureReason.HASH_MISMATCH -> "La copie n'était pas identique à l'original : elle a été écartée."
        failure.side == StorageSide.SOURCE -> UNREADABLE
        size > FAT32_LIMIT -> TOO_BIG
        else -> NOT_WRITTEN
    }

    private fun close(prepared: PreparedBackup, left: List<String>, stopped: BackupStatus?, startMs: Long): BackupReport {
        var status = stopped
        var checked = false
        if (status == null || status == BackupStatus.CANCELLED || status == BackupStatus.CARD_LOST || status == BackupStatus.NO_SPACE) {
            try {
                checked = dropLost()
                if (copied.isNotEmpty() || alreadySaved.isNotEmpty()) writeIndex()
            } catch (e: StorageException) {
                listener.log("backup_index_failed", mapOf("problem" to e.problem.name))
                if (!ssd.isReachable()) status = BackupStatus.SSD_LOST
                else warnings += "Le SSD n'a pas pu noter ce qui vient d'être copié : à la prochaine sauvegarde, ces fichiers seront relus."
            }
        }
        val complete = checked && !prepared.scan.isPartial && failed.isEmpty() && unproven.isEmpty() && left.isEmpty() && prepared.scan.unreadable.isEmpty()
        val report = BackupReport(
            status ?: if (complete) BackupStatus.COMPLETE else BackupStatus.INCOMPLETE,
            copied.map { it.entry }, alreadySaved.map { it.entry }, failed.values.toList(), unproven, prepared.scan.unreadable, left,
            listOfNotNull(prepared.warning) + warnings,
            interruptedOn = current?.takeIf { status == BackupStatus.CARD_LOST || status == BackupStatus.SSD_LOST },
        )
        if (report.status == BackupStatus.COMPLETE) rememberCard(prepared, startMs)
        report.onDrive = record?.onDrive
        listener.log(
            "backup_end",
            mapOf(
                "status" to report.status.name, "copied" to copied.size, "already" to alreadySaved.size, "failed" to failed.size,
                "unproven" to unproven.size, "left" to left.size,
            ),
        )
        return report
    }

    /**
     * Contrôle final : chaque copie annoncée est bien listée sur le SSD, à la bonne taille, y compris celles
     * d'une sauvegarde précédente. Faux si un dossier n'a pas pu être relu : rien n'est alors annoncé terminé.
     */
    private fun dropLost(): Boolean {
        val folders = HashMap<String, Map<String, Long>?>()
        var checked = true
        fun sizes(folder: String) = folders.getOrPut(folder) {
            try {
                ssd.list(folder.split('/')).filterNot { it.isFolder }.associate { it.name to it.size }
            } catch (e: StorageException) {
                if (!ssd.isReachable()) throw e
                listener.log("backup_check_failed", mapOf("problem" to e.problem.name))
                null
            }
        }
        val lost = (copied + alreadySaved).filter { kept ->
            val found = storedPaths(kept.entry).map { path ->
                val folder = sizes(path.substringBeforeLast('/', ""))
                if (folder == null) checked = false
                if (folder == null) null else folder[path.substringAfterLast('/')] ?: -1L
            }
            null !in found && (-1L in found || found.sumOf { it ?: 0 } != kept.entry.size)
        }.toSet()
        if (!checked) warnings += "Le SSD n'a pas pu être relu au contrôle final : débranchez-le, rebranchez-le, puis appuyez sur « Analyser la carte »."
        if (lost.isEmpty()) return checked
        listener.log("backup_lost", mapOf("files" to lost.size))
        copied -= lost
        alreadySaved -= lost
        val entries = lost.mapTo(HashSet()) { it.entry }
        index = MediaIndex(index.entries.filterNot { it in entries })
        for (kept in lost) {
            val path = kept.file.relativePath
            failed[path] = FailedFile(kept.file.name, path, "Introuvable sur le SSD au contrôle final. Appuyez sur « Analyser la carte ».")
        }
        return checked
    }

    /** Une fiche de carte non écrite ne remet pas la sauvegarde en cause. */
    private fun rememberCard(prepared: PreparedBackup, startMs: Long) = try {
        val at = isoInstant(now())
        val card = record?.copy(fingerprint = prepared.fingerprint) ?: createCardRecord(prepared.fingerprint, at)
        val done = transitionCard(card.copy(label = target.source), CardAction.ImportDone(at, copied.size))
        val stats = ImportStats(at, copied.size, copied.sumOf { it.entry.size }, now() - startMs, prepared.scan.unreadable.size)
        val contents = (copied + alreadySaved).mapTo(LinkedHashSet()) { it.entry.sha256 }
        CardBook(ssd).save(recordImportStats(done, stats).copy(contents = contents, proven = provenFiles(prepared)))
    } catch (e: StorageException) {
        listener.log("backup_card_failed", mapOf("problem" to e.problem.name))
    }

    /**
     * Fichiers que la prochaine analyse ne retrouverait pas seule dans l'index : le même contenu deux fois sur la
     * carte (dossier BACKUP des caméras, copie faite dans l'appareil), ou déjà copié d'une autre carte. Sans cette
     * note, la carte resterait « à sauvegarder » pour toujours. Tous les fichiers d'un même contenu sont notés ensemble.
     */
    private fun provenFiles(prepared: PreparedBackup): List<ProvenFile> {
        val hashes = (copied + alreadySaved).associate { it.file.relativePath to it.entry.sha256 }
        val lost = planCard(index, prepared.scan.files.map { it.candidate }, cardId ?: prepared.fingerprint.id).files
            .filter { it.match?.sha256 != hashes[it.candidate.relativePath] }
            .mapNotNullTo(HashSet()) { hashes[it.candidate.relativePath] }
        return prepared.scan.files.map { it.candidate }.filter { it.mtime > 0 && hashes[it.relativePath] in lost }
            .map { ProvenFile(it.relativePath, it.size, it.mtime, hashes.getValue(it.relativePath)) }
    }

    /** Sans oublier les copies dont le dossier était illisible, sauf si leur place vient d'être relue autrement. */
    private fun writeIndex() {
        val paths = index.entries.mapTo(HashSet()) { nameKey(it.path) }
        indexes.save(if (unread.isEmpty()) index else MediaIndex(index.entries + unread.filter { nameKey(it.path) !in paths }))
    }

    private fun saveIndex() {
        try {
            writeIndex()
        } catch (e: StorageException) {
            // Retenté à la fin. Un SSD absent se verra au fichier suivant.
            listener.log("backup_index_failed", mapOf("problem" to e.problem.name))
        }
        lastSave = now()
    }

    private fun entry(file: ImportCandidate, storedName: String, sha256: String) = IndexEntry(
        sha256, file.size, file.name, file.mtime, "$folderPath/$storedName", target.source, target.intervention, isoInstant(now()), cardId,
        cardPath = file.relativePath,
    )

    private fun reserve(name: String, entry: StoredEntry?) {
        names[nameKey(name)] = entry
    }

    /**
     * Noms libres sur le SSD, mais auxquels l'index encore écrit attribue un autre contenu de même taille. Après une
     * coupure avant l'écriture du nouvel index, un fichier posé là passerait pour ce contenu disparu.
     */
    private fun staleNames(file: ImportCandidate) = gone.filter {
        it.size == file.size && nameKey(it.path.substringBeforeLast('/', "")) == nameKey(folderPath) &&
            !(it.cardId == cardId && it.cardPath == file.relativePath && it.mtime == file.mtime && file.mtime > 0)
    }.map { it.path.substringAfterLast('/') }

    /** « DJI_0001.MP4.001 » occupe aussi le nom « DJI_0001.MP4 ». */
    private fun partOwners() = names.values.mapNotNull { it?.name }.filter { PART.containsMatchIn(it) }.map { it.replace(PART, "") }

    /**
     * Null si le contenu diffère. Sinon, vrai seulement si la relecture vient bien du SSD : juste après
     * une copie, elle peut encore venir de la mémoire du téléphone.
     */
    private fun sameOnSsd(twin: StoredEntry, sha256: String): Boolean? = try {
        ssd.reread(target.path + twin.name).use {
            if (hash(it) == sha256) ReadProof.isFromDevice(it.size, it.bytesFromDevice()) else null
        }
    } catch (e: StorageException) {
        // Un fichier du SSD qui ne se relit pas ne vaut pas une copie : l'original est copié à côté.
        if (!ssd.isReachable()) throw e
        listener.log("backup_twin_unreadable", mapOf("problem" to e.problem.name))
        null
    }

    private fun hash(input: ReadChannel): String {
        val digest = MessageDigest.getInstance("SHA-256")
        // Aligné : condition de la relecture directe sur le support.
        val buffer = ByteBuffer.allocateDirect(HASH_BUFFER + CopySettings.ALIGNMENT).alignedSlice(CopySettings.ALIGNMENT)
        while (true) {
            if (cancel.isCancelled) throw Stop(BackupStatus.CANCELLED)
            buffer.clear().limit(HASH_BUFFER)
            if (input.read(buffer) < 0) break
            buffer.flip()
            digest.update(buffer)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun publish(file: ImportCandidate, stage: CopyStage) = listener.onBackup(
        BackupProgress(file.relativePath, stage, copied.size + alreadySaved.size, fileCount, bytesCopied + bytesVerified, bytesTotal * 2, filesLeft, bytesLeft),
    )

    private fun logCopy(report: CopyReport, result: String) = listener.log(
        "backup_file",
        mapOf(
            "result" to result, "size" to report.size, "copyMs" to report.copyMs, "syncMs" to report.syncMs, "verifyMs" to report.verifyMs,
            "readBusyMs" to report.readBusyMs, "hashBusyMs" to report.hashBusyMs, "writeBusyMs" to report.writeBusyMs,
            "bytesFromDevice" to report.bytesFromDevice, "method" to report.verificationMethod,
        ),
    )

    companion object {
        /** Débranchements pendant un même fichier avant de l'abandonner. */
        const val MAX_INTERRUPTIONS = 3

        private const val SAVE_EVERY_MS = 30_000L
        private const val HASH_BUFFER = 1 shl 20
        private val PART = Regex("\\.\\d{3,}$")
        private const val UNREADABLE = "Illisible sur la carte. Nettoyez les contacts de la carte, rebranchez-la, puis appuyez sur « Analyser la carte »."
        private const val NOT_WRITTEN = "Le téléphone n'a pas réussi à l'écrire sur le SSD."
        private const val FAT32_LIMIT = 0xFFFF_FFFFL
        private const val TOO_BIG = "$NOT_WRITTEN Plus de 4 Go : le SSD doit être au format exFAT."
        private const val UNPLUGS = "Un support se débranche à chaque essai de ce fichier. Vérifiez le câble et le lecteur, puis appuyez sur « Analyser la carte »."
        private const val EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        private val COLLISION_SUFFIX = Regex("_[0-9]+")
    }
}
