package fr.julok.esamsauvegarde.core.journal

import fr.julok.esamsauvegarde.core.metrics.DeviceState
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.PhaseStats
import fr.julok.esamsauvegarde.core.metrics.Sample
import fr.julok.esamsauvegarde.core.metrics.phaseLabel
import fr.julok.esamsauvegarde.core.metrics.thermalLabel
import java.io.File
import java.io.Writer
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Noms d'événements partagés entre l'écriture et la lecture. */
object JournalEvents {
    const val START = "start"
    const val RESUME = "resume"
    const val SAMPLE = "sample"
    const val END = "end"
    const val CARD = "card"
}

data class JournalLine(val time: String, val elapsedMs: Long, val event: String, val data: JsonObject)

/** Ce que l'écran affiche d'un journal. */
data class JournalSummary(
    /** Horodatage ISO de la première ligne. */
    val startedAt: String?,
    val kind: String?,
    val title: String,
    /** Issue écrite à la fin de l'essai. Null : pas de fin, donc essai interrompu ou en cours. */
    val outcome: String?,
    val message: String,
    val lastElapsedMs: Long,
    val phases: List<PhaseStats>,
    /** Réseaux utilisés pendant l'envoi, dans l'ordre. Vide pour une copie. */
    val networks: Set<String> = emptySet(),
    /** Matériel USB branché au départ, tel qu'il se nomme lui-même. */
    val hardware: String? = null,
    /** Appareil d'où vient la carte, saisi par Julok. */
    val source: String? = null,
)

/** Contenu d'une mesure dans le journal. L'inverse est [sampleOf]. */
fun sampleData(sample: Sample, thermalHeadroom: Float? = null): Map<String, Any?> = linkedMapOf(
    "phase" to sample.phase.name,
    "bytes" to sample.phaseBytes,
    "speed" to sample.bytesPerSecond.toLong(),
    "thermal" to sample.device.thermalStatus,
    "headroom" to thermalHeadroom,
    "network" to sample.device.network,
    "screenOn" to sample.device.screenOn,
    "charging" to sample.device.charging,
    "battery" to sample.device.battery,
)

/** Contenu du bilan d'une phase dans l'événement de fin. */
fun phaseStatsData(stats: PhaseStats): Map<String, Any?> = linkedMapOf(
    "phase" to stats.phase.name,
    "bytes" to stats.bytes,
    "netBytes" to stats.netBytes,
    "activeMs" to stats.activeMs,
    "average" to stats.averageSpeed.toLong(),
    "max" to stats.maxSpeed.toLong(),
)

object JournalReader {
    /** Lit les lignes valides une à une. Une ligne coupée ou illisible est ignorée. */
    fun forEachLine(file: File, action: (JournalLine) -> Unit) {
        file.useLines { lines -> lines.mapNotNull(::parse).forEach(action) }
    }

    fun parse(line: String): JournalLine? {
        if (line.isBlank()) return null
        val json = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return null
        return JournalLine(
            time = json.text("t") ?: return null,
            elapsedMs = json.primitive("ms")?.longOrNull ?: return null,
            event = json.text("event") ?: return null,
            data = json["data"] as? JsonObject ?: JsonObject(emptyMap()),
        )
    }

    /** [onSample] reçoit au passage toutes les mesures, pour ne lire le fichier qu'une fois. */
    fun summarize(file: File, onSample: (Sample) -> Unit = {}): JournalSummary {
        var startedAt: String? = null
        var kind: String? = null
        var title = ""
        var outcome: String? = null
        var message = ""
        var lastMs = 0L
        var previousSampleMs = 0L
        var hardware: String? = null
        var source: String? = null
        val networks = LinkedHashSet<String>()
        val phases = LinkedHashMap<Phase, PhaseStats>()

        forEachLine(file) { line ->
            if (startedAt == null) startedAt = line.time
            lastMs = maxOf(lastMs, line.elapsedMs)
            when (line.event) {
                JournalEvents.START, JournalEvents.RESUME -> {
                    kind = line.data.text("kind") ?: kind
                    title = line.data.text("title") ?: title
                    hardware = line.data.text("usb") ?: hardware
                    // Un essai repris n'est plus terminé, quelle qu'ait été sa fin précédente.
                    outcome = null
                    message = ""
                    previousSampleMs = line.elapsedMs
                }
                JournalEvents.CARD -> source = line.data.text("source") ?: source
                JournalEvents.SAMPLE -> sampleOf(line)?.let { sample ->
                    addSample(phases, sample, (line.elapsedMs - previousSampleMs).coerceAtLeast(0))
                    previousSampleMs = line.elapsedMs
                    if (sample.phase == Phase.UPLOAD && sample.bytesPerSecond > 0) sample.device.network?.let(networks::add)
                    onSample(sample)
                }
                JournalEvents.END -> {
                    outcome = line.data.text("outcome")
                    message = line.data.text("message") ?: ""
                    // Le bilan de fin est exact ; celui tiré des mesures ignore la dernière seconde.
                    (line.data["phases"] as? JsonArray)?.mapNotNull(::statsOf)?.forEach { phases[it.phase] = it }
                }
            }
        }
        return JournalSummary(startedAt, kind, title, outcome, message, lastMs, phases.values.toList(), networks, hardware, source)
    }

