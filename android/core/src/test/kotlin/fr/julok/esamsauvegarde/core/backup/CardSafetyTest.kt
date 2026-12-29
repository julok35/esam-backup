package fr.julok.esamsauvegarde.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardSafetyTest {
    private val saved = CardSafety(complete = true, saved = 84)

    @Test
    fun `deux copies seulement si tout est sauvegarde et envoye`() {
        val both = saved.copy(toSend = 84, sent = 84)
        assertEquals(2, both.copies)
        assertEquals(
            "84 fichiers sauvegardés et vérifiés, 84 envoyés et vérifiés, 0 échec. " +
                "Deux copies vérifiées, SSD et Drive : la carte peut être formatée dans l'appareil.",
            both.message,
        )
        for (unsafe in listOf(
            saved, both.copy(sent = 83, sendFailed = 1), both.copy(older = 2), both.copy(complete = false),
            CardSafety(complete = true, saved = 0),
        )) {
            assertTrue(unsafe.toString(), unsafe.copies < 2)
            assertTrue(unsafe.advice, unsafe.advice.startsWith("Ne pas formater"))
        }
        assertEquals(1, saved.copies)
        assertEquals(0, both.copy(complete = false).copies)
    }
}
