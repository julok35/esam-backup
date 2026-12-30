// L'appli s'ouvre avec ce que laisse une version 0.7 vraiment utilisée. Née du plantage au démarrage du 30 décembre 2026.
package fr.julok.esamsauvegarde

import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.provider.DocumentsContract
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import fr.julok.esamsauvegarde.send.SendOrderReceiver
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE)
class StartupFrom07Test {
    @get:Rule(order = 0)
    val fresh = FreshApp()

    @get:Rule(order = 1)
    val temporary = TemporaryFolder()

    @get:Rule(order = 2)
    val screen = createEmptyComposeRule()

    private val interrupted = """{"year":"2026","intervention":"2026-10-18 Dolly - Mont Granier","source":"Drone M30T",""" +
        """"startedAt":"2026-10-18T10:00:00.000Z","fingerprint":"abc","send":true,"olderSafe":false,"hashes":[],"order":"","sendWhileCopying":true}"""
    private val finished = interrupted.dropLast(1) +
        ""","cardId":"abc","batchAtMs":42,"complete":true,"saved":3,"older":1,"toSend":3,"sent":1,"sendFailed":1}"""

    /** Base de la version 1, telle que la 0.7 l'écrit : une ligne arrivée, une en attente, une en échec. */
    private fun writeQueue(file: File, blockedBy: String?) = SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
        db.execSQL("CREATE TABLE `batches` (`id` INTEGER NOT NULL, `title` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE TABLE `folders` (`id` INTEGER NOT NULL, `parentId` INTEGER, `name` TEXT NOT NULL, `driveId` TEXT, PRIMARY KEY(`id`))")
        db.execSQL(
            "CREATE TABLE `items` (`id` INTEGER NOT NULL, `batchId` INTEGER NOT NULL, `folderId` INTEGER NOT NULL, `name` TEXT NOT NULL, " +
                "`location` TEXT NOT NULL, `parts` TEXT NOT NULL, `size` INTEGER NOT NULL, `upload` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`attempts` INTEGER NOT NULL, `retryAtMs` INTEGER NOT NULL, `problem` TEXT, `lastPassDone` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE `settings` (`id` INTEGER NOT NULL, `allowMobileData` INTEGER NOT NULL, `paused` INTEGER NOT NULL, `runId` TEXT, " +
                "`blockedBy` TEXT, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        db.execSQL("INSERT INTO room_master_table VALUES(42, '0ba0d2fbd9acb59c7439242f4ba1b847')")
        db.execSQL("INSERT INTO batches VALUES(1, 'Dolly', 42)")
        db.execSQL("INSERT INTO folders VALUES(1, NULL, '2026', 'annee'), (2, 1, 'Drone', NULL)")
        for ((i, status) in listOf("SENT", "PENDING", "FAILED").withIndex()) {
            val name = "DJI_000$i.MP4"
            val uri = DocumentsContract.buildDocumentUriUsingTree(FakeDocuments.tree(SSD), "$SSD:ESAM/$name").toString()
            val fileId = if (status == "SENT") "\"f$i\"" else "null"
            val upload = """{"version":1,"runId":"","sourceUri":"$uri","name":"$name","mimeType":"video/mp4","parentId":"","startedAtMs":42,""" +
                """"minDurationMs":0,"allowMobileData":false,"size":5,"lastModified":1000,"sha256":"a$i","attemptId":"essai-$i",""" +
                """"sessionUri":null,"confirmedBytes":0,"fileId":$fileId}"""
            db.execSQL(
                "INSERT INTO items VALUES(?, 1, 2, ?, '2026 / Drone', ?, 5, ?, ?, 0, 0, ?, 0)",
                arrayOf<Any?>(i + 1, name, """[{"uri":"$uri","size":5}]""", upload, status, if (status == "FAILED") "Erreur" else null),
            )
        }
        db.execSQL("INSERT INTO settings VALUES(0, 1, 0, NULL, ?)", arrayOf<Any?>(blockedBy))
        db.version = 1
    }

