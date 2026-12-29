package fr.julok.esamsauvegarde.core.naming

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentTest {
    @Test
    fun `la derniere saisie passe en tete sans doublon`() {
        assertEquals(listOf("Kévin", "Drone M30T"), withRecent(listOf("Drone M30T"), "Kévin"))
        assertEquals(listOf("drone m30t", "Kévin"), withRecent(listOf("Kévin", "Drone M30T"), " drone m30t "))
    }

    @Test
    fun `une saisie vide ne change rien`() {
        assertEquals(listOf("Kévin"), withRecent(listOf("Kévin"), " - "))
    }

    @Test
    fun `la liste reste courte`() {
        assertEquals(listOf("d", "a", "b"), withRecent(listOf("a", "b", "c"), "d", max = 3))
    }
}