    fun sampleOf(line: JournalLine): Sample? {
        if (line.event != JournalEvents.SAMPLE) return null
        val data = line.data
        return Sample(
            elapsedMs = line.elapsedMs,
            phase = data.phase() ?: return null,
            phaseBytes = data.primitive("bytes")?.longOrNull ?: return null,
            bytesPerSecond = data.primitive("speed")?.doubleOrNull ?: return null,
            device = DeviceState(
                thermalStatus = data.primitive("thermal")?.intOrNull,
                network = data.text("network"),
                screenOn = data.primitive("screenOn")?.booleanOrNull,
                charging = data.primitive("charging")?.booleanOrNull,
                battery = data.primitive("battery")?.intOrNull,
            ),
        )
    }

    /** Recopie les lignes valides : un journal en cours ou coupé donne un fichier exploitable. */
    fun exportJsonLines(file: File, output: Writer) {
        file.useLines { lines ->
            lines.filter { parse(it) != null }.forEach { output.append(it).append('\n') }
        }
    }

    /** Tableau des mesures pour un tableur français : point-virgule et virgule décimale. */
    fun exportCsv(file: File, output: Writer) {
        // Marque d'encodage : sans elle, Excel abîme les accents.
        output.append('\uFEFF')
        output.append("Date et heure;Temps (s);Phase;Volume (Mo);Vitesse (Mo/s);État thermique;Réseau;Écran;Alimentation;Batterie (%)\r\n")
        forEachLine(file) { line ->
            val sample = sampleOf(line) ?: return@forEachLine
            val cells = listOf(
                line.time.take(19).replace('T', ' '),
                decimal(sample.elapsedMs, 1000, 1),
                phaseLabel(sample.phase),
                decimal(sample.phaseBytes, 1_000_000, 1),
                decimal(sample.bytesPerSecond.toLong(), 1_000_000, 2),
                thermalLabel(sample.device.thermalStatus),
                sample.device.network ?: "Aucun",
                when (sample.device.screenOn) { true -> "Allumé"; false -> "Éteint"; null -> "Inconnu" },
                when (sample.device.charging) { true -> "En charge"; false -> "Sur batterie"; null -> "Inconnu" },
                sample.device.battery?.toString() ?: "Inconnu",
            )
            cells.joinTo(output, ";", postfix = "\r\n") { it.replace(';', ',') }
        }
    }

    private fun decimal(value: Long, divisor: Long, decimals: Int): String =
        BigDecimal(value).divide(BigDecimal(divisor), decimals, RoundingMode.HALF_UP).toPlainString().replace('.', ',')

    private fun addSample(phases: MutableMap<Phase, PhaseStats>, sample: Sample, durationMs: Long) {
        if (sample.phase == Phase.WAITING) return
        val old = phases[sample.phase]
        val gained = (sample.bytesPerSecond * durationMs / 1000).toLong()
        val oldBase = old?.let { it.bytes - it.netBytes } ?: (sample.phaseBytes - gained).coerceAtLeast(0)
        phases[sample.phase] = PhaseStats(
            phase = sample.phase,
            bytes = sample.phaseBytes,
            netBytes = sample.phaseBytes - minOf(oldBase, sample.phaseBytes),
            activeMs = (old?.activeMs ?: 0) + durationMs,
            maxSpeed = maxOf(old?.maxSpeed ?: 0.0, sample.bytesPerSecond),
        )
    }

    private fun statsOf(element: JsonElement): PhaseStats? {
        val data = element as? JsonObject ?: return null
        return PhaseStats(
            phase = data.phase() ?: return null,
            bytes = data.primitive("bytes")?.longOrNull ?: return null,
            netBytes = data.primitive("netBytes")?.longOrNull ?: return null,
            activeMs = data.primitive("activeMs")?.longOrNull ?: return null,
            maxSpeed = data.primitive("max")?.doubleOrNull ?: return null,
        )
    }

    private fun JsonObject.primitive(key: String): JsonPrimitive? = this[key] as? JsonPrimitive

    private fun JsonObject.text(key: String): String? = primitive(key)?.contentOrNull

    private fun JsonObject.phase(): Phase? = text("phase")?.let { name -> Phase.entries.find { it.name == name } }
}
