// Boutons de la notification d'envoi, appli fermée : l'ordre regarde l'état réel avant d'agir.
package fr.julok.esamsauvegarde

import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.QueueSettings
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.send.QueueFeed
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import fr.julok.esamsauvegarde.send.SendModel
import fr.julok.esamsauvegarde.send.SendOrderReceiver
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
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
