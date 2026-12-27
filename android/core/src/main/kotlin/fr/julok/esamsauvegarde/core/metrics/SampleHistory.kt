package fr.julok.esamsauvegarde.core.metrics

/**
 * Mesures gardées pour la courbe, en nombre borné quelle que soit la durée de l'essai.
 * Au-delà de [capacity], les mesures voisines sont regroupées ; le journal, lui, les garde toutes.
 *
 * Une mesure regroupée couvre le temps depuis la mesure précédente, avec la vitesse moyenne de cet
 * intervalle. On ne mélange ni les phases, ni les réseaux, ni un arrêt avec un transfert : une
 * coupure d'une seconde reste visible après 6 heures. Seul un essai haché en permanence oblige à
 * mélanger, et la vitesse affichée est alors la moyenne.
 */
class SampleHistory(private val capacity: Int = 600) {
    private val samples = ArrayList<Sample>()
    private var groupMs = 1000L

    init {
        require(capacity >= 8)
    }

    fun add(sample: Sample) {
        append(sample, mixed = false)
        while (samples.size > capacity) {
            groupMs *= 2
            regroup(mixed = false)
            if (samples.size > capacity * 3 / 4) regroup(mixed = true)
        }
    }

    fun toList(): List<Sample> = samples.toList()

    private fun regroup(mixed: Boolean) {
        val old = samples.toList()
        samples.clear()
        old.forEach { append(it, mixed) }
    }

    /** Complète le dernier groupe s'il reste assez court, sinon en ouvre un autre. */
    private fun append(sample: Sample, mixed: Boolean) {
        val last = samples.lastOrNull()
        val groupStart = if (samples.size > 1) samples[samples.size - 2].elapsedMs else 0
        if (last != null && sample.elapsedMs - groupStart <= groupMs && (mixed || sameKind(last, sample))) {
            samples[samples.lastIndex] =
                merge(last, last.elapsedMs - groupStart, sample, sample.elapsedMs - last.elapsedMs)
        } else {
            samples += sample
        }
    }

    private fun sameKind(a: Sample, b: Sample) =
        a.phase == b.phase && (a.bytesPerSecond > 0) == (b.bytesPerSecond > 0) && a.device.network == b.device.network

    private fun merge(a: Sample, aMs: Long, b: Sample, bMs: Long): Sample {
        val total = aMs + bMs
        val speed = if (total > 0) (a.bytesPerSecond * aMs + b.bytesPerSecond * bMs) / total else b.bytesPerSecond
        return b.copy(
            phase = if (b.phase == Phase.WAITING) a.phase else b.phase,
            bytesPerSecond = speed,
            // La chauffe la plus forte du groupe : c'est elle qu'on cherche.
            device = b.device.copy(
                thermalStatus = listOfNotNull(a.device.thermalStatus, b.device.thermalStatus).maxOrNull(),
            ),
        )
    }
}
