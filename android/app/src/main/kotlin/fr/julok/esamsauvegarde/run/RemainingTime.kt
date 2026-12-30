// Temps restant d'un travail, d'après sa vitesse des dernières minutes : la moyenne depuis le départ réagit trop tard.
package fr.julok.esamsauvegarde.run

import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.Sample
import fr.julok.esamsauvegarde.core.metrics.overallSpeed
import fr.julok.esamsauvegarde.core.metrics.remainingMs

/** Null quand rien n'avance ou qu'aucune vitesse n'est connue. */
internal val RunState.remaining: Long?
    get() {
        if (outcome != null || phase == Phase.WAITING || needsAction) return null
        val total = overall ?: return remainingMs(bytesDone, bytesTotal, currentSpeed)
        val counted = if (kind.mainPhase == Phase.COPY) setOf(Phase.COPY, Phase.VERIFY) else setOf(Phase.UPLOAD)
        return remainingMs(total.bytesDone, total.bytesTotal, recentSpeed(samples, counted) ?: overallSpeed(phases, counted))
    }

/**
 * Octets utiles des phases [counted] sur les dernières minutes de travail, attentes exclues. Null au tout début.
 * La durée couvre plusieurs fichiers : la copie et la relecture n'ont pas la même vitesse.
 */
internal fun recentSpeed(samples: List<Sample>, counted: Set<Phase>): Double? {
    var active = 0L
    var bytes = 0.0
    for (i in samples.indices.reversed()) {
        val sample = samples[i]
        if (sample.phase == Phase.WAITING) continue
        val duration = sample.elapsedMs - (samples.getOrNull(i - 1)?.elapsedMs ?: 0)
        active += duration
        if (sample.phase in counted) bytes += sample.bytesPerSecond * duration
        if (active >= WINDOW_MS) break
    }
    return if (active >= ENOUGH_MS) bytes / active else null
}

private const val WINDOW_MS = 180_000L
private const val ENOUGH_MS = 10_000L
