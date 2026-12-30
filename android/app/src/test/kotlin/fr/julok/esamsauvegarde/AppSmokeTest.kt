package fr.julok.esamsauvegarde

import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PastArrival
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.queue.LooseCopy
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.openPersistence
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        screen.waitUntil(30_000) { screen.onAllNodesWithText("Se connecter à Drive").fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Fichiers").performClick()
        screen.onNodeWithText("Disque dur", substring = true).assertIsDisplayed()
        screen.onNodeWithText("Historique").performClick()
        screen.waitUntil(30_000) { screen.onAllNodesWithText("Rien pour l'instant", substring = true).fetchSemanticsNodes().isNotEmpty() }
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
    fun `file d'une version plus ancienne gardee, et arrivees retenues apres Vider la file`() {
        val app = RuntimeEnvironment.getApplication()
        val file = File(app.noBackupFilesDir, "ancienne.db")
        val plan = SendPlan("Test", listOf(PlannedFile(listOf("Dolly"), "a.MP4", listOf(SourcePart("content://a", 5)), 5, 1000, "video/mp4")))
        val saved = onWorker {
            UploadQueue(openPersistence(app, file)).run {
                add(plan, TargetFolder("dossier", "2026"), 42)
                modify(state.value.items.single().id) { it.copy(status = ItemStatus.SENT, upload = it.upload.copy(sha256 = "ab", fileId = "f")) }
                state.value
            }
        }
        // Telle que l'a laissée la version 0.8 : sans la table des arrivées.
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE past")
            it.version = 1
        }
        onWorker {
            val queue = UploadQueue(openPersistence(app, file))
            assertEquals(saved.items, queue.state.value.items)
            queue.clear()
        }
        val last = onWorker { UploadQueue(openPersistence(app, file)).state.value }
        assertTrue(last.items.isEmpty())
        assertEquals(setOf(PastArrival("ab", "f", listOf("dossier"))), last.past)
        onWorker { UploadQueue(openPersistence(app, file)).run { lose(state.value.lossUnder("dossier")) } }
        assertTrue(onWorker { UploadQueue(openPersistence(app, file)).state.value }.past.isEmpty())
    }

    @Test
    fun `ligne en attente remplacee par un nouveau contenu du SSD, la base suit et rien n'est retenu comme arrive`() {
        val app = RuntimeEnvironment.getApplication()
        val file = File(app.noBackupFilesDir, "remplace.db")
        fun plan(sha: String) = SendPlan("Dolly", listOf(PlannedFile(listOf("Dolly"), "A.MP4", listOf(SourcePart("content://a", 5)), 5, 1, "video/mp4", sha.repeat(64))))
        val state = onWorker {
            UploadQueue(openPersistence(app, file)).run {
                for (sha in listOf("a", "b")) add(plan(sha), TargetFolder("annee", "2026"), 1)
                state.value
            }
        }
        assertEquals("b".repeat(64), state.items.single().upload.expectedSha256)
        assertTrue(state.past.isEmpty())
        assertEquals(state, onWorker { UploadQueue(openPersistence(app, file)).state.value })
    }

    @Test
    fun `v01 vraie base de la version 0_8, ouverte sans perte`() {
        val app = RuntimeEnvironment.getApplication()
        val file = File(app.noBackupFilesDir, "v1.db")
        val sent = UploadState(
            runId = "", sourceUri = "content://a", name = "DJI_0001.MP4", mimeType = "video/mp4", parentId = "annee", startedAtMs = 1, size = 5, lastModified = 1,
            sha256 = "a".repeat(64), expectedSha256 = "a".repeat(64),
        )
        val wrong = LooseCopy(sent.copy(fileId = "abime"), isWrong = true)
        // Textes copiés de QueueDatabase_Impl généré par Room à f52e88a (version 1), empreinte comprise.
        SQLiteDatabase.openOrCreateDatabase(file, null).use { d ->
            listOf(
                "CREATE TABLE IF NOT EXISTS `batches` (`id` INTEGER NOT NULL, `title` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                "CREATE TABLE IF NOT EXISTS `folders` (`id` INTEGER NOT NULL, `parentId` INTEGER, `name` TEXT NOT NULL, `driveId` TEXT, PRIMARY KEY(`id`))",
                "CREATE TABLE IF NOT EXISTS `items` (`id` INTEGER NOT NULL, `batchId` INTEGER NOT NULL, `folderId` INTEGER NOT NULL, `name` TEXT NOT NULL, `location` TEXT NOT NULL, `parts` TEXT NOT NULL, `size` INTEGER NOT NULL, `upload` TEXT NOT NULL, `status` TEXT NOT NULL, `attempts` INTEGER NOT NULL, `retryAtMs` INTEGER NOT NULL, `problem` TEXT, `lastPassDone` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                "CREATE TABLE IF NOT EXISTS `settings` (`id` INTEGER NOT NULL, `allowMobileData` INTEGER NOT NULL, `paused` INTEGER NOT NULL, `runId` TEXT, `blockedBy` TEXT, PRIMARY KEY(`id`))",
                "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '0ba0d2fbd9acb59c7439242f4ba1b847')",
                "INSERT INTO batches VALUES(3,'Dolly',42)",
                "INSERT INTO folders VALUES(1,NULL,'2026','annee')", "INSERT INTO folders VALUES(2,1,'Dolly',NULL)",
                "INSERT INTO settings VALUES(0,1,1,'r','x')",
            ).forEach(d::execSQL)
            // Exemplaires abîmés, rangés à côté des réglages par la version d'avant.
            d.execSQL("INSERT INTO settings VALUES(1,0,0,NULL,?)", arrayOf(LooseCopy.toJson(listOf(wrong))))
            d.version = 1
        }
        val (state, hash) = onWorker {
            val s = UploadQueue(openPersistence(app, file)).state.value
            s to SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { d -> d.version to d.rawQuery("SELECT identity_hash FROM room_master_table", null).use { it.moveToFirst(); it.getString(0) } }
        }
        assertEquals(2, hash.first)
        assertEquals(1, state.batches.size)
        assertEquals(2, state.folders.size)
        assertTrue(state.settings.paused)
        assertTrue(state.past.isEmpty())
        assertEquals(listOf(wrong), state.loose)
        assertEquals(state, onWorker { UploadQueue(openPersistence(app, file)).state.value })
        onWorker { UploadQueue(openPersistence(app, file)).clear() }
        assertEquals("après « Vider la file »", listOf(wrong), onWorker { UploadQueue(openPersistence(app, file)).state.value.loose })
    }

    @Test
    fun `sauvegarde en cours relue a l'identique`() {
        val running = Operation(BackupTarget("2026", "2026-10-18 Dolly", "Drone"), "2026-10-18T10:00:00.000Z", "carte-1", send = true)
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
