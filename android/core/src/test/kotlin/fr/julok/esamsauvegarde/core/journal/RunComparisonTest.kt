package fr.julok.esamsauvegarde.core.journal

import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.PhaseStats
import org.junit.Assert.assertEquals
import org.junit.Test

class RunComparisonTest {
    private fun run(title: String, bytes: Long, seconds: Long, phase: Phase = Phase.COPY) = JournalSummary(
        "2026-12-27T14:30:00+01:00", "BACKUP", title, "VERIFIED", "", 0,
        listOf(PhaseStats(phase, bytes, bytes, seconds * 1000, 2.0 * bytes / seconds)),
    )

    @Test
    fun `moyenne sur le temps total, du plus rapide au plus lent`() {
        val lines = compareRuns(
            listOf(
                run("Drone", 1_000_000_000, 10), run("Drone", 1_000_000_000, 30), run("Kévin", 900_000_000, 10),
                run("Minuscule", 1000, 1), run("Envoi", 900_000_000, 1, Phase.UPLOAD), run("", 900_000_000, 10),
            ),
            Phase.COPY,
        ) { it.title.ifEmpty { null } }
        assertEquals(listOf("Kévin", "Drone"), lines.map { it.label })
        assertEquals(50_000_000.0, lines[1].averageSpeed, 1.0)
        assertEquals(2, lines[1].runs)
        assertEquals(200_000_000.0, lines[1].maxSpeed, 1.0)
    }
}
