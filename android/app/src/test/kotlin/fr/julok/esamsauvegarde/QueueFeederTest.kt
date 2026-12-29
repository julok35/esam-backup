// Mise en file des fichiers vérifiés pendant la copie, avec un SSD simulé et la vraie base.
package fr.julok.esamsauvegarde

import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobInfo
import android.content.Context
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.Operation
import fr.julok.esamsauvegarde.backup.QueueFeeder
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.core.backup.BackupProgress
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CopyStage
import fr.julok.esamsauvegarde.core.backup.CopyOrder
import fr.julok.esamsauvegarde.core.backup.Sensor
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.send.QueueFeed
import fr.julok.esamsauvegarde.send.QueueStore
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowJobScheduler

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [ShadowFileCalls::class])
class QueueFeederTest {
    @get:Rule(order = 0)
    val temporary = TemporaryFolder()

    @get:Rule(order = 1)
    val fresh = FreshApp()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val worker = Executors.newSingleThreadExecutor()
    private val events = mutableListOf<String>()
    private val journal = object : Journal {
        override fun log(event: String, data: Map<String, Any?>) {
            events += event
        }
    }
    private val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone")
    private val early = Operation(target, "2026-10-18T10:00:00.000Z", "carte-1", send = true, olderSafe = false, sendWhileCopying = true)
    private lateinit var folder: File
    private lateinit var queue: UploadQueue

    @Before
    fun plug() {
        FakeDocuments.install()
        val disk = temporary.newFolder("ssd")
        folder = File(disk, "ESAM/" + target.path.joinToString("/")).apply { mkdirs() }
        FakeDocuments.volumes["SSD1-0001"] = disk
        DriveSettingsStore.get(context).update { it.copy(folder = DriveFolder("dossier", "2026", null)) }
        queue = onWorker { QueueStore.get(context) }
        onWorker {
            queue.clear()
            // En pause : le simulateur n'a pas à lancer de véritable envoi.
            queue.updateSettings { it.copy(paused = true) }
        }
    }

    @After
    fun stop() {
        worker.shutdown()
    }

