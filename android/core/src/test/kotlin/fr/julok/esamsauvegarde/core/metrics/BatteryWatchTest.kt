package fr.julok.esamsauvegarde.core.metrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryWatchTest {
    private val watch = BatteryWatch()

    @Test
    fun `une alerte par palier, pas une par mesure`() {
        val alerts = (30 downTo 1).mapNotNull { percent -> watch.check(percent, false)?.let { percent } }
        assertEquals(listOf(20, 10), alerts)
    }

    @Test
    fun `directement sous le dernier palier, une seule alerte`() {
        assertTrue(watch.check(8, false)!!.contains("8 %"))
        assertNull(watch.check(8, false))
    }

    @Test
    fun `rien si le telephone se recharge ou si l'etat est inconnu`() {
        assertNull(watch.check(5, true))
        assertNull(watch.check(5, null))
        assertNull(watch.check(null, false))
        assertNull(watch.check(-1, false))
    }

    @Test
    fun `nouvelle alerte si l'alimentation revient puis repart`() {
        assertNotNull(watch.check(18, false))
        assertNull(watch.check(18, true))
        assertNotNull(watch.check(17, false))
    }
}
