package fr.julok.esamsauvegarde.core.metrics

import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTrackerTest {
    private val clock = AtomicLong(1_000_000)
    private val device = DeviceState(thermalStatus = 0)
    private val mo = 1_000_000L
    private val total = 100_000 * mo

    private fun tracker(resume: ResumePoint? = null) = SpeedTracker(clock::get, resume)

    private fun SpeedTracker.second(phase: Phase? = null, bytes: Long = 0): Sample {
        clock.addAndGet(1000)
        if (phase != null) onProgress(phase, bytes, total)
        return tick(device)!!
    }

    @Test
    fun `une mesure par seconde au plus`() {
        val t = tracker()
        t.onProgress(Phase.COPY, 0, total)
        clock.addAndGet(999)
        assertNull(t.tick(device))
        clock.addAndGet(1)
        assertNotNull(t.tick(device))
        assertNull(t.tick(device))
    }

    @Test
    fun `vitesse lissee, moyenne et maximum`() {
        val t = tracker()
        t.onProgress(Phase.COPY, 0, total)
        var done = 0L
        for (speed in listOf(100, 200, 100, 200, 100, 200)) {
            done += speed * mo
            assertEquals(speed * mo.toDouble(), t.second(Phase.COPY, done).bytesPerSecond, 0.0)
        }
        val p = t.progress()
        assertEquals(160.0 * mo, p.currentSpeed, 1.0)
        assertEquals(150.0 * mo, p.stats(Phase.COPY)!!.averageSpeed, 1.0)
        assertEquals(200.0 * mo, p.stats(Phase.COPY)!!.maxSpeed, 1.0)
        assertEquals(done, p.bytesDone)
    }

    @Test
    fun `une coupure donne des mesures a zero sans fausser la moyenne`() {
        val t = tracker()
        t.onProgress(Phase.UPLOAD, 0, total)
        t.second(Phase.UPLOAD, 50 * mo)
        t.onProgress(Phase.WAITING, 0, 0)
        repeat(3) {
            val s = t.second()
            assertEquals(Phase.WAITING, s.phase)
            assertEquals(0.0, s.bytesPerSecond, 0.0)
        }
        assertEquals("l'avancement reste affiché", 50 * mo, t.progress().bytesDone)
        assertEquals(0.0, t.progress().currentSpeed, 0.0)
        t.onProgress(Phase.UPLOAD, 50 * mo, total)
        assertEquals("pas de pic à la reprise", 50.0 * mo, t.second(Phase.UPLOAD, 100 * mo).bytesPerSecond, 1.0)
        assertEquals(50.0 * mo, t.progress().stats(Phase.UPLOAD)!!.averageSpeed, 1.0)
    }

    @Test
    fun `un support qui ne repond plus donne zero`() {
        val t = tracker()
        t.onProgress(Phase.COPY, 0, total)
        t.second(Phase.COPY, 100 * mo)
        repeat(5) { assertEquals(0.0, t.second().bytesPerSecond, 0.0) }
        assertEquals(0.0, t.progress().currentSpeed, 0.0)
    }

    @Test
    fun `un recul ne donne jamais de vitesse negative et ne compte pas deux fois`() {
        val t = tracker()
        t.onProgress(Phase.UPLOAD, 0, total)
        t.second(Phase.UPLOAD, 100 * mo)
        assertEquals(0.0, t.second(Phase.UPLOAD, 60 * mo).bytesPerSecond, 0.0)
        assertTrue(t.progress().currentSpeed >= 0)
        assertEquals(60.0 * mo, t.second(Phase.UPLOAD, 120 * mo).bytesPerSecond, 1.0)
        val stats = t.progress().stats(Phase.UPLOAD)!!
        assertEquals(120 * mo, stats.netBytes)
        assertEquals(40.0 * mo, stats.averageSpeed, 1.0)
    }

    @Test
    fun `le changement de phase remet le cumul a zero et garde les derniers octets`() {
        val t = tracker()
        t.onProgress(Phase.COPY, 0, 150 * mo)
        t.second(Phase.COPY, 100 * mo)
        clock.addAndGet(100)
        t.onProgress(Phase.COPY, 150 * mo, 150 * mo)
        t.onProgress(Phase.VERIFY, 0, 150 * mo)
        clock.addAndGet(900)
        t.onProgress(Phase.VERIFY, 90 * mo, 150 * mo)
        val s = t.tick(device)!!
        assertEquals(Phase.VERIFY, s.phase)
        assertEquals(90 * mo, s.phaseBytes)
        assertEquals(100.0 * mo, s.bytesPerSecond, 1.0)
        val p = t.progress()
        assertEquals(150 * mo, p.stats(Phase.COPY)!!.netBytes)
        assertEquals(1100L, p.stats(Phase.COPY)!!.activeMs)
        assertEquals("un passage de 0,1 s ne fait pas un record", 100.0 * mo, p.stats(Phase.COPY)!!.maxSpeed, 1.0)
        assertEquals(100.0 * mo, p.currentSpeed, 1.0)
    }

    @Test
    fun `un fichier tres court a quand meme un bilan`() {
        val t = tracker()
        t.onProgress(Phase.COPY, 0, 10)
        clock.addAndGet(200)
        t.onProgress(Phase.COPY, 10, 10)
        t.settle()
        assertEquals(50.0, t.progress().stats(Phase.COPY)!!.averageSpeed, 0.001)
    }

    @Test
    fun `la reprise d'un envoi ne compte pas ce que Drive avait deja`() {
        val before = PhaseStats(Phase.UPLOAD, 300 * mo, 300 * mo, 10_000, 40.0 * mo)
        val t = tracker(ResumePoint(60_000, listOf(before)))
        assertEquals(60_000L, t.elapsedMs())
        assertEquals(before, t.progress().stats(Phase.UPLOAD))
        t.onProgress(Phase.UPLOAD, 320 * mo, total)
        val s = t.second(Phase.UPLOAD, 350 * mo)
        assertEquals(61_000L, s.elapsedMs)
        assertEquals(30.0 * mo, s.bytesPerSecond, 1.0)
        val stats = t.progress().stats(Phase.UPLOAD)!!
        assertEquals(350 * mo, stats.netBytes)
        assertEquals(40.0 * mo, stats.maxSpeed, 0.0)
    }

    @Test
    fun `plusieurs fils en meme temps, changements de phase compris`() {
        val t = tracker()
        val counter = AtomicLong()
        val workers = List(4) { n ->
            thread {
                repeat(50_000) { i ->
                    val done = counter.incrementAndGet()
                    val phase = if (n == 0 && i % 100 == 0) Phase.WAITING else Phase.UPLOAD
                    t.onProgress(phase, done, 200_000)
                }
            }
        }
        while (workers.any { it.isAlive }) {
            clock.addAndGet(1000)
            assertTrue(t.tick(device)!!.bytesPerSecond >= 0)
        }
        workers.forEach { it.join() }
        t.onProgress(Phase.UPLOAD, 200_000, 200_000)
        clock.addAndGet(1000)
        t.tick(device)
        assertEquals(200_000L, t.progress().stats(Phase.UPLOAD)!!.netBytes)
    }
}
