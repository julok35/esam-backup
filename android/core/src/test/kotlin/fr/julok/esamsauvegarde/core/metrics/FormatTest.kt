package fr.julok.esamsauvegarde.core.metrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {
    @Test
    fun `volumes en unites decimales`() {
        assertEquals("0 octet", formatBytes(0))
        assertEquals("1 octet", formatBytes(1))
        assertEquals("999 octets", formatBytes(999))
        assertEquals("1 Ko", formatBytes(1000))
        assertEquals("1,2 Go", formatBytes(1_234_000_000))
        assertEquals("15,3 Go", formatBytes(15_300_000_000))
        assertEquals("512 Go", formatBytes(512_110_190_592))
        assertEquals("1,5 To", formatBytes(1_500_000_000_000))
        assertEquals("-", formatBytes(-1))
    }

    @Test
    fun `vitesses`() {
        assertEquals("0 Mo/s", formatRate(0.0))
        assertEquals("85,3 Mo/s", formatRate(85_300_000.0))
        assertEquals("254 Mo/s", formatRate(254_400_000.0))
        assertEquals("-", formatRate(null))
        assertEquals("-", formatRate(Double.NaN))
    }

    @Test
    fun `durees`() {
        assertEquals("45 s", formatDuration(45_000))
        assertEquals("1 min 00 s", formatDuration(59_500))
        assertEquals("3 min 05 s", formatDuration(185_000))
        assertEquals("1 h 02 min", formatDuration(3_720_000))
        assertEquals("-", formatDuration(-1))
    }

    @Test
    fun `cent pour cent seulement quand tout est passe`() {
        assertEquals(99, percentDone(9_999_999, 10_000_000))
        assertEquals(100, percentDone(10, 10))
        assertEquals(99, percentDone(Long.MAX_VALUE - 1, Long.MAX_VALUE))
        assertNull(percentDone(5, 0))
    }

    @Test
    fun `temps restant inconnu a l'arret`() {
        assertEquals(10_000L, remainingMs(0, 1000, 100.0))
        assertNull(remainingMs(0, 1000, 0.0))
        assertNull(remainingMs(0, 0, 100.0))
    }
}
