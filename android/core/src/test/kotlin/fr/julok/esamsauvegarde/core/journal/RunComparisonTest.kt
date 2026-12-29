package fr.julok.esamsauvegarde.core.journal

import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.PhaseStats
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class RunComparisonTest {
    private fun run(title: String, bytes: Long, seconds: Long, phase: Phase = Phase.COPY) = JournalSummary(
        "2026-12-27T14:30:00+01:00", "BACKUP", title, "VERIFIED", "", 0,
        listOf(PhaseStats(phase, bytes, bytes, seconds * 1000, 2.0 * bytes / seconds)),
    )

    @Test
    fun `reseaux et materiel lus dans le journal`() {
        val file = File.createTempFile("journal", ".jsonl")
        try {
            file.writeText(
                listOf(
                    """{"t":"2026-12-29T10:00:00+01:00","ms":0,"event":"start","data":{"kind":"QUEUE","title":"Envoi","usb":"Lecteur X"}}""",
                    """{"t":"2026-12-29T10:00:01+01:00","ms":1000,"event":"sample","data":{"phase":"UPLOAD","bytes":5,"speed":5,"network":"Wi-Fi"}}""",
                    """{"t":"2026-12-29T10:00:02+01:00","ms":2000,"event":"sample","data":{"phase":"UPLOAD","bytes":5,"speed":0,"network":"Autre"}}""",
                    """{"t":"2026-12-29T10:00:03+01:00","ms":3000,"event":"sample","data":{"phase":"UPLOAD","bytes":9,"speed":4,"network":"Données mobiles"}}""",
                ).joinToString("\n"),
            )
            val summary = JournalReader.summarize(file)
            assertEquals(setOf("Wi-Fi", "Données mobiles"), summary.networks)
            assertEquals("Lecteur X", summary.hardware)
        } finally {
            file.delete()
        }
    }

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
