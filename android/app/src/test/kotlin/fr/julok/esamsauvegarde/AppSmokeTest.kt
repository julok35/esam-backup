package fr.julok.esamsauvegarde

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import fr.julok.esamsauvegarde.backup.Operation
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.backup.CopyOrder
import fr.julok.esamsauvegarde.core.backup.MediaType
import fr.julok.esamsauvegarde.core.backup.Sensor
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.openPersistence
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Les vrais écrans s'ouvrent, et la file survit à la fermeture de l'appli. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppSmokeTest {
    @get:Rule(order = 0)
    val fresh = FreshApp()

    @get:Rule(order = 1)
    val screen = createAndroidComposeRule<MainActivity>()

    @Test
    fun `chaque onglet s'ouvre`() {
        // La base s'ouvre d'abord ici : une erreur s'afficherait, au lieu d'un écran resté vide.
        onWorker { QueueStore.get(RuntimeEnvironment.getApplication()) }
        screen.onNodeWithText("Sauvegarder une carte").assertIsDisplayed()
        screen.onNodeWithText("Choisir la carte").assertIsDisplayed()
        screen.onNodeWithText("Envoi").performClick()
        screen.waitUntil(30_000) { screen.onAllNodesWithText("Se connecter au Drive").fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Fichiers").performClick()
        screen.onNodeWithText("Source originelle", substring = true).assertIsDisplayed()
        screen.onNodeWithText("Historique").performClick()
        screen.waitUntil(30_000) { screen.onAllNodesWithText("Rien pour l'instant.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithContentDescription("Réglages").performClick()
        screen.onNodeWithText("Essais techniques").performScrollTo().performClick()
        screen.onNodeWithText("1. Carte mémoire").assertExists()
    }

    @Test
    fun `file relue a l'identique apres fermeture`() {
        val app = RuntimeEnvironment.getApplication()
        val plan = SendPlan(
            "Test",
            listOf(
                PlannedFile(listOf("Jour3"), "a.MP4", listOf(SourcePart("content://a.001", 5), SourcePart("content://a.002", 2)), 7, 1000, "video/mp4", "b".repeat(64)),
                PlannedFile(emptyList(), "b.JPG", listOf(SourcePart("content://b", 3)), 3, null, "image/jpeg"),
            ),
        )
        val file = File(app.noBackupFilesDir, "essai.db")
        val saved = onWorker {
            UploadQueue(openPersistence(app, file)).run {
                add(plan, TargetFolder("dossier", "2026"), 42)
                updateSettings { it.copy(allowMobileData = true, runId = "envoi-1") }
                state.value
            }
        }
        val reopened = onWorker { UploadQueue(openPersistence(app, file)).state.value }
        assertEquals(saved.items, reopened.items)
        assertEquals(saved.folders, reopened.folders)
        assertEquals(saved.batches, reopened.batches)
        assertEquals(saved.settings, reopened.settings)
        assertEquals(2, reopened.items.size)

        // Un lot complété fichier par fichier, comme pendant la copie d'une carte.
        val more = plan.copy(files = listOf(plan.files[1].copy(name = "c.JPG", parts = listOf(SourcePart("content://c", 4)), size = 4)))
        val completed = onWorker {
            UploadQueue(openPersistence(app, file)).run {
                add(more, TargetFolder("dossier", "2026"), 43, into = reopened.batches.single())
                state.value
            }
        }
        val last = onWorker { UploadQueue(openPersistence(app, file)).state.value }
        assertEquals(completed.items, last.items)
        assertEquals(listOf("a.MP4", "b.JPG", "c.JPG"), last.items.map { it.name })
        assertEquals(saved.batches, last.batches)
    }

    @Test
    fun `sauvegarde en cours relue a l'identique`() {
        val running = Operation(BackupTarget("2026", "2026-10-18 Dolly", "Drone"), "2026-10-18T10:00:00.000Z", "carte-1", send = true, olderSafe = false)
        val done = running.copy(cardId = "carte-1", safety = CardSafety(true, 84, 2, 82, 82, 0), batchAtMs = 3, hashes = setOf("a", "b"))
        val early = running.copy(order = CopyOrder(true, setOf(MediaType.VIDEO), setOf(Sensor.THERMAL)), sendWhileCopying = true)
        for (operation in listOf(running, done, early)) assertEquals(operation, Operation.fromJson(operation.toJson()))

        // Lancée par la version précédente, qui ne connaissait ni l'ordre ni l'envoi pendant la copie.
        val old = JSONObject(running.toJson()).apply {
            remove("order")
            remove("sendWhileCopying")
        }
        assertEquals(running, Operation.fromJson(old.toString()))
    }

    /** Room refuse de travailler sur le fil de l'écran. */
    private fun <T> onWorker(action: () -> T): T {
        val result = Executors.newSingleThreadExecutor()
        return try {
            result.submit(Callable { action() }).get()
        } finally {
            result.shutdown()
        }
    }
}