    /** Room refuse de travailler sur le fil de l'écran. */
    private fun <T> onWorker(action: () -> T): T = try {
        worker.submit(Callable { action() }).get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    private fun feeder(operation: Operation): QueueFeeder {
        BackupMemory(context).operation = operation
        return QueueFeeder(context, operation, SsdStore(context, FakeDocuments.tree("SSD1-0001")), journal)
    }

    private fun saved(name: String, mtime: Long = 1_000): IndexEntry {
        File(folder, name).writeText(name)
        return IndexEntry(
            name.hashCode().toUInt().toString(16).padStart(64, '0'), name.length.toLong(), name, mtime,
            target.path.joinToString("/") + "/" + name, target.source, target.intervention, "2026-10-18T10:00:00.000Z",
        )
    }

    private val names get() = queue.state.value.items.map { it.name }

    @Test
    fun `chaque fichier verifie rejoint le meme lot`() = onWorker {
        val feeder = feeder(early)
        feeder.open()
        assertNotNull(QueueFeed.state.value)
        val (a, b, c) = listOf(saved("a.MP4"), saved("b.MP4"), saved("c.MP4"))
        feeder.onSaved(listOf(a))
        assertEquals(listOf("a.MP4"), names)
        // Noté aussitôt : une reprise après une coupure complète ce lot.
        assertEquals(feeder.batch?.createdAtMs, BackupMemory(context).operation?.batchAtMs)
        feeder.onProgress(BackupProgress("b.MP4", CopyStage.COPYING, 1, 3, 5, 30, filesLeft = 2, bytesLeft = 10))
        assertEquals(Coming(2, 10), QueueFeed.state.value)
        feeder.onSaved(listOf(b))

        // Retiré de la file par Julok : il n'y revient pas, mais compte toujours comme non envoyé.
        queue.remove(setOf(queue.state.value.items.first { it.name == "b.MP4" }.id))
        val plan = feeder.finish(listOf(a, b, c))
        assertEquals(3, plan?.files?.size)
        assertEquals(listOf("a.MP4", "c.MP4"), names)
        assertEquals(1, queue.state.value.batches.size)
        assertEquals(setOf(a.sha256, c.sha256), queue.state.value.items.map { it.upload.sha256 }.toSet())
        feeder.close()
        assertNull(QueueFeed.state.value)
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun `reprise apres une coupure, sans doublon ni second lot`() = onWorker {
        val a = saved("a.MP4")
        feeder(early).run {
            open()
            onSaved(listOf(a))
        }
        val resumed = feeder(checkNotNull(BackupMemory(context).operation))
        resumed.open()
        val b = saved("b.MP4")
        resumed.onSaved(listOf(a))
        resumed.onSaved(listOf(b))
        resumed.finish(listOf(a, b))
        resumed.close()
        assertEquals(listOf("a.MP4", "b.MP4"), names)
        assertEquals(1, queue.state.value.batches.size)
    }

    @Test
    fun `vider la file annule l'envoi de cette carte`() = onWorker {
        val feeder = feeder(early)
        feeder.open()
        val a = saved("a.MP4")
        feeder.onSaved(listOf(a))
        queue.clear()
        val b = saved("b.MP4")
        feeder.onSaved(listOf(b))
        feeder.onProgress(BackupProgress("b.MP4", CopyStage.COPYING, 2, 3, 5, 30, filesLeft = 1, bytesLeft = 5))
        assertNull(QueueFeed.state.value)
        assertNull(feeder.finish(listOf(a, b)))
        assertEquals(emptyList<String>(), names)
    }

    @Test
    fun `sans l'option, tout part a la fin et dans l'ordre choisi`() = onWorker {
        val feeder = feeder(early.copy(sendWhileCopying = false, order = CopyOrder(newestFirst = true, sensors = setOf(Sensor.THERMAL))))
        feeder.open()
        val files = listOf(
            saved("DJI_20261018140321_0001_W.MP4", 1_000), saved("DJI_20261018140321_0001_T.MP4", 1_000),
            saved("DJI_20261018150321_0002_W.MP4", 2_000), saved("DJI_20261018150321_0002_T.MP4", 2_000),
        )
        feeder.onSaved(files)
        assertNull(QueueFeed.state.value)
        assertEquals(emptyList<String>(), names)
        feeder.finish(files)
        assertEquals(listOf(files[3], files[1], files[2], files[0]).map { it.name }, names)
    }

    @Test
    fun `fichier introuvable sur le SSD, note et retente a la fin`() = onWorker {
        val feeder = feeder(early)
        feeder.open()
        val a = saved("a.MP4")
        val file = File(folder, "a.MP4").apply { delete() }
        feeder.onSaved(listOf(a))
        assertEquals(listOf("feed_failed"), events)
        file.writeText("a.MP4")
        feeder.finish(listOf(a))
        assertTrue("a.MP4" in names)
    }

    @Test
    fun `carte du 31 decembre sauvegardee en janvier, rangee dans le dossier de son annee`() = onWorker {
        val drive = DriveSettingsStore.get(context)
        drive.update { it.copy(folder = DriveFolder("ancien", "2026", null)) }
        drive.update { it.choosing(DriveFolder("nouveau", "2027", null)) }
        val a = saved("a.MP4")
        feeder(early.copy(sendWhileCopying = false)).finish(listOf(a))
        assertEquals(listOf("ancien"), queue.state.value.folders.filter { it.parentId == null }.map { it.driveId })
    }

    @Test
    @Config(shadows = [RefusingScheduler::class])
    fun `Android refuse l'envoi par une erreur, le bilan est garde et une notification dit quoi faire`() = onWorker {
        RunNotifications.ensureChannels(context)
        queue.updateSettings { it.copy(paused = false) }
        val a = saved("a.MP4")
        val plan = feeder(early.copy(sendWhileCopying = false)).finish(listOf(a))
        assertEquals(1, plan?.files?.size)
        assertEquals(listOf("a.MP4"), names)
        val texts = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications
            .map { it.extras.getCharSequence(Notification.EXTRA_TEXT).toString() }
        assertTrue("$texts", texts.any { "onglet Envoi" in it })
    }
}

/** Comme Android quand trop de travaux attendent. */
@Implements(className = "android.app.JobSchedulerImpl", isInAndroidSdk = false)
class RefusingScheduler : ShadowJobScheduler.ShadowJobSchedulerImpl() {
    @Implementation
    override fun schedule(job: JobInfo): Int = throw IllegalStateException("trop de travaux")
}
