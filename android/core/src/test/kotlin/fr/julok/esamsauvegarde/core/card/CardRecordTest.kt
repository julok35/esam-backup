package fr.julok.esamsauvegarde.core.card

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mêmes cas que tests/core/card.test.ts de l'appli web : statuts et santé. */
class CardRecordTest {
    private val at = "2026-10-18T16:00:00.000Z"
    private val fingerprint = cardFingerprint("DJI M30T", cardFiles(12))
    private val saved = createCardRecord(fingerprint, at, "Carte drone 1")
    private val archived = transitionCard(saved, CardAction.MarkArchived("2026-10-20T10:00:00.000Z", confirmed = true))
    private val free = transitionCard(archived, CardAction.MarkFree("2026-10-21T10:00:00.000Z"))

    private fun assertRefused(card: CardRecord, action: CardAction, refusal: CardRefusal) {
        val error = assertThrows(CardTransitionException::class.java) { transitionCard(card, action) }
        assertEquals(refusal, error.refusal)
        assertEquals(card.status, error.from)
        assertTrue(error.userMessage.length > 10)
    }

    @Test
    fun `parcours normal`() {
        assertEquals(
            CardRecord(fingerprint.id, fingerprint, "Carte drone 1", CardStatus.SAVED, at, pendingNewContent = false, lastImportAt = at),
            saved,
        )
        assertEquals(CardStatus.ARCHIVED, archived.status)
        assertEquals("2026-10-20T10:00:00.000Z", archived.archivedConfirmedAt)
        assertEquals("2026-10-20T10:00:00.000Z", archived.statusChangedAt)
        assertEquals(CardStatus.FREE, free.status)
        assertEquals("2026-10-21T10:00:00.000Z", free.statusChangedAt)
        assertEquals(CardStatus.SAVED, saved.status)
    }

    @Test
    fun `changements interdits`() {
        assertRefused(saved, CardAction.MarkArchived(at, confirmed = false), CardRefusal.CONFIRMATION_REQUIRED)
        assertRefused(saved, CardAction.MarkFree(at), CardRefusal.NOT_ARCHIVED)
        assertRefused(free, CardAction.MarkFree(at), CardRefusal.ALREADY_FREE)
        assertRefused(free, CardAction.MarkArchived(at, confirmed = true), CardRefusal.ALREADY_FREE)
    }

    @Test
    fun `archiver deux fois ne change rien`() {
        assertEquals(archived, transitionCard(archived, CardAction.MarkArchived("2026-12-01T00:00:00.000Z", confirmed = true)))
    }

    @Test
    fun `nouveau contenu sur une carte libre ou archivee`() {
        for (card in listOf(free, archived)) {
            val seen = transitionCard(card, CardAction.NewContentSeen("2026-11-01T08:00:00.000Z"))
            assertEquals(CardStatus.SAVED, seen.status)
            assertTrue(seen.pendingNewContent)
            assertEquals("2026-11-01T08:00:00.000Z", seen.statusChangedAt)
            assertEquals("Sauvegarde à terminer", displayStatus(seen).label)
            assertEquals("Ne pas formater", displayStatus(seen).advice)
            assertRefused(seen, CardAction.MarkArchived(at, confirmed = true), CardRefusal.PENDING_NEW_CONTENT)

            val done = transitionCard(seen, CardAction.ImportDone("2026-11-01T09:00:00.000Z", newFiles = 4))
            assertEquals(CardStatus.SAVED, done.status)
            assertFalse(done.pendingNewContent)
            assertEquals("2026-11-01T09:00:00.000Z", done.lastImportAt)
            assertEquals("Sauvegardée", displayStatus(done).label)
        }
    }

    @Test
    fun `sauvegarde sans rien de nouveau`() {
        val again = transitionCard(free, CardAction.ImportDone("2026-11-02T08:00:00.000Z", newFiles = 0))
        assertEquals(free.copy(lastImportAt = "2026-11-02T08:00:00.000Z"), again)
        assertEquals(CardStatus.SAVED, transitionCard(free, CardAction.ImportDone("2026-11-02T08:00:00.000Z", newFiles = 2)).status)
    }

