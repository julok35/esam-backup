/* Comparaison des transferts terminés : vitesse moyenne par appareil, par réseau ou par matériel. */
package fr.julok.esamsauvegarde.core.journal

import fr.julok.esamsauvegarde.core.metrics.Phase

data class ComparisonLine(
    val label: String,
    val runs: Int,
    val bytes: Long,
    /** Octets par seconde, sur tout le temps réellement passé à transférer. */
    val averageSpeed: Double,
    val maxSpeed: Double,
)

/** En dessous, la mise en route pèse trop : la vitesse ne dit rien du matériel. */
private const val MIN_BYTES = 100_000_000L

/**
 * Regroupe les transferts dont [phase] a eu lieu, selon [labelOf]. Null : transfert laissé de côté. Du plus
 * rapide au plus lent. Un essai interrompu compte aussi : sa vitesse a bien été mesurée.
 */
fun compareRuns(runs: List<JournalSummary>, phase: Phase, labelOf: (JournalSummary) -> String?): List<ComparisonLine> =
    runs.mapNotNull { run ->
        val stats = run.phases.find { it.phase == phase && it.netBytes >= MIN_BYTES && it.activeMs > 0 } ?: return@mapNotNull null
        labelOf(run)?.let { it to stats }
    }.groupBy({ it.first }, { it.second }).map { (label, all) ->
        val bytes = all.sumOf { it.netBytes }
        ComparisonLine(label, all.size, bytes, bytes * 1000.0 / all.sumOf { it.activeMs }, all.maxOf { it.maxSpeed })
    }.sortedByDescending { it.averageSpeed }
