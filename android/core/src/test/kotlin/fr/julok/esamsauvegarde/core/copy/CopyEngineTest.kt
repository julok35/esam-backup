package fr.julok.esamsauvegarde.core.copy

import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class CopyEngineTest {
    @get:Rule
    val timeout: Timeout = Timeout(20, TimeUnit.SECONDS)

    private val buffer = 8192
    private val settings = CopySettings(bufferSize = buffer, bufferCount = 3, freeSpaceMargin = 1000)
    private val folder = FakeFolder().apply { files["Existant.MP4"] = byteArrayOf(1, 2, 3) }
    private val cancel = CancelSignal()
    private val content = bytes(buffer * 10 + 123)
    private val steps = mutableListOf<CopyStep>()

    private open inner class Listener : CopyListener {
        override fun onStep(step: CopyStep) {
            steps += step
        }
        override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
    }

    private fun bytes(size: Int) = Random(size).nextBytes(size)

    private fun sha(data: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private fun copy(source: FakeSource = FakeSource(content), listener: CopyListener = Listener()) =
        CopyEngine(settings).copy(source, folder, source.name, cancel, listener)

    /** Après chaque essai : aucun fil oublié, aucun fichier existant touché. */
    @After
    fun nothingLeftBehind() {
        val alive = Thread.getAllStackTraces().keys.filter { it.name.startsWith(Pipeline.THREAD_PREFIX) }
        assertTrue("fils restants : $alive", alive.isEmpty())
        assertArrayEquals(byteArrayOf(1, 2, 3), folder.files["Existant.MP4"])
        assertTrue(folder.deleted.all { it == "DJI_0001.MP4.esam-partiel" })
    }

    private fun assertFailed(
        result: CopyResult,
        step: CopyStep,
        side: StorageSide,
        problem: StorageProblem = StorageProblem.IO_ERROR,
        reason: FailureReason = FailureReason.STORAGE,
        // SSD en panne : la suppression demandée ne prouve pas que le fichier a disparu.
        leftover: Leftover = if (side == StorageSide.DESTINATION && reason == FailureReason.STORAGE &&
            problem in setOf(StorageProblem.IO_ERROR, StorageProblem.DISCONNECTED)
        ) Leftover.Incomplete("DJI_0001.MP4.esam-partiel") else Leftover.Deleted,
        stillThere: Boolean = leftover is Leftover.VerifiedNotFinalized,
    ) {
        val failed = result as CopyResult.Failed
        assertEquals(step, failed.failure.step)
        assertEquals(side, failed.failure.side)
        assertEquals(problem, failed.failure.problem)
        assertEquals(reason, failed.failure.reason)
        assertEquals(leftover, failed.leftover)
        assertNull(folder.files["DJI_0001.MP4"])
        assertEquals(stillThere, "DJI_0001.MP4.esam-partiel" in folder.files)
    }

    @Test
    fun `copie exacte a toutes les tailles limites`() {
        for (size in listOf(0, 1, 4095, 4096, 4097, buffer - 1, buffer, buffer + 1, buffer * 3, buffer * 7 + 5, buffer * 40)) {
            folder.files.remove("DJI_0001.MP4")
            folder.events.clear()
            val data = bytes(size)
            val result = copy(FakeSource(data)) as CopyResult.Verified
            assertArrayEquals("taille $size", data, folder.files["DJI_0001.MP4"])
            assertEquals(sha(data), result.sha256)
            assertEquals(size.toLong(), result.report.bytesVerified)
            assertEquals(listOf("create", "sync", "close", "verify", "commit"), folder.events)
        }
    }

    @Test
    fun `etapes dans l'ordre et progression complete`() {
        val last = mutableMapOf<Phase, Long>()
        val source = FakeSource(content)
        copy(source, object : Listener() {
            override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) {
                assertEquals(content.size.toLong(), bytesTotal)
                last[phase] = bytesDone
            }
        })
        assertEquals(CopyStep.entries.toList(), steps)
        assertEquals(mapOf(Phase.COPY to content.size.toLong(), Phase.VERIFY to content.size.toLong()), last)
        assertEquals(1, source.closed.get())
    }

    @Test
    fun `un ecran en panne n'arrete pas la copie`() {
        val result = copy(listener = object : CopyListener {
            override fun onStep(step: CopyStep) = error("panne")
            override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = error("panne")
        })
        assertTrue(result is CopyResult.Verified)
    }

    @Test
    fun `lectures courtes a la copie et a la relecture`() {
        folder.verifyMaxRead = 4096
        assertTrue(copy(FakeSource(content, maxRead = 7)) is CopyResult.Verified)
        assertArrayEquals(content, folder.files["DJI_0001.MP4"])
    }

    @Test
    fun `un seul bit altere est detecte`() {
        for (index in listOf(0, content.size / 2, content.size - 1)) {
            folder.alterOnDisk = { it.copyOf().also { copy -> copy[index] = (copy[index].toInt() xor 1).toByte() } }
            assertFailed(copy(), CopyStep.VERIFYING, StorageSide.DESTINATION, reason = FailureReason.HASH_MISMATCH)
        }
        assertFalse("commit" in folder.events)
    }

    @Test
    fun `fichier tronque ou rallonge sur le SSD`() {
        folder.alterOnDisk = { it.copyOf(it.size - 1) }
        assertFailed(copy(), CopyStep.VERIFYING, StorageSide.DESTINATION, reason = FailureReason.SIZE_MISMATCH)
        // La taille annoncée est bonne, mais le contenu s'arrête avant.
        folder.verifySize = { content.size.toLong() }
        assertFailed(copy(), CopyStep.VERIFYING, StorageSide.DESTINATION, reason = FailureReason.SIZE_MISMATCH)
        folder.alterOnDisk = { it.copyOf(it.size + 1) }
        assertFailed(copy(), CopyStep.VERIFYING, StorageSide.DESTINATION)
    }

    @Test
    fun `taille annoncee fausse, rien n'est cree`() {
        val result = copy(FakeSource(content, declaredSize = content.size + 1L))
        assertFailed(result, CopyStep.OPENING, StorageSide.SOURCE,
            reason = FailureReason.SIZE_MISMATCH, leftover = Leftover.Nothing)
        assertTrue(folder.events.isEmpty())
    }

    @Test
    fun `source plus courte ou plus longue que sa taille`() {
        val more = content.size + 10L
        assertFailed(copy(FakeSource(content, more, more)), CopyStep.COPYING, StorageSide.SOURCE,
            reason = FailureReason.SIZE_MISMATCH)
        val less = content.size - 10L
        assertFailed(copy(FakeSource(content, less, less)), CopyStep.COPYING, StorageSide.SOURCE)
    }

    @Test
    fun `lecture qui echoue au debut, au milieu et a la fin`() {
        for (at in listOf(0L, content.size / 2L, content.size.toLong())) {
            assertFailed(copy(FakeSource(content, failAt = at)), CopyStep.COPYING, StorageSide.SOURCE,
                StorageProblem.DISCONNECTED)
        }
    }

    @Test
    fun `support qui ne donne plus rien`() {
        assertFailed(copy(FakeSource(content, maxRead = 0)), CopyStep.COPYING, StorageSide.SOURCE)
    }

    @Test
    fun `ecriture qui echoue, disque plein en cours de copie`() {
        folder.failWriteAt = buffer * 4L
        assertFailed(copy(), CopyStep.COPYING, StorageSide.DESTINATION)
        folder.writeProblem = StorageProblem.NO_SPACE
        assertFailed(copy(), CopyStep.COPYING, StorageSide.DESTINATION, StorageProblem.NO_SPACE)
        folder.beforeWrite = { throw OutOfMemoryError("simulé") }
        assertFailed(copy(), CopyStep.COPYING, StorageSide.DESTINATION, reason = FailureReason.INTERNAL)
    }

    @Test
    fun `place insuffisante, marge comprise`() {
        folder.free = content.size + 999L
        assertFailed(copy(), CopyStep.CREATING, StorageSide.DESTINATION, StorageProblem.NO_SPACE)
        assertFalse("close" in folder.events)
        folder.free = content.size + 1000L
        assertTrue(copy() is CopyResult.Verified)
    }

    @Test
    fun `place inconnue, la copie continue`() {
        folder.free = null
        assertTrue(copy() is CopyResult.Verified)
    }

    @Test
    fun `sync ou fermeture qui echoue`() {
        folder.onSync = { throw ioError(StorageSide.DESTINATION) }
        assertFailed(copy(), CopyStep.SYNCING, StorageSide.DESTINATION)
        folder.onSync = {}
        folder.onWriteClose = { throw ioError(StorageSide.DESTINATION) }
        assertFailed(copy(), CopyStep.SYNCING, StorageSide.DESTINATION)
        assertFalse("verify" in folder.events)
    }

    @Test
    fun `relecture qui echoue`() {
        folder.failVerifyAt = buffer * 2L
        assertFailed(copy(), CopyStep.VERIFYING, StorageSide.DESTINATION)
        folder.onVerifyOpen = { throw ioError(StorageSide.DESTINATION, StorageProblem.DISCONNECTED) }
        assertFailed(copy(), CopyStep.VERIFYING, StorageSide.DESTINATION, StorageProblem.DISCONNECTED)
    }

    @Test
    fun `commit qui echoue, le fichier verifie est garde`() {
        folder.onCommit = { throw ioError(StorageSide.DESTINATION) }
        assertFailed(copy(), CopyStep.COMMITTING, StorageSide.DESTINATION,
            leftover = Leftover.VerifiedNotFinalized("DJI_0001.MP4.esam-partiel", "DJI_0001.MP4", proven = true))
        assertFalse("discard" in folder.events)
        assertArrayEquals(content, folder.files["DJI_0001.MP4.esam-partiel"])
    }

    @Test
    fun `nom different donne par le systeme`() {
        folder.obtainedName = { "DJI_0001 (1).MP4" }
        assertEquals("DJI_0001 (1).MP4", (copy() as CopyResult.Verified).finalName)
    }

    @Test
    fun `provenance non prouvee`() {
        val size = content.size.toLong()
        for (bytes in listOf(null, 0L, size - size / 100 - 1)) {
            folder.files.remove("DJI_0001.MP4")
            folder.deviceBytes = { bytes }
            val result = copy() as CopyResult.MatchUnproven
            assertEquals(bytes, result.report.bytesFromDevice)
            assertArrayEquals(content, folder.files["DJI_0001.MP4"])
        }
        folder.files.remove("DJI_0001.MP4")
        folder.deviceBytes = { size - size / 100 }
        assertTrue(copy() is CopyResult.Verified)
    }

    @Test
    fun `compteur en panne, provenance non prouvee`() {
        folder.deviceBytes = { error("illisible") }
        assertTrue(copy() is CopyResult.MatchUnproven)
    }

    @Test
    fun `fichier existant jamais touche`() {
        for (taken in listOf("DJI_0001.MP4", "DJI_0001.MP4.esam-partiel")) {
            folder.files.clear()
            folder.files["Existant.MP4"] = byteArrayOf(1, 2, 3)
            folder.files[taken] = byteArrayOf(9)
            val failed = copy() as CopyResult.Failed
            assertEquals(StorageProblem.NAME_TAKEN, failed.failure.problem)
            assertEquals(Leftover.Nothing, failed.leftover)
            assertArrayEquals(byteArrayOf(9), folder.files[taken])
            assertTrue(folder.events.isEmpty())
        }
    }

    @Test
    fun `suppression impossible, le reste est signale`() {
        folder.discardWorks = false
        folder.failWriteAt = 0
        assertFailed(copy(), CopyStep.COPYING, StorageSide.DESTINATION,
            leftover = Leftover.Incomplete("DJI_0001.MP4.esam-partiel"), stillThere = true)
    }

    @Test
    fun `commit qui echoue sans preuve de relecture, l'absence de preuve est dite`() {
        folder.deviceBytes = { 0 }
        folder.onCommit = { throw ioError(StorageSide.DESTINATION) }
        assertFailed(copy(), CopyStep.COMMITTING, StorageSide.DESTINATION,
            leftover = Leftover.VerifiedNotFinalized("DJI_0001.MP4.esam-partiel", "DJI_0001.MP4", proven = false))
    }

    private fun assertCancelled(result: CopyResult, step: CopyStep, leftover: Leftover) {
        val cancelled = result as CopyResult.Cancelled
        assertEquals(step, cancelled.step)
        assertEquals(leftover, cancelled.leftover)
        assertEquals(setOf("Existant.MP4"), folder.files.keys)
    }

    @Test
    fun `annulation avant le debut`() {
        cancel.cancel()
        assertCancelled(copy(), CopyStep.OPENING, Leftover.Nothing)
    }

    @Test
    fun `annulation pendant la lecture`() {
        val source = FakeSource(content, beforeRead = { if (it >= buffer * 3) cancel.cancel() })
        assertCancelled(copy(source), CopyStep.COPYING, Leftover.Deleted)
    }

    @Test
    fun `annulation pendant l'ecriture`() {
        folder.beforeWrite = { if (it >= buffer * 9) cancel.cancel() }
        assertCancelled(copy(), CopyStep.COPYING, Leftover.Deleted)
    }

    @Test
    fun `annulation pendant l'enregistrement`() {
        folder.onSync = { cancel.cancel() }
        assertCancelled(copy(), CopyStep.SYNCING, Leftover.Deleted)
    }

    @Test
    fun `annulation pendant la relecture`() {
        folder.beforeVerifyRead = { if (it >= buffer * 3) cancel.cancel() }
        assertCancelled(copy(), CopyStep.VERIFYING, Leftover.Deleted)
    }

    @Test
    fun `annulation trop tardive, la copie verifiee reste`() {
        folder.onCommit = { cancel.cancel() }
        assertTrue(copy() is CopyResult.Verified)
    }

    @Test
    fun `annulation pendant que la lecture attend l'ecriture`() {
        val blocked = CountDownLatch(1)
        folder.beforeWrite = { blocked.await() }
        val canceller = Thread {
            Thread.sleep(200)
            cancel.cancel()
            Thread.sleep(200)
            blocked.countDown()
        }.apply { start() }
        assertCancelled(copy(), CopyStep.COPYING, Leftover.Deleted)
        canceller.join()
    }

    @Test
    fun `fil interrompu, traite comme une annulation`() {
        folder.beforeWrite = { Thread.sleep(20) }
        val caller = Thread.currentThread()
        Thread { Thread.sleep(50); caller.interrupt() }.start()
        val result = copy()
        assertTrue("l'interruption doit rester visible", Thread.interrupted())
        assertCancelled(result, CopyStep.COPYING, Leftover.Deleted)
    }

    private fun recheck(expected: ByteArray, unplugged: Boolean) = CopyEngine(settings).recheck(
        { folder.FakeVerification(content) }, expected.size.toLong(), sha(expected), unplugged, cancel, Listener())

    @Test
    fun `controle apres rebranchement`() {
        assertTrue((recheck(content, false) as RecheckResult.Match).proven)
        folder.deviceBytes = { null }
        assertFalse((recheck(content, false) as RecheckResult.Match).proven)
        assertTrue((recheck(content, true) as RecheckResult.Match).proven)
        val other = content.copyOf().also { it[5] = (it[5] + 1).toByte() }
        assertEquals(FailureReason.HASH_MISMATCH, (recheck(other, true) as RecheckResult.Failed).failure.reason)
        cancel.cancel()
        assertTrue(recheck(content, true) is RecheckResult.Cancelled)
    }

    @Test
    fun `tampons alignes`() {
        val allocated = Pipeline.allocateAligned(buffer)
        assertEquals(buffer, allocated.capacity())
        assertEquals(0, allocated.alignmentOffset(0, CopySettings.ALIGNMENT))
    }
}
