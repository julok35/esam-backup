package fr.julok.esamsauvegarde.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WithdrawnCopiesTest {
    @Test
    fun `une copie retiree interdit de nouveau de formater`() {
        val safe = CardSafety(complete = true, saved = 84, toSend = 84, sent = 84)
        assertEquals(2, safe.copies)
        val after = safe.withdrawn(1)
        assertEquals(1, after.copies)
        assertTrue(after.advice.startsWith("Ne pas formater"))
        assertEquals(0, safe.withdrawn(100).sent)
        assertEquals(1, safe.withdrawn(0, older = 1).copies)
        assertEquals(3, safe.copy(older = 3).withdrawn(0, older = 1).older)
    }

    @Test
    fun `les anciens fichiers retires comptent comme une seule copie`() {
        val older = setOf("a", "b")
        assertEquals(0, olderWithOneCopy(older, olderSafe = true, withdrawn = emptySet()))
        assertEquals(1, olderWithOneCopy(older, olderSafe = true, withdrawn = setOf("b", "z")))
        assertEquals(2, olderWithOneCopy(older, olderSafe = false, withdrawn = emptySet()))
        assertTrue(hasLostCopy(older, setOf("a")))
        assertFalse(hasLostCopy(older, setOf("z")))
    }
}