    /** [essayFile] : fichier du SSD choisi un jour dans l'essai Drive. Android garde son autorisation, qui n'est pas celle d'un dossier. */
    private fun opens(
        essayFile: Boolean = false, cardChosen: Boolean = true, cardIn: Boolean = false, ssdIn: Boolean = true,
        operation: String? = null, blockedBy: String? = null, justUpdated: Boolean = false,
    ) {
        val app = RuntimeEnvironment.getApplication()
        FakeDocuments.install()
        if (cardIn) {
            FakeDocuments.volumes[CARD] = temporary.newFolder("carte").also { File(it, "DCIM").mkdirs(); File(it, "DCIM/A.MP4").writeBytes(ByteArray(9)) }
        }
        if (ssdIn) FakeDocuments.volumes[SSD] = temporary.newFolder("ssd").also { File(it, "ESAM/01 - Secours/2026").mkdirs() }
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        app.contentResolver.takePersistableUriPermission(FakeDocuments.tree(CARD), read)
        app.contentResolver.takePersistableUriPermission(FakeDocuments.tree(SSD), read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (essayFile) app.contentResolver.takePersistableUriPermission(DocumentsContract.buildDocumentUri(FakeDocuments.AUTHORITY, "$SSD:essai.MP4"), read)
        app.getSharedPreferences("essai-copie", 0).edit()
            .putString("carte", if (cardChosen) FakeDocuments.tree(CARD).toString() else null).putString("ssd", FakeDocuments.tree(SSD).toString()).commit()
        app.getSharedPreferences("sauvegarde", 0).edit().putString("operation", operation).putString("appareils", "Drone M30T\nKévin").commit()
        writeQueue(File(app.noBackupFilesDir, "envoi.db"), blockedBy)

        val crashes = CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        try {
            if (justUpdated) SendOrderReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
            ActivityScenario.launch(MainActivity::class.java).use {
                // Au-delà d'un passage des voyants et du bilan, qui regardent les supports toutes les quelques secondes.
                repeat(30) { Thread.sleep(100); screen.waitForIdle() }
            }
        } catch (e: Throwable) {
            crashes += e
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        assertEquals("l'appli s'est fermée", emptyList<Throwable>(), crashes)
        assertEquals("la file de la 0.7 est gardée", 3, QueueStore.opened?.state?.value?.items?.size)
    }

    @Test fun `carte debranchee et ancien fichier d'essai Drive`() = opens(essayFile = true)
    @Test fun `carte et SSD debranches, ancien fichier d'essai Drive`() = opens(essayFile = true, ssdIn = false)
    @Test fun `carte branchee et ancien fichier d'essai Drive`() = opens(essayFile = true, cardIn = true)
    @Test fun `carte debranchee`() = opens()
    @Test fun `carte et SSD debranches`() = opens(ssdIn = false)
    @Test fun `aucune carte choisie`() = opens(cardChosen = false)
    @Test fun `sauvegarde interrompue`() = opens(operation = interrupted)
    @Test fun `sauvegarde terminee, carte debranchee`() = opens(operation = finished)
    @Test fun `sauvegarde terminee, tout branche`() = opens(cardIn = true, operation = finished)
    @Test fun `sauvegarde terminee, SSD debranche`() = opens(cardIn = true, ssdIn = false, operation = finished)
    @Test fun `envoi arrete faute de SSD, SSD revenu`() = opens(blockedBy = SendJobService.SSD_AWAY)
    @Test fun `envoi arrete faute de SSD, toujours absent`() = opens(ssdIn = false, blockedBy = SendJobService.SSD_AWAY)
    @Test fun `juste apres la mise a jour`() = opens(justUpdated = true)

    @Test
    @Config(qualifiers = "w384dp-h832dp-notnight-xxxhdpi", fontScale = 2f)
    fun `de jour, police doublee`() = opens(operation = finished)

    @Test
    @Config(qualifiers = "w360dp-h780dp-night-xxxhdpi", fontScale = 1.3f)
    fun `de nuit, petite largeur, police agrandie`() = opens(cardIn = true, operation = interrupted)

    private companion object {
        const val CARD = "1234-ABCD"
        const val SSD = "SSD1-0001"
    }
}
