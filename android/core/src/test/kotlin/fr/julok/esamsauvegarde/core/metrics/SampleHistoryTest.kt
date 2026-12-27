package fr.julok.esamsauvegarde.core.metrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleHistoryTest {
    private fun sample(second: Int, speed: Double, phase: Phase = Phase.UPLOAD, thermal: Int = 0) =
        Sample(second * 1000L, phase, second.toLong(), speed, DeviceState(thermalStatus = thermal, network = "Wi-Fi"))

    /** Volume retrouvé en multipliant chaque vitesse par sa durée. */
    private fun area(samples: List<Sample>): Double {
        var end = 0L
        return samples.sumOf { s -> (s.bytesPerSecond * (s.elapsedMs - end) / 1000).also { end = s.elapsedMs } }
    }

    @Test
    fun `memoire bornee sur 12 heures, volume et coupures conserves`() {
        val history = SampleHistory(600)
        val seconds = 12 * 3600
        var volume = 0.0
        for (s in 1..seconds) {
            val cut = s == 10_000
            val stall = s == 20_000
            val speed = if (cut || stall) 0.0 else 50.0 + s % 7
            volume += speed
            history.add(sample(s, speed, if (cut) Phase.WAITING else Phase.UPLOAD, if (s == 30_000) 3 else 0))
            if (s % 500 == 0) assertTrue(history.toList().size <= 600)
        }
        val list = history.toList()
        assertTrue(list.size in 200..600)
        assertEquals(volume, area(list), volume * 1e-9)
        assertEquals(1, list.count { it.phase == Phase.WAITING && it.bytesPerSecond == 0.0 })
        assertEquals(1, list.count { it.phase == Phase.UPLOAD && it.bytesPerSecond == 0.0 })
        assertEquals(3, list.maxOf { it.device.thermalStatus!! })
        assertEquals(seconds * 1000L, list.last().elapsedMs)
        assertEquals(list, list.sortedBy { it.elapsedMs })
    }

    @Test
    fun `bornee meme si l'envoi est hache a chaque seconde`() {
        val history = SampleHistory(600)
        var volume = 0.0
        for (s in 1..30_000) {
            val speed = if (s % 2 == 0) 0.0 else 100.0
            volume += speed
            history.add(sample(s, speed, if (s % 2 == 0) Phase.WAITING else Phase.UPLOAD))
        }
        assertTrue(history.toList().size <= 600)
        assertEquals(volume, area(history.toList()), volume * 1e-6)
    }
}
