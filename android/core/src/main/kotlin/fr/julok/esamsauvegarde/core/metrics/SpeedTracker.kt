package fr.julok.esamsauvegarde.core.metrics

import java.util.concurrent.atomic.AtomicReference

/** Bilan d'une phase. */
data class PhaseStats(
    val phase: Phase,
    /** Dernier cumul annoncé. */
    val bytes: Long,
    /** Octets réellement gagnés pendant [activeMs] : sans ceux d'avant l'essai ni ceux envoyés deux fois. */
    val netBytes: Long,
    val activeMs: Long,
    /** Plus haute vitesse mesurée sur une seconde. */
    val maxSpeed: Double,
) {
    val averageSpeed: Double get() = if (activeMs > 0) netBytes * 1000.0 / activeMs else 0.0
}

/** Ce qu'on sait d'un essai repris, relu dans son journal. */
data class ResumePoint(
    /** Temps écoulé depuis le tout début de l'essai, interruption comprise. */
    val offsetMs: Long,
    val phases: List<PhaseStats>,
)

data class Progress(
    val phase: Phase,
    val bytesDone: Long,
    val bytesTotal: Long,
    val currentSpeed: Double,
    /** Bilan des phases déjà vues, sans l'attente. */
    val phases: List<PhaseStats>,
) {
    fun stats(phase: Phase): PhaseStats? = phases.find { it.phase == phase }
}

/**
 * Transforme la progression en mesures. [onProgress] peut être appelé par plusieurs fils à la fois :
 * il ne prend aucun verrou. Le calcul se fait dans [tick], appelé une fois par seconde.
 *
 * [clock] : horloge monotone en millisecondes.
 */
