package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardAction
import fr.julok.esamsauvegarde.core.card.ImportStats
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
import fr.julok.esamsauvegarde.core.index.storedPaths
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.ProgressListener
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.percentDone
import fr.julok.esamsauvegarde.core.naming.nameKey
import fr.julok.esamsauvegarde.core.naming.resolveFileNameCollision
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
) {
    /** Tout ce qui est en sécurité sur le SSD. */
    val saved: List<IndexEntry> get() = copied + alreadySaved
    val incompleteFlights: List<String> get() = Flights.incomplete(failed.map { it.name } + unproven + left)

    val message: String
        get() = when (status) {
            BackupStatus.CARD_LOST -> "Carte débranchée. Rebranchez-la : la sauvegarde reprendra toute seule."
            BackupStatus.SSD_LOST -> "SSD débranché. Rebranchez-le : la sauvegarde reprendra toute seule."
            BackupStatus.NO_SPACE -> "Le SSD est plein. Branchez-en un autre ou faites de la place, puis relancez. $summary"
            BackupStatus.CANCELLED -> "Sauvegarde arrêtée. Relancez-la pour copier la suite. $summary"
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
                "${count(it, "copié à contrôler", "copiés à contrôler")} : débranchez et rebranchez le SSD, puis relancez."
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
) {
    private val engine = CopyEngine(settings)
    private val indexes = IndexStore(ssd)
    private val folderPath = target.path.joinToString("/")

    private var index = MediaIndex()
    private val copied = mutableListOf<IndexEntry>()
    private val alreadySaved = mutableListOf<IndexEntry>()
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

    private class Stop(val status: BackupStatus) : Exception()

    /** Lève StorageException seulement si la carte ou le SSD ne répond pas dès le départ. */
    fun run(prepared: PreparedBackup): BackupReport {
        val startMs = now()
        index = prepared.index
        cardId = prepared.known?.id ?: prepared.fingerprint.id
        fileCount = prepared.scan.files.size
        lastSave = startMs
        val unsorted = mutableListOf<ScannedFile>()
        prepared.plan.files.zip(prepared.scan.files).forEach { (planned, file) ->
            val match = planned.match
            if (planned.decision != PlanDecision.SKIP_QUICK || match == null) unsorted += file
            else if (match.importedAt >= operationStart && match.path.startsWith("$folderPath/")) copied += match
            else alreadySaved += match
        }
        val todo = inOrder(unsorted)
        filesLeft = todo.size
        bytesLeft = todo.sumOf { it.candidate.size }
        val present = copied + alreadySaved
        if (present.isNotEmpty()) listener.onSaved(order.sort(present, { it.name }, { it.mtime }))
        // Tout le volume de l'opération, pour un pourcentage qui ne repart pas de zéro à la reprise.
        val before = copied.sumOf { it.size }
        bytesTotal = before + bytesLeft
        bytesCopied = before
        bytesVerified = before
        listener.log("backup_plan", mapOf("files" to fileCount, "todo" to todo.size, "bytes" to bytesTotal, "unreadable" to prepared.scan.unreadable.size))

        var stopped: BackupStatus? = null
        if (todo.isNotEmpty()) {
            try {
                ssd.cleanLeftovers()
                val folder = ssd.folder(target.path)
                ssd.list(target.path).forEach { reserve(it.name, it) }
                process(todo) {
                    save(it, folder)
                    filesLeft--
                    bytesLeft -= it.candidate.size
                    publish(it.candidate, CopyStage.DONE)
                }
                // Second passage : un contact qui bouge ou une relecture ratée passent souvent mieux ensuite.
                val again = inOrder(prepared.scan.files.filter { it.candidate.relativePath in failed })
                if (again.isNotEmpty()) listener.log("backup_last_pass", mapOf("files" to again.size))
                process(again) { file ->
                    val before = failed.remove(file.candidate.relativePath)
                    try {
                        save(file, folder)
                    } catch (stop: Stop) {
                        if (before != null) failed[before.path] = before
                        throw stop
                    }
                }
            } catch (stop: Stop) {
                stopped = stop.status
            } catch (e: StorageException) {
                stopped = lostSupport() ?: throw e
            }
        }
        return close(prepared, todo.map { it.candidate.name }, stopped, startMs)
    }

    private fun inOrder(files: List<ScannedFile>) = ArrayDeque(order.sort(files, { it.candidate.name }, { it.candidate.mtime }))

    /** Un fichier n'est retiré de [files] qu'une fois traité : le reste est « non traité ». */
    private fun process(files: ArrayDeque<ScannedFile>, action: (ScannedFile) -> Unit) {
        while (files.isNotEmpty()) {
            if (cancel.isCancelled) throw Stop(BackupStatus.CANCELLED)
            action(files.first())
            files.removeFirst()
            if (now() - lastSave >= SAVE_EVERY_MS) saveIndex()
        }
    }

    private fun save(file: ScannedFile, folder: AppendOnlyFolder) {
        val candidate = file.candidate
        val source = card.file(file.entry)
        publish(candidate, CopyStage.COPYING)
        val startCopied = bytesCopied
        val startVerified = bytesVerified
        try {
            // Même taille qu'un contenu connu, ou même nom et même taille sur place : l'empreinte
            // tranche avant toute écriture. Rare, donc sans effet sur la vitesse.
            val twin = names[nameKey(candidate.name)]?.takeIf { it.size == candidate.size && candidate.size > 0 }
            if (twin != null || (candidate.size > 0 && index.entries.any { it.size == candidate.size })) {
                val sha256 = source.open().use(::hash)
                val decision = decideAfterHash(index, candidate.name, sha256, emptyList())
                if (decision is HashDecision.Duplicate) {
                    alreadySaved += decision.existing
                    listener.onSaved(listOf(decision.existing))
                    return
                }
                // Copie terminée juste avant une coupure, que l'index ne connaît pas encore.
                val proven = twin?.let { sameOnSsd(it, sha256) }
                if (proven == false) {
                    listener.log("backup_adopt_unproven")
                    unproven += candidate.name
                    return
                }
                if (proven == true) {
                    listener.log("backup_adopted")
                    val entry = entry(candidate.name, candidate.size, candidate.mtime, twin.name, sha256)
                    index = addEntry(index, entry)
                    alreadySaved += entry
                    listener.onSaved(listOf(entry))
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

    private fun copy(
        file: ScannedFile,
        source: ReadableFile,
        folder: AppendOnlyFolder,
        startCopied: Long,
        startVerified: Long,
    ) {
        val candidate = file.candidate
        val name = resolveFileNameCollision(candidate.name, names.values.mapNotNull { it?.name } + partOwners())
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
                val entry = entry(candidate.name, candidate.size, candidate.mtime, result.finalName, result.sha256)
                index = addEntry(index, entry)
                copied += entry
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
                fail(file, result.failure.problem, reason(result.failure))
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

    private fun reason(failure: CopyFailure) = when {
        failure.reason == FailureReason.HASH_MISMATCH -> "La copie n'était pas identique à l'original : elle a été écartée."
        failure.side == StorageSide.SOURCE -> UNREADABLE
        else -> NOT_WRITTEN
    }

    private fun close(prepared: PreparedBackup, left: List<String>, stopped: BackupStatus?, startMs: Long): BackupReport {
        var status = stopped
        if (status == null || status == BackupStatus.CANCELLED || status == BackupStatus.CARD_LOST || status == BackupStatus.NO_SPACE) {
            try {
                dropLost(prepared)
                if (copied.isNotEmpty() || alreadySaved.isNotEmpty()) indexes.save(index)
            } catch (e: StorageException) {
                listener.log("backup_index_failed", mapOf("problem" to e.problem.name))
                if (!ssd.isReachable()) status = BackupStatus.SSD_LOST
                else warnings += "Le SSD n'a pas pu noter ce qui vient d'être copié : à la prochaine sauvegarde, ces fichiers seront relus."
            }
        }
        val complete = failed.isEmpty() && unproven.isEmpty() && left.isEmpty() && prepared.scan.unreadable.isEmpty()
        val report = BackupReport(
            status ?: if (complete) BackupStatus.COMPLETE else BackupStatus.INCOMPLETE,
            copied, alreadySaved, failed.values.toList(), unproven, prepared.scan.unreadable, left, listOfNotNull(prepared.warning) + warnings,
        )
        if (report.status == BackupStatus.COMPLETE) rememberCard(prepared, startMs)
        listener.log(
            "backup_end",
            mapOf(
                "status" to report.status.name, "copied" to copied.size, "already" to alreadySaved.size, "failed" to failed.size,
                "unproven" to unproven.size, "left" to left.size,
            ),
        )
        return report
    }

    /** Contrôle final : ce qui a été copié est bien listé sur le SSD, à la bonne taille. */
    private fun dropLost(prepared: PreparedBackup) {
        val sizes = ssd.list(target.path).associate { "$folderPath/${it.name}" to it.size }
        val lost = copied.filter { entry -> storedPaths(entry).sumOf { sizes[it] ?: 0 } != entry.size }
        if (lost.isEmpty()) return
        listener.log("backup_lost", mapOf("files" to lost.size))
        copied -= lost.toSet()
        index = MediaIndex(index.entries - lost.toSet())
        for (entry in lost) {
            val path = prepared.scan.files.firstOrNull { it.candidate.name == entry.name }?.candidate?.relativePath ?: entry.name
            failed[path] = FailedFile(entry.name, path, "Introuvable sur le SSD au contrôle final.")
        }
    }

    /** Une fiche de carte non écrite ne remet pas la sauvegarde en cause. */
    private fun rememberCard(prepared: PreparedBackup, startMs: Long) = try {
        val at = isoInstant(now())
        val card = prepared.known?.copy(fingerprint = prepared.fingerprint) ?: createCardRecord(prepared.fingerprint, at)
        val done = transitionCard(card.copy(label = target.source), CardAction.ImportDone(at, copied.size))
        val stats = ImportStats(at, copied.size, copied.sumOf { it.size }, now() - startMs, prepared.scan.unreadable.size)
        CardBook(ssd).save(recordImportStats(done, stats))
    } catch (e: StorageException) {
        listener.log("backup_card_failed", mapOf("problem" to e.problem.name))
    }

    private fun saveIndex() {
        try {
            indexes.save(index)
        } catch (e: StorageException) {
            // Retenté à la fin. Un SSD absent se verra au fichier suivant.
            listener.log("backup_index_failed", mapOf("problem" to e.problem.name))
        }
        lastSave = now()
    }

    private fun entry(name: String, size: Long, mtime: Long, storedName: String, sha256: String) = IndexEntry(
        sha256, size, name, mtime, "$folderPath/$storedName", target.source, target.intervention, isoInstant(now()), cardId,
    )

    private fun reserve(name: String, entry: StoredEntry?) {
        names[nameKey(name)] = entry
    }

    /** « DJI_0001.MP4.001 » occupe aussi le nom « DJI_0001.MP4 ». */
    private fun partOwners() = names.values.mapNotNull { it?.name }.filter { PART.containsMatchIn(it) }.map { it.replace(PART, "") }

    /**
     * Null si le contenu diffère. Sinon, vrai seulement si la relecture vient bien du SSD : juste après
     * une copie, elle peut encore venir de la mémoire du téléphone.
     */
    private fun sameOnSsd(twin: StoredEntry, sha256: String): Boolean? = ssd.reread(target.path + twin.name).use {
        if (hash(it) == sha256) ReadProof.isFromDevice(it.size, it.bytesFromDevice()) else null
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

    private companion object {
        const val SAVE_EVERY_MS = 30_000L
        const val HASH_BUFFER = 1 shl 20
        val PART = Regex("\\.\\d{3,}$")
        const val UNREADABLE = "Illisible sur la carte. Nettoyez les contacts de la carte, puis relancez."
        const val NOT_WRITTEN = "Le téléphone n'a pas réussi à l'écrire sur le SSD."
    }
}
