package fr.julok.esamsauvegarde.run

import android.content.Context
import fr.julok.esamsauvegarde.core.journal.JournalReader
import fr.julok.esamsauvegarde.core.journal.JournalSummary
import fr.julok.esamsauvegarde.core.metrics.DeviceState
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.ResumePoint
import fr.julok.esamsauvegarde.core.metrics.Sample
import fr.julok.esamsauvegarde.core.metrics.SampleHistory
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** Journal tel qu'il apparaît dans la liste. */
class JournalEntry(val runId: String, val summary: JournalSummary)

/** Journaux des essais, dans l'espace privé de l'appli. Aucune suppression. */
class JournalStore(context: Context) {
    private val directory = File(context.filesDir, "journaux")
    private val exportDirectory = File(context.cacheDir, "export")

    fun isValidId(runId: String) = ID.matches(runId)

    fun file(runId: String) = File(directory, "$runId.jsonl")

    /** Réserve un nom de journal neuf, lisible une fois exporté. */
    fun newId(kind: RunKind): String {
        val name = when (kind) {
            RunKind.COPY -> "ssd"
            RunKind.UPLOAD -> "drive"
            RunKind.QUEUE -> "envoi"
            RunKind.BACKUP -> "sauvegarde"
        }
        val base = "essai-$name-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HH'h'mm-ss"))
        var id = base
        var suffix = 2
        try {
            directory.mkdirs()
            while (!file(id).createNewFile()) id = "${base}-${suffix++}"
        } catch (_: IOException) {
            // Stockage plein : l'essai a lieu quand même, sans journal.
        }
        return id
    }

    /** Relit l'essai [runId] pour le poursuivre, ou null si son journal n'existe pas ou est vide. */
    fun resume(runId: String, history: SampleHistory): ResumePoint? {
        if (!isValidId(runId)) return null
        val summary = runCatching { JournalReader.summarize(file(runId), history::add) }.getOrNull() ?: return null
        val startedAt = summary.startedAt ?: return null
        // L'interruption compte dans le temps de l'essai, même si l'horloge a été changée entre-temps.
        val sinceStart = runCatching {
            Duration.between(OffsetDateTime.parse(startedAt), OffsetDateTime.now()).toMillis()
        }.getOrDefault(0)
        val offset = maxOf(summary.lastElapsedMs, sinceStart)
        if (offset > summary.lastElapsedMs) {
            // Rien n'a été transféré entre les deux : la courbe doit le montrer.
            history.add(Sample(offset, Phase.WAITING, 0, 0.0, DeviceState(network = "Inconnu")))
        }
        return ResumePoint(offset, summary.phases)
    }

    /** Du plus récent au plus ancien. À appeler hors du fil de l'écran. */
    fun list(): List<JournalEntry> = directory.listFiles().orEmpty()
        .filter { it.extension == "jsonl" }
        .mapNotNull { file -> runCatching { JournalEntry(file.nameWithoutExtension, summarize(file)) }.getOrNull() }
        .sortedByDescending { it.summary.startedAt.orEmpty() }

    /** Courbe d'un travail passé. À appeler hors du fil de l'écran. */
    fun samples(runId: String): List<Sample> {
        if (!isValidId(runId)) return emptyList()
        val history = SampleHistory()
        return runCatching { JournalReader.summarize(file(runId), history::add) }.fold({ history.toList() }, { emptyList() })
    }

    /** Prépare les deux fichiers à partager, dans le seul dossier ouvert aux autres applis. */
    fun prepareExport(runId: String): List<File> {
        require(isValidId(runId))
        if (!exportDirectory.isDirectory && !exportDirectory.mkdirs()) throw IOException("Dossier d'export impossible à créer")
        val source = file(runId)
        val full = File(exportDirectory, "$runId.jsonl")
        full.bufferedWriter().use { JournalReader.exportJsonLines(source, it) }
        val table = File(exportDirectory, "$runId.csv")
        table.bufferedWriter().use { JournalReader.exportCsv(source, it) }
        return listOf(full, table)
    }

    /** Un essai de plusieurs heures pèse quelques Mo : relu seulement s'il a changé. */
    private fun summarize(file: File): JournalSummary {
        val size = file.length()
        synchronized(cache) { cache[file.name] }?.takeIf { it.first == size }?.let { return it.second }
        return JournalReader.summarize(file).also { synchronized(cache) { cache[file.name] = size to it } }
    }

    private companion object {
        val ID = Regex("[A-Za-z0-9_-]{1,64}")
        val cache = HashMap<String, Pair<Long, JournalSummary>>()
    }
}
