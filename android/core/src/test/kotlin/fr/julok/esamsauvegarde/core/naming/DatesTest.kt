package fr.julok.esamsauvegarde.core.naming

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DatesTest {
    private val paris = ZoneId.of("Europe/Paris")

    private fun localIso(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0) =
        isoDate(localDateOf(LocalDateTime.of(year, month, day, hour, minute).atZone(paris).toInstant().toEpochMilli(), paris))

    @Test
    fun `date en heure locale`() {
        assertEquals("2026-10-18", localIso(2026, 10, 18, 23, 59))
        assertEquals("2026-01-01", localIso(2026, 1, 1, 0, 0))
        assertEquals("2026-11-03", localIso(2026, 11, 3, 8))
    }

    @Test
    fun `dates reelles seulement`() {
        assertNotNull(isoDateOrNull("2026-10-18"))
        assertNotNull(isoDateOrNull("2028-02-29"))
        assertNull(isoDateOrNull("2026-02-29"))
        assertNull(isoDateOrNull("2026-13-01"))
        assertNull(isoDateOrNull("2026-1-01"))
        assertNull(isoDateOrNull("18-10-2026"))
        assertNull(isoDateOrNull("nope"))
        assertNull(isoDateOrNull("0099-01-01"))
        assertEquals(1L, isoDateOrNull("1970-01-02")!!.toEpochDay())
        assertEquals(LocalDate.of(2026, 10, 18), dateOf(2026, 10, 18))
        assertNull(dateOf(2026, 2, 30))
        assertNull(dateOf(0, 1, 1))
    }

    @Test
    fun `date refusee avec un message en francais`() {
        for (text in listOf("2026-02-30", "18/10/2026", "hier", "2026", "")) {
            val error = assertThrows(InvalidDateException::class.java) { parseIsoDate(text) }
            assertTrue(error.userMessage.contains("2026-10-18"))
        }
        assertThrows(InvalidDateException::class.java) { isoDate(LocalDate.of(10_000, 1, 1)) }
    }

    @Test
    fun `jours entre deux dates malgre les changements d'heure et de mois`() {
        fun days(from: String, to: String) = daysBetween(parseIsoDate(from), parseIsoDate(to))
        assertEquals(2L, days("2026-10-24", "2026-10-26"))
        assertEquals(-3L, days("2026-10-18", "2026-10-15"))
        assertEquals(1L, days("2026-02-28", "2026-03-01"))
        assertEquals(1L, days("2026-12-31", "2027-01-01"))
    }
}