    @Test
    fun `textes affiches`() {
        fun shown(card: CardRecord) = displayStatus(card).let { Triple(it.label, it.advice, it.canFormat) }
        assertEquals(Triple("Sauvegardée", "Ne pas formater", false), shown(saved))
        assertEquals(Triple("Archivée", "Ne pas formater", false), shown(archived))
        assertEquals(Triple("Libre", "Formatable", true), shown(free))
    }

    // Santé

    /** Sauvegarde à 100 Mo/s, sans erreur, par défaut. */
    private fun stats(bytes: Long = 10_000_000_000, durationMs: Long = 100_000, readErrors: Int = 0) =
        ImportStats(at, 100, bytes, durationMs, readErrors)

    private fun health(vararg history: ImportStats, thresholds: HealthThresholds = HealthThresholds()) =
        assessCardHealth(history.fold(createCardRecord(fingerprint, at), ::recordImportStats), thresholds)

    private val normal = stats()
    private val slow = stats(durationMs = 200_000)

    @Test
    fun `mediane`() {
        assertNull(median(emptyList()))
        assertEquals(2.0, median(listOf(3.0, 1.0, 2.0)))
        assertEquals(2.5, median(listOf(4.0, 1.0, 2.0, 3.0)))
    }

    @Test
    fun `historique borne`() {
        val card = createCardRecord(fingerprint, at)
        assertEquals(1, recordImportStats(card, normal).history.size)
        assertEquals(0, card.history.size)
        val full = (1..MAX_HISTORY + 5).fold(card) { c, i -> recordImportStats(c, normal.copy(files = i)) }
        assertEquals((6..MAX_HISTORY + 5).toList(), full.history.map { it.files })
    }

    @Test
    fun `carte saine`() {
        assertEquals(
            HealthAssessment(emptyList(), 6, 0, 100_000_000.0, 100_000_000.0),
            health(normal, normal, normal, normal, normal, normal),
        )
        assertFalse(health().isAlert)
    }

    @Test
    fun `erreurs de lecture en hausse`() {
        val rising = health(normal, stats(readErrors = 0), stats(readErrors = 2), stats(readErrors = 5))
        assertTrue(rising.isAlert)
        assertEquals(listOf(HealthReason.READ_ERRORS_RISING), rising.reasons)
        assertEquals(7, rising.totalReadErrors)
        assertFalse(health(stats(readErrors = 1), stats(readErrors = 3), stats(readErrors = 3)).isAlert)
        assertFalse(health(stats(readErrors = 1), stats(readErrors = 3)).isAlert)
    }

    @Test
    fun `chute de vitesse`() {
        val dropped = health(normal, normal, normal, slow, slow, slow)
        assertEquals(listOf(HealthReason.RATE_DROP), dropped.reasons)
        assertEquals(50_000_000.0, dropped.recentMedianRate)
        // Une seule sauvegarde lente sur trois : la médiane reste bonne.
        assertFalse(health(normal, normal, normal, slow, normal, normal).isAlert)
        assertFalse(health(normal, normal, normal, slow, slow, slow, thresholds = HealthThresholds(rateRatio = 0.4)).isAlert)
    }

    @Test
    fun `pas d'alerte de vitesse sans mesures suffisantes`() {
        assertFalse(health(normal, normal, slow, slow, slow).isAlert)
        val tiny = stats(bytes = 1_000_000, durationMs = 1_000_000)
        assertFalse(health(normal, normal, normal, tiny, tiny, tiny).isAlert)
        assertEquals(listOf(HealthReason.RATE_DROP), health(normal, normal, normal, stats(durationMs = 0), slow, slow).reasons)
    }

    @Test
    fun `deux alertes ensemble`() {
        val both = health(
            normal, normal, normal,
            stats(durationMs = 300_000, readErrors = 1), stats(durationMs = 300_000, readErrors = 2), stats(durationMs = 300_000, readErrors = 3),
        )
        assertEquals(listOf(HealthReason.READ_ERRORS_RISING, HealthReason.RATE_DROP), both.reasons)
    }
}
