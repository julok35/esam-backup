// Temps restant d'après la vitesse récente, et phrases relues hors de leur contexte.
package fr.julok.esamsauvegarde

import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.metrics.DeviceState
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.PhaseStats
import fr.julok.esamsauvegarde.core.metrics.Sample
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.run.progressText
import fr.julok.esamsauvegarde.run.recentSpeed
import fr.julok.esamsauvegarde.run.remaining
import fr.julok.esamsauvegarde.run.timeLeft
import fr.julok.esamsauvegarde.run.withoutFormatPermission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemainingTimeTest {
    private val copy = setOf(Phase.COPY, Phase.VERIFY)

    private fun samples(vararg parts: Triple<Phase, Int, Double>): List<Sample> {
        var at = 0L
        return parts.flatMap { (phase, seconds, speed) -> List(seconds) { at += 1_000; Sample(at, phase, 0, speed, DeviceState()) } }
    }

    private fun state(samples: List<Sample>, phase: Phase = Phase.COPY) = RunState(
        "x", RunKind.BACKUP, "x", phase, samples = samples, overall = Overall(0, 6_000_000_000, "", ""),
        phases = listOf(PhaseStats(Phase.COPY, 1, 200_000_000_000, 1_000_000, 0.0)),
    )

    @Test
    fun `ralentissement, seules les dernieres minutes comptent`() {
        val slowed = samples(Triple(Phase.COPY, 600, 200e6), Triple(Phase.COPY, 180, 20e6))
        assertEquals(20e6, recentSpeed(slowed, copy)!!, 1.0)
        assertEquals(300_000L, state(slowed).remaining)
    }

    @Test
    fun `notification et en-tete de la file, meme duree que l'ecran`() {
        val slowed = state(samples(Triple(Phase.COPY, 600, 200e6), Triple(Phase.COPY, 180, 20e6)))
        // La moyenne depuis le départ donnerait 30 s : deux durées différentes s'affichaient côte à côte.
        assertEquals(slowed.remaining, slowed.timeLeft)
        assertTrue(progressText(slowed), progressText(slowed).startsWith("Reste 5 min"))
    }

    @Test
    fun `copie et relecture melangees, attente exclue`() {
        val mixed = samples(Triple(Phase.COPY, 60, 100e6), Triple(Phase.WAITING, 900, 0.0), Triple(Phase.VERIFY, 60, 300e6), Triple(Phase.HASH, 60, 500e6))
        // Le calcul d'empreinte prend du temps sans faire avancer le total.
        assertEquals(24e9 / 180, recentSpeed(mixed, copy)!!, 1.0)
    }

    @Test
    fun `tout debut, puis pause`() {
        val start = samples(Triple(Phase.COPY, 5, 10e6))
        assertNull(recentSpeed(start, copy))
        assertEquals(30_000L, state(start).remaining)
        assertNull(state(start, Phase.WAITING).remaining)
        assertNull(state(start).copy(needsAction = true).remaining)
    }

    @Test
    fun `phrase d'autorisation relue plus tard, elle n'autorise plus rien`() {
        val text = withoutFormatPermission(CardSafety(complete = true, saved = 2, toSend = 2, sent = 2).message)
        assertFalse(text, "peut être formatée" in text)
        assertTrue(text, text.startsWith("2 fichiers sauvegardés et vérifiés") && "Rebranchez la carte" in text)
        val refusal = CardSafety(complete = true, saved = 2).advice
        assertEquals(refusal, withoutFormatPermission(refusal))
    }
}
