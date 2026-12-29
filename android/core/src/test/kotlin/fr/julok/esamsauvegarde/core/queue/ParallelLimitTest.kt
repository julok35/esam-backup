package fr.julok.esamsauvegarde.core.queue

import org.junit.Assert.assertEquals
import org.junit.Test

class ParallelLimitTest {
    private var now = 0L
    private val limit = ParallelLimit { now }

    /** Simule des secondes d'envoi à cette vitesse, toutes les places étant prises. */
    private fun send(seconds: Int, bytesPerSecond: Long, saturated: Boolean = true) = repeat(seconds) {
        now += 1_000
        limit.onBytes(bytesPerSecond, saturated)
    }

    @Test
    fun `ajoute tant que la vitesse y gagne`() {
        assertEquals(2, limit.value)
        send(10, 20)
        assertEquals(3, limit.value)
        send(10, 30)
        assertEquals(4, limit.value)
        send(10, 60)
        assertEquals(4, limit.value)
    }

    @Test
    fun `revient en arriere sans gain, puis attend avant de reessayer`() {
        send(10, 20)
        assertEquals(3, limit.value)
        send(10, 21)
        assertEquals(2, limit.value)
        send(100, 21)
        assertEquals(2, limit.value)
        send(20, 21)
        assertEquals(3, limit.value)
    }

    @Test
    fun `ralentit quand Google le demande ou quand le telephone chauffe`() {
        send(10, 20)
        limit.onThrottled()
        assertEquals(1, limit.value)
        send(60, 20)
        assertEquals(1, limit.value)
        limit.hot = true
        send(120, 20)
        assertEquals(1, limit.value)
    }

    @Test
    fun `reaccelere une fois le delai demande par Google passe`() {
        limit.onThrottled()
        assertEquals(1, limit.value)
        send(120, 20)
        assertEquals(2, limit.value)
        send(10, 40)
        assertEquals(3, limit.value)
    }

    @Test
    fun `ne conclut rien quand il reste des places libres`() {
        send(60, 20, saturated = false)
        assertEquals(2, limit.value)
    }
}