class SpeedTracker(
    private val clock: () -> Long,
    private val resume: ResumePoint? = null,
    private val smoothingMs: Long = 5000,
) : ProgressListener {

    /** Passage dans une phase. [id] augmente à chaque changement de phase. */
    private data class Segment(
        val id: Long,
        val phase: Phase,
        val startMs: Long,
        val firstBytes: Long,
        val lastBytes: Long,
        val total: Long,
        val endMs: Long? = null,
    )

    private class Ended(val segment: Segment, val previous: Ended?)

    /** Immuable, remplacé d'un bloc : aucun changement de phase n'est perdu entre deux mesures. */
    private class Pending(val current: Segment, val ended: Ended?)

    private class Accumulator(seed: PhaseStats?) {
        /** Null : aucune valeur reçue depuis l'ouverture ou la reprise. */
        var last: Long? = null
        var base: Long? = seed?.let { it.bytes - it.netBytes }
        var activeMs = seed?.activeMs ?: 0L
        var maxSpeed = seed?.maxSpeed ?: 0.0
        var total = 0L
        val seedBytes = seed?.bytes ?: 0L
        val seedNet = seed?.netBytes ?: 0L
    }

    private class Slice(val phase: Phase, val durationMs: Long, val gained: Long)

    private val origin = clock()
    private val pending = AtomicReference(Pending(Segment(0, Phase.WAITING, elapsedMs(), 0, 0, 0), null))

    private val lock = Any()
    private val accumulators = LinkedHashMap<Phase, Accumulator>().apply {
        resume?.phases?.forEach { put(it.phase, Accumulator(it)) }
    }
    private val recent = ArrayDeque<Slice>()
    private var lastTick = elapsedMs()
    private var processedId = -1L
    private var lastActivePhase: Phase? = null

    /** Temps depuis le début de l'essai. */
    fun elapsedMs(): Long = clock() - origin + (resume?.offsetMs ?: 0)

    override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) {
        val now = elapsedMs()
        val bytes = bytesDone.coerceAtLeast(0)
        pending.updateAndGet { old ->
            val current = old.current
            if (current.phase == phase) {
                Pending(current.copy(lastBytes = bytes, total = bytesTotal), old.ended)
            } else {
                Pending(
                    Segment(current.id + 1, phase, now, bytes, bytes, bytesTotal),
                    Ended(current.copy(endMs = now), old.ended),
                )
            }
        }
    }

    /** Produit une mesure, ou null si la précédente date de moins d'une seconde. */
    fun tick(device: DeviceState): Sample? = synchronized(lock) {
        val now = elapsedMs()
        if (now - lastTick < 1000) return null
        val slices = drain(now)
        // Une phase très brève n'a pas de vitesse fiable : la mesure décrit celle qui a duré le plus.
        val main = slices.groupBy { it.phase }.maxByOrNull { entry -> entry.value.sumOf { it.durationMs } } ?: return null
        Sample(
            elapsedMs = now,
            phase = main.key,
            phaseBytes = accumulators[main.key]?.last ?: pending.get().current.lastBytes,
            bytesPerSecond = speedOf(main.value),
            device = device,
        )
    }

    /** Prend en compte les derniers octets, sans produire de mesure sur une durée trop courte. */
    fun settle() {
        synchronized(lock) { drain(elapsedMs()) }
    }

    fun progress(): Progress = synchronized(lock) {
        val current = pending.get().current
        // Pendant une attente, on garde à l'écran l'avancement de la phase interrompue.
        val held = lastActivePhase?.takeIf { current.phase == Phase.WAITING && current.total <= 0 }?.let(accumulators::get)
        Progress(
            phase = current.phase,
            bytesDone = held?.last ?: current.lastBytes,
            bytesTotal = held?.total ?: current.total,
            currentSpeed = if (recent.sumOf { it.durationMs } >= MIN_SPEED_MS) speedOf(recent) else 0.0,
            phases = accumulators.map { (phase, acc) ->
                val last = acc.last
                PhaseStats(
                    phase = phase,
                    bytes = last ?: acc.seedBytes,
                    netBytes = if (last == null) acc.seedNet else (last - (acc.base ?: 0)).coerceAtLeast(0),
                    activeMs = acc.activeMs,
                    maxSpeed = acc.maxSpeed,
                )
            },
        )
    }

    /** Relève tout ce qui s'est passé depuis la dernière mesure. */
    private fun drain(now: Long): List<Slice> {
        val taken = pending.getAndUpdate { Pending(it.current, null) }
        val segments = generateSequence(taken.ended) { it.previous }.map { it.segment }.toMutableList()
        segments.reverse()
        segments += taken.current

        var cursor = lastTick
        val slices = segments.map { segment ->
            val end = (segment.endMs ?: now).coerceIn(cursor, maxOf(cursor, now))
            val slice = account(segment, end - cursor)
            cursor = end
            slice
        }
        lastTick = now
        for ((phase, group) in slices.groupBy { it.phase }) {
            if (phase != Phase.WAITING && group.sumOf { it.durationMs } >= MIN_SPEED_MS) {
                accumulators[phase]?.let { it.maxSpeed = maxOf(it.maxSpeed, speedOf(group)) }
            }
        }
        for (slice in slices) {
            if (recent.lastOrNull()?.phase != slice.phase) recent.clear()
            recent += slice
        }
        while (recent.size > 1 && recent.sumOf { it.durationMs } - recent.first().durationMs >= smoothingMs) recent.removeFirst()
        return slices
    }

    private fun account(segment: Segment, durationMs: Long): Slice {
        val isNew = segment.id > processedId
        processedId = segment.id
        if (segment.phase == Phase.WAITING) return Slice(Phase.WAITING, durationMs, 0)

        lastActivePhase = segment.phase
        val acc = accumulators.getOrPut(segment.phase) { Accumulator(null) }
        var last = acc.last ?: 0
        if (isNew) {
            // À la reprise d'un envoi, les octets déjà reçus par Drive ne comptent pas dans la vitesse.
            last = if (acc.last == null && resume != null) segment.firstBytes else minOf(last, segment.firstBytes)
        }
        val value = segment.lastBytes
        acc.base = minOf(acc.base ?: last, value)
        acc.last = value
        acc.total = segment.total
        acc.activeMs += durationMs
        return Slice(segment.phase, durationMs, (value - last).coerceAtLeast(0))
    }

    private fun speedOf(slices: Collection<Slice>): Double {
        val duration = slices.sumOf { it.durationMs }
        return if (duration > 0) slices.sumOf { it.gained } * 1000.0 / duration else 0.0
    }

    private companion object {
        /** En dessous, un seul tampon écrit d'un coup donnerait une vitesse absurde. */
        const val MIN_SPEED_MS = 500L
    }
}
