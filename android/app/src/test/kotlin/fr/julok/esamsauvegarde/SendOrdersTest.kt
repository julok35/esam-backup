// Boutons de la notification d'envoi, appli fermée : l'ordre regarde l'état réel avant d'agir.
package fr.julok.esamsauvegarde

import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.QueueSettings
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.send.QueueFeed
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import fr.julok.esamsauvegarde.send.SendModel
import fr.julok.esamsauvegarde.send.SendOrderReceiver
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowJobService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SendOrdersTest {
    @get:Rule
    val fresh = FreshApp()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val worker = Executors.newSingleThreadExecutor()
    private val scheduler get() = context.getSystemService(JobScheduler::class.java)
    private val job get() = scheduler.getPendingJob(SendJobService.JOB_ID)
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val paused: Notification? get() = notifications.getNotification(RunNotifications.PAUSED_ID)
    private lateinit var queue: UploadQueue

    @Before
    fun fill() {
        queue = onWorker { QueueStore.get(context) }
        onWorker {
            val files = listOf("A.MP4", "B.MP4").map { PlannedFile(emptyList(), it, listOf(SourcePart("content://ssd/$it", 10)), 10, 1, "video/mp4") }
            queue.add(SendPlan("Dolly", files), TargetFolder("annee", "2026"), 1)
        }
    }

    @After
    fun stop() {
        worker.shutdown()
    }

    /** Room refuse de travailler sur le fil de l'écran. */
    private fun <T> onWorker(action: () -> T): T = worker.submit(Callable { action() }).get()
    private fun settings(change: (QueueSettings) -> QueueSettings) = onWorker { queue.updateSettings(change) }

    private fun Notification.labels() = actions.orEmpty().map { it.title.toString() }
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    /** L'appui d'Android sur le bouton, jusqu'à la fin de l'ordre. */
    private fun press(action: Notification.Action) {
        action.actionIntent.send()
        shadowOf(Looper.getMainLooper()).idle()
        finish()
    }

    private fun finish() {
        val scope = SendModel::class.java.getDeclaredField("scope").apply { isAccessible = true }.get(null) as CoroutineScope
        waitUntil { scope.coroutineContext.job.children.none() }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val limit = System.nanoTime() + 20_000_000_000
        while (!condition()) {
            check(System.nanoTime() < limit) { "Trop long" }
            Thread.sleep(5)
        }
    }

    @Test
    fun `un seul bouton, ferme aux autres applis`() {
        val pause = SendOrderReceiver.pause(context)
        val ongoing = RunNotifications.ongoing(context, "Envoi vers Drive", null, pause)
        assertEquals(listOf("Mettre en pause"), ongoing.labels())
        val receiver = context.packageManager.getReceiverInfo(ComponentName(context, SendOrderReceiver::class.java), 0)
        assertFalse(receiver.exported)
        for (action in listOf(pause, SendOrderReceiver.resume(context))) {
            val intent = action.actionIntent
            assertTrue(intent.isImmutable && intent.isBroadcast)
            assertEquals("adresse a ce seul recepteur", SendOrderReceiver::class.java.name, shadowOf(intent).savedIntent.component?.className)
            assertNull("aucune donnee", shadowOf(intent).savedIntent.extras)
        }
        assertFalse("deux ordres distincts", pause.actionIntent == SendOrderReceiver.resume(context).actionIntent)
        // La copie et les notifications qui sonnent n'ont aucun bouton.
        assertTrue(RunNotifications.ongoing(context, "Sauvegarde de la carte", null).labels().isEmpty())
        RunNotifications.ensureChannels(context)
        RunNotifications.actionNeeded(context, RunKind.QUEUE, "SSD débranché.")
        val session = checkNotNull(RunHub.start(context, RunKind.QUEUE, "File d'envoi"))
        session.finish(RunOutcome.PARTIAL, "Fin")
        RunNotifications.finished(context, checkNotNull(RunHub.runs.value.send))
        assertTrue(notifications.allNotifications.isNotEmpty() && notifications.allNotifications.all { it.labels().isEmpty() })
    }

    @Test
    fun `pause puis reprise sans ouvrir l'appli`() {
        assertTrue(SendJobService.schedule(context, queue))
        press(SendOrderReceiver.pause(context))
        assertTrue(queue.state.value.settings.paused)
        assertNull(job)
        val shown = checkNotNull(paused)
        assertEquals("Envoi en pause", shown.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Reste 2 fichiers. L'envoi reprendra où il en était.", shown.text())
        assertEquals(listOf("Reprendre"), shown.labels())

        press(shown.actions.single())
        assertFalse(queue.state.value.settings.paused)
        assertNotNull(job)
        assertNull("la notification de pause s'en va", paused)
        // Un second appui sur la même, encore à l'écran, ne pose pas un autre envoi.
        val posted = job
        press(shown.actions.single())
        assertTrue(posted === job)
    }

    @Test
    fun `ordre perime, rien ne change`() {
        // Tout est arrivé entre-temps : une pause resterait posée sur le prochain envoi.
        onWorker { queue.state.value.items.forEach { item -> queue.modify(item.id) { it.copy(status = ItemStatus.SENT) } } }
        press(SendOrderReceiver.pause(context))
        assertFalse(queue.state.value.settings.paused)
        assertNull(paused)

        // Plus rien à envoyer : « Reprendre » ne lance rien.
        settings { it.copy(paused = true) }
        press(SendOrderReceiver.resume(context))
        assertNull(job)
    }

    @Test
    fun `Reprendre ne leve que la pause`() {
        // Arrêté pour une autre raison, sans pause : il faut un geste dans l'appli.
        settings { it.copy(blockedBy = "Drive plein.") }
        press(SendOrderReceiver.resume(context))
        assertNull(job)
        assertEquals("Drive plein.", queue.state.value.settings.blockedBy)

        settings { it.copy(paused = true) }
        press(SendOrderReceiver.resume(context))
        assertNull(job)
        assertTrue(queue.state.value.settings.paused)
        assertEquals("Drive plein.", queue.state.value.settings.blockedBy)
        assertEquals("Drive plein. Appuyez ici pour ouvrir l'appli.", checkNotNull(paused).text())
        assertTrue(checkNotNull(paused).labels().isEmpty())
    }

    @Test
    fun `Android refuse la reprise appli fermee, la pause reste et c'est dit`() {
        settings { it.copy(paused = true) }
        shadowOf(scheduler).failOnJob(SendJobService.JOB_ID)
        press(SendOrderReceiver.resume(context))
        assertNull(job)
        assertTrue(queue.state.value.settings.paused)
        val shown = checkNotNull(paused)
        assertTrue(shown.text(), "« Reprendre l'envoi »" in shown.text())
        assertTrue(shown.labels().isEmpty())
        assertTrue("l'appui ouvre l'appli", shown.contentIntent.isActivity)
    }

    @Test
    fun `pause demandee pendant la copie, l'envoi ne la suivra pas`() {
        onWorker { queue.clear() }
        QueueFeed.set(Coming(1, 10))
        press(SendOrderReceiver.pause(context))
        assertTrue(queue.state.value.settings.paused)
        assertEquals("Il reprendra où il en était.", checkNotNull(paused).text())
        press(SendOrderReceiver.resume(context))
        assertNotNull(job)
        QueueFeed.set(null)
    }

    @Test
    fun `pause et reprise dans l'appli, la notification suit`() {
        assertTrue(SendJobService.schedule(context, queue))
        SendModel.pause(context)
        finish()
        assertEquals(listOf("Reprendre"), checkNotNull(paused).labels())
        SendModel.resume(context)
        finish()
        assertNull(paused)
        assertNotNull(job)

        SendModel.pause(context)
        finish()
        assertNotNull(paused)
        SendModel.clear(context)
        finish()
        assertNull("file vidée : plus rien à reprendre", paused)
    }

    /** Retient une action de l'appli en pleine attente de Google. */
    private fun whileBusy(action: () -> Unit) {
        val asking = CountDownLatch(1)
        val release = CountDownLatch(1)
        SendModel.askDrive = { asking.countDown(); release.await(); throw IOException("coupé") }
        try {
            SendModel.chooseElsewhere(context)
            // Avant d'agir : sinon elle peut lire une file que [action] vient de vider, et finir sans rien attendre.
            assertTrue("l'action n'a pas demandé Google", asking.await(20, TimeUnit.SECONDS))
            action()
        } finally {
            release.countDown()
        }
        finish()
    }

    @Test
    fun `pause demandee pendant que l'appli attend Google, posee tout de suite`() {
        assertTrue(SendJobService.schedule(context, queue))
        whileBusy {
            SendOrderReceiver.pause(context).actionIntent.send()
            shadowOf(Looper.getMainLooper()).idle()
            waitUntil { queue.state.value.settings.paused && job == null && paused != null }
            assertNotNull("l'autre action attend toujours", SendModel.state.value.busy)
        }
        assertTrue(queue.state.value.settings.paused)
        assertNull(job)
    }

    @Test
    fun `Reprendre puis pause pendant une attente, la derniere demande gagne`() {
        settings { it.copy(paused = true) }
        whileBusy {
            SendOrderReceiver.resume(context).actionIntent.send()
            shadowOf(Looper.getMainLooper()).idle()
            SendOrderReceiver.pause(context).actionIntent.send()
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(queue.state.value.settings.paused)
        assertNull(job)
        assertEquals(listOf("Reprendre"), checkNotNull(paused).labels())

        whileBusy {
            SendOrderReceiver.pause(context).actionIntent.send()
            shadowOf(Looper.getMainLooper()).idle()
            SendOrderReceiver.resume(context).actionIntent.send()
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertFalse(queue.state.value.settings.paused)
        assertNotNull(job)
    }

    /** Dernier fichier arrivé, notification encore à l'écran, et l'appli occupée qui prépare l'envoi suivant. */
    @Test
    fun `pause perimee pendant une autre action, l'envoi suivant n'est pas en pause`() {
        whileBusy {
            onWorker { queue.state.value.items.forEach { item -> queue.modify(item.id) { it.copy(status = ItemStatus.SENT) } } }
            SendOrderReceiver.pause(context).actionIntent.send()
            shadowOf(Looper.getMainLooper()).idle()
            val scope = SendModel::class.java.getDeclaredField("scope").apply { isAccessible = true }.get(null) as CoroutineScope
            waitUntil { scope.coroutineContext.job.children.count() == 1 }
            assertNotNull("l'autre action attend toujours", SendModel.state.value.busy)
            onWorker {
                val file = PlannedFile(emptyList(), "C.MP4", listOf(SourcePart("content://ssd/C.MP4", 10)), 10, 1, "video/mp4")
                queue.add(SendPlan("Max", listOf(file)), TargetFolder("annee", "2026"), 2)
            }
        }
        assertFalse(queue.state.value.settings.paused)
        assertNull(paused)
    }

    @Test
    fun `telephone redemarre pendant une pause, la notification revient et rien ne repart`() {
        fun restart() {
            context.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(context.packageName))
            shadowOf(Looper.getMainLooper()).idle()
            finish()
        }
        restart()
        assertNull("aucune pause : rien à dire", paused)
        settings { it.copy(paused = true) }
        restart()
        assertEquals(listOf("Reprendre"), checkNotNull(paused).labels())
        assertTrue(queue.state.value.settings.paused)
        assertNull(job)
    }

    @Test
    fun `telephone redemarre, envoi arrete par une cause, la notification la redit sans Reprendre`() {
        fun restart() {
            context.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(context.packageName))
            shadowOf(Looper.getMainLooper()).idle()
            finish()
        }
        settings { it.copy(blockedBy = "Drive plein.") }
        restart()
        assertEquals("Drive plein. Appuyez ici pour ouvrir l'appli.", checkNotNull(paused).text())
        assertEquals("Envoi arrêté", checkNotNull(paused).extras.getString(Notification.EXTRA_TITLE))
        assertTrue(checkNotNull(paused).labels().isEmpty())
        assertNull(job)
        RunNotifications.clearPaused(context)
        // SSD absent : Android relancera de lui-même, il n'y a rien à redire.
        settings { it.copy(blockedBy = SendJobService.SSD_AWAY) }
        assertTrue(SendJobService.schedule(context, queue))
        restart()
        assertNull(paused)
    }

    /** L'écran se dit libre : un appui à cet instant précis doit compter. */
    @Test
    fun `appui des que l'ecran se libere, pas ignore`() {
        val pressed = AtomicBoolean()
        val watch = CoroutineScope(Dispatchers.Unconfined)
        watch.launch {
            SendModel.state.map { it.busy }.distinctUntilChanged().drop(2).collect { busy ->
                if (busy == null && pressed.compareAndSet(false, true)) SendModel.pause(context)
            }
        }
        SendModel.resume(context)
        waitUntil { pressed.get() }
        finish()
        watch.cancel()
        assertTrue(queue.state.value.settings.paused)
    }

    @Test
    fun `telephone plein pendant le changement de dossier, l'envoi en cours n'est pas arrete et la cause est dite`() {
        val drive = FolderDrive().also { it.folders += FolderDrive.Folder("annee", "2026", null, trashed = true); it.folders += FolderDrive.Folder("neuf", "2026", null) }
        SendModel.askDrive = { drive.client }
        DriveSettingsStore.get(context).update { it.choosing(DriveFolder("neuf", "2026", null)) }
        assertTrue(SendJobService.schedule(context, queue))
        SendModel.chooseElsewhere(context)
        finish()
        val before = queue.state.value
        val database = SQLiteDatabase.openDatabase(File(context.noBackupFilesDir, "envoi.db").path, null, SQLiteDatabase.OPEN_READWRITE)
        database.execSQL("CREATE TRIGGER plein BEFORE UPDATE ON items BEGIN SELECT RAISE(ABORT, 'plein'); END")
        SendModel.moveHere(context)
        finish()
        database.close()
        assertEquals(before, queue.state.value)
        assertNotNull(job)
        assertTrue(SendModel.state.value.error, "Libérez de la place dans le téléphone" in SendModel.state.value.error.orEmpty())
    }

    /** La file se vide, et un fichier revient entre le dernier regard de l'envoi et sa fin annoncée à Android. */
    @Test
    @Config(sdk = [34], shadows = [ShadowJobEnd::class])
    fun `fichier remis au dernier instant d'un envoi, un autre envoi est pose`() {
        val item = queue.state.value.items.first()
        onWorker { queue.remove(queue.state.value.items.mapTo(HashSet()) { it.id }) }
        val accepted = AtomicBoolean()
        ShadowJobEnd.before = {
            assertTrue(queue.restore(item))
            accepted.set(SendJobService.schedule(context, queue))
        }
        val service = Robolectric.buildService(SendJobService::class.java).create().get()
        service.onBind(null)
        service.onStartJob(jobParameters())
        waitUntil { !SendJobService.running.value }
        assertTrue(accepted.get())
        assertNotNull("l'appli croit l'envoi lancé", job)
    }

    /** L'envoi réel, en attente dans son service : le bouton l'arrête, et il ne repart pas de lui-même. */
    @Test
    fun `envoi en route, arrete par le bouton de sa propre notification`() {
        onWorker { queue.clear() }
        QueueFeed.set(Coming(1, 10))
        assertTrue(SendJobService.schedule(context, queue))
        val service = Robolectric.buildService(SendJobService::class.java).create().get()
        service.onBind(null)
        assertTrue(service.onStartJob(jobParameters()))
        assertTrue(SendJobService.running.value)
        press(SendOrderReceiver.pause(context))
        waitUntil { !SendJobService.running.value }
        assertNull(job)
        assertTrue(queue.state.value.settings.paused)
        QueueFeed.set(null)
    }
}

/** Prévient juste avant que le service rende la main à Android. */
@Implements(JobService::class)
class ShadowJobEnd : ShadowJobService() {
    @Implementation
    public override fun jobFinished(params: JobParameters, wantsReschedule: Boolean) {
        before.also { before = {} }()
        super.jobFinished(params, wantsReschedule)
    }

    companion object {
        @Volatile var before: () -> Unit = {}
    }
}
