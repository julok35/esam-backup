// De bout en bout : une copie s'abîme sur le SSD, l'envoi le voit, la carte est sauvegardée de nouveau.
package fr.julok.esamsauvegarde

import android.app.Application
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import fr.julok.esamsauvegarde.backup.BackupJob
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.backup.Operation
import fr.julok.esamsauvegarde.backup.SdCard
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyService
import fr.julok.esamsauvegarde.copy.DeviceReader
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardState
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.backup.isoInstant
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.UploadConfig
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.QueueConfig
import fr.julok.esamsauvegarde.core.queue.QueueRunner
import fr.julok.esamsauvegarde.core.queue.QueueStatus
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettings
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.RunSession
import fr.julok.esamsauvegarde.send.QUEUE_CLOSED
import fr.julok.esamsauvegarde.send.QueueFeed
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendModel
import fr.julok.esamsauvegarde.send.SendUi
import fr.julok.esamsauvegarde.send.SsdSupport
import fr.julok.esamsauvegarde.send.failureGroups
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.random.Random
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** Compteur du système, absent ici : toute relecture compte comme venue du SSD. Le vrai téléphone doit le prouver lui-même. */
@Implements(DeviceReader::class, isInAndroidSdk = false)
class ShadowDeviceReader {
    @Implementation
    @Suppress("unused")
    fun bytesFromDevice(): Long? = Long.MAX_VALUE
}

private fun forgetQueue() = QueueStore::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

/** Une base que rien n'ouvre, comme sur un téléphone plein. */
internal fun closeQueue(context: Context) {
    File(context.noBackupFilesDir, "envoi.db").apply { deleteRecursively() }.mkdirs()
    forgetQueue()
}

/** La place est revenue. */
internal fun openQueue(context: Context) {
    File(context.noBackupFilesDir, "envoi.db").deleteRecursively()
    forgetQueue()
}

/** Imitation de Drive dans l'appli, sans réseau : garde les octets reçus et calcule leur empreinte. */
private class SmallDrive : Interceptor {
    class Item(val id: String, var name: String, val parent: String, val content: ByteArray?)
    private class Upload(val name: String, val parent: String, val total: Long, val received: Buffer = Buffer())

    val items = mutableListOf(Item("annee", "2026", "racine", null))
    private val uploads = HashMap<String, Upload>()

    val files get() = synchronized(this) { items.filter { it.content != null } }

    override fun intercept(chain: Interceptor.Chain): Response = synchronized(this) { answer(chain.request()) }

    private fun answer(request: Request): Response {
        val url = request.url
        val body = Buffer().also { request.body?.writeTo(it) }
        val id = url.pathSegments.last()
        return when (request.method to url.encodedPath.removeSuffix("/$id")) {
            "POST" to "/upload/drive/v3" -> {
                val json = JSONObject(body.readUtf8())
                uploads["envoi-${uploads.size}"] =
                    Upload(json.getString("name"), json.getJSONArray("parents").getString(0), request.header("X-Upload-Content-Length")!!.toLong())
                reply(request, 200, "", "https://www.googleapis.com/envoi?upload_id=envoi-${uploads.size - 1}")
            }
            "PUT" to "" -> {
                val upload = uploads.getValue(url.queryParameter("upload_id")!!)
                upload.received.writeAll(body)
                check(upload.received.size == upload.total)
                val file = Item("fichier-${items.size}", upload.name, upload.parent, upload.received.readByteArray())
                items += file
                reply(request, 200, describe(file).toString())
            }
            "POST" to "/drive/v3" -> {
                val json = JSONObject(body.readUtf8())
                val folder = Item("dossier-${items.size}", json.getString("name"), json.getJSONArray("parents").getString(0), null)
                items += folder
                reply(request, 200, describe(folder).toString())
            }
            "GET" to "/drive/v3" -> {
                val parent = Regex("'([^']+)' in parents").find(url.queryParameter("q")!!)?.groupValues?.get(1)
                val found = JSONArray(items.filter { it.parent == parent }.map(::describe))
                reply(request, 200, JSONObject().put("files", found).toString())
            }
            "GET" to "/drive/v3/files" -> reply(request, 200, describe(items.single { it.id == id }).toString())
            "PATCH" to "/drive/v3/files" -> {
                val item = items.single { it.id == id }
                item.name = JSONObject(body.readUtf8()).getString("name")
                reply(request, 200, describe(item).toString())
            }
            else -> error("Demande inattendue : ${request.method} ${url.encodedPath}")
        }
    }

    private fun describe(item: Item) = JSONObject().put("id", item.id).put("name", item.name).put("parents", JSONArray(listOf(item.parent))).apply {
        if (item.content == null) put("mimeType", DriveClient.FOLDER_TYPE)
        else put("mimeType", "video/mp4").put("size", item.content.size.toString()).put("sha256Checksum", sha256(item.content))
    }

    private fun reply(request: Request, code: Int, body: String, location: String? = null) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
        .apply { location?.let { header("Location", it) } }
        .body(body.toResponseBody("application/json".toMediaType())).build()
}

private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34], shadows = [ShadowFileCalls::class, ShadowDeviceReader::class],
    instrumentedPackages = ["fr.julok.esamsauvegarde.copy"],
)
class RecopyTest {
    @get:Rule(order = 0)
    val temporary = TemporaryFolder()

    @get:Rule(order = 1)
    val fresh = FreshApp()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val worker = Executors.newSingleThreadExecutor()
    private val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone")
    private val drive = SmallDrive()
    private val contents = (1..3).associate { "DJI_000$it.MP4" to Random(it).nextBytes(9_000 + it) }
    private val damagedName = "DJI_0003.MP4"
    private lateinit var disk: File
    private val folder get() = File(disk, "ESAM/" + target.path.joinToString("/"))
    private val queue get() = QueueStore.get(context)

    @Before
    fun plug() {
        FakeDocuments.install()
        val sd = File(temporary.root, "carte/DCIM").apply { mkdirs() }
        disk = temporary.newFolder("ssd")
        // Un support entièrement vide passe pour un support retiré.
        File(disk, "Autres photos").mkdirs()
        contents.forEach { (name, content) -> File(sd, name).apply { writeBytes(content) }.setLastModified(1_792_000_000_000) }
        FakeDocuments.volumes[CARD] = sd.parentFile!!
        FakeDocuments.volumes[SSD] = disk
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(FakeDocuments.tree(CARD), read)
        context.contentResolver.takePersistableUriPermission(FakeDocuments.tree(SSD), read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        CopyMemory(context).card = FakeDocuments.tree(CARD)
        CopyMemory(context).ssd = FakeDocuments.tree(SSD)
        DriveSettingsStore.get(context).update { DriveSettings(email = "essai@example.org", folder = DriveFolder("annee", "2026", null)) }
        onWorker { queue.clear() }
    }

    @After
    fun forget() {
        onWorker { queue.clear() }
        worker.shutdown()
        BackupMemory(context).operation = null
        DriveSettingsStore.get(context).update { DriveSettings() }
    }

    /** Room refuse de travailler sur le fil de l'écran. */
    private fun <T> onWorker(action: () -> T): T = try {
        worker.submit(Callable { action() }).get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    private class Session : RunSession {
        var outcome: RunOutcome? = null
        var text = ""
        override val runId = "essai"
        override fun message(text: String, needsAction: Boolean) = Unit
        override fun overall(value: Overall) = Unit
        override fun finish(outcome: RunOutcome, message: String) {
            this.outcome = outcome
            text = message
        }
        override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
        override fun log(event: String, data: Map<String, Any?>) = Unit
    }

    private fun inspect() =
        PreparedBackup.inspect(SdCard(context, FakeDocuments.tree(CARD)), SsdStore(context, FakeDocuments.tree(SSD)), System.currentTimeMillis())

    /** « Sauvegarder et envoyer », comme depuis l'onglet Carte. */
    private fun backup(whileCopying: Boolean): Session = onWorker {
        BackupMemory(context).operation = Operation(
            target, isoInstant(System.currentTimeMillis()), inspect().fingerprint.id, send = true, sendWhileCopying = whileCopying,
        )
        Session().also { BackupJob(context, it, CancelSignal()) { false }.run() }
    }

    /** Ce que fait SendJobService, avec un Drive imité : vrai moteur, vrais fichiers, puis le bilan de la carte. */
    private fun send(): String? = onWorker {
        val http = DriveClient.newHttpClient().newBuilder().addInterceptor(drive).build()
        val tokens = object : AccessTokens {
            override fun current() = "jeton"
            override fun invalidate(rejected: String) = Unit
        }
        val config = QueueConfig(
            retryBaseMs = 1, retryMaxMs = 5, pollMs = 5,
            upload = UploadConfig(backoffBaseMs = 1, backoffMaxMs = 5, checksumPollMs = 5, searchPauseMs = 1),
        )
        val journal = object : Journal {
            override fun log(event: String, data: Map<String, Any?>) = Unit
        }
        val outcome = QueueRunner(queue, SsdSupport(context), tokens, { _, _, _ -> }, journal, config) { http }.run()
        assertEquals(outcome.message, QueueStatus.FINISHED, outcome.status)
        BackupMemory(context).conclude(context, queue.state.value)
    }

    private fun recopied(whileCopying: Boolean, sameDate: Boolean) {
        val first = backup(whileCopying)
        assertEquals(first.text, RunOutcome.VERIFIED, first.outcome)
        assertEquals(3, queue.state.value.items.size)

        // Même taille : ni le nom, ni la taille, ni parfois la date ne montrent rien.
        val copy = File(folder, damagedName)
        val date = copy.lastModified()
        val damaged = copy.readBytes().also { it[100] = (it[100] + 1).toByte() }
        copy.writeBytes(damaged)
        copy.setLastModified(if (sameDate) date else date + 60_000)
        assertEquals(CardState.ONE_COPY, inspect().balance.state)

        val report = send().orEmpty()
        assertTrue(report, "Ne pas formater" in report)
        val failed = queue.state.value.items.single { it.status == ItemStatus.FAILED }
        assertEquals(damagedName, failed.name)
        assertFalse(failureGroups(listOf(failed)).single().canRetry)
        assertFalse("Jamais dans Drive sous le nom du vrai", drive.files.any { it.name == damagedName })
        assertEquals(CardState.INCOMPLETE, inspect().balance.state)

        // La consigne : garder la carte et refaire la sauvegarde. Rien d'autre.
        val again = backup(whileCopying)
        assertEquals(again.text, RunOutcome.VERIFIED, again.outcome)
        assertArrayEquals("Le SSD n'est jamais écrasé", damaged, copy.readBytes())
        assertArrayEquals(contents.getValue(damagedName), File(folder, "DJI_0003_2.MP4").readBytes())
        assertEquals("Les bons ne sont pas recopiés", contents.keys + "DJI_0003_2.MP4", folder.list()!!.toSet())
        assertEquals(CardState.ONE_COPY, inspect().balance.state)

        val done = send().orEmpty()
        assertTrue(done, "Deux copies vérifiées" in done)
        assertEquals(2, BackupMemory(context).operation?.safety?.copies)
        assertTrue(inspect().balance.toString(), inspect().balance.canFormat)
        contents.forEach { (name, content) ->
            assertEquals(name, 1, drive.files.count { it.content.contentEquals(content) })
        }
        val group = failureGroups(queue.state.value.items).single()
        assertTrue("L'écran ne demande plus de refaire la sauvegarde : ${group.advice}", group.settled)
        // Une troisième sauvegarde ne doit ni reprendre la bonne copie pour l'abîmée, ni recopier.
        val third = backup(whileCopying)
        assertTrue(third.text, "Rien de nouveau" in third.text)
        assertEquals(4, folder.list()!!.size)
    }

    @Test
    fun `copie abimee sans changer de date, refaire la sauvegarde suffit pour deux copies`() = recopied(whileCopying = false, sameDate = true)

    @Test
    fun `copie abimee avec une autre date, refaire la sauvegarde suffit pour deux copies`() = recopied(whileCopying = false, sameDate = false)

    @Test
    fun `copie abimee pendant un envoi mene avec la copie, refaire la sauvegarde suffit aussi`() = recopied(whileCopying = true, sameDate = true)

    /** Téléphone plein : la sauvegarde lancée avec envoi met quand même la carte sur le SSD, et le dit sans rien promettre. */
    private fun savedWithoutQueue(whileCopying: Boolean) {
        closeQueue(context)
        val session = backup(whileCopying)
        assertEquals(session.text, RunOutcome.VERIFIED, session.outcome)
        assertTrue(session.text, "Sauvegarde terminée" in session.text)
        assertTrue(session.text, QUEUE_CLOSED in session.text)
        assertTrue(session.text, "Ne pas formater la carte : une seule copie vérifiée" in session.text)
        assertFalse(session.text, "L'envoi vers Drive co" in session.text)
        contents.forEach { (name, content) -> assertArrayEquals(name, content, File(folder, name).readBytes()) }
        assertEquals(1, BackupMemory(context).operation?.safety?.copies)
        assertEquals(CardState.ONE_COPY, inspect().balance.state)
        assertNull("Aucun envoi annoncé", QueueFeed.state.value)
        openQueue(context)
    }

    private fun assertTwoCopies() {
        assertTrue(inspect().balance.toString(), inspect().balance.canFormat)
        contents.forEach { (name, content) -> assertEquals(name, 1, drive.files.count { it.content.contentEquals(content) }) }
    }

    @Test
    fun `file fermee, la carte va sur le SSD, puis Envoyer vers Drive suffit pour deux copies`() {
        savedWithoutQueue(whileCopying = false)
        assertTrue("Rien de nouveau" in backup(whileCopying = false).text)
        assertEquals(contents.keys, folder.list()!!.toSet())
        assertEquals(3, queue.state.value.items.size)
        assertTrue("Deux copies vérifiées" in send().orEmpty())
        assertTwoCopies()
    }

    @Test
    fun `file fermee pendant une copie qui devait envoyer aussitot, puis Choisir quoi envoyer suffit pour deux copies`() {
        savedWithoutQueue(whileCopying = true)
        SendModel.startChoosing(context)
        waitForSend { it.entries.isNotEmpty() }
        SendModel.chooseAll(true)
        SendModel.review(context)
        waitForSend { it.plan != null }
        onWorker { queue.add(checkNotNull(SendModel.state.value.plan), TargetFolder("annee", "2026"), System.currentTimeMillis()) }
        assertEquals(3, queue.state.value.items.size)
        assertEquals(CardState.ONE_COPY, inspect().balance.state)
        send()
        assertTwoCopies()
    }

    @Test
    fun `file rouverte pendant la copie, l'envoi est prepare a la fin`() {
        closeQueue(context)
        val session = onWorker {
            BackupMemory(context).operation = Operation(
                target, isoInstant(System.currentTimeMillis()), inspect().fingerprint.id, send = true, sendWhileCopying = true,
            )
            // La place revient juste après le départ de la copie.
            val opening = object : RunSession by Session() {
                var text = ""
                override fun log(event: String, data: Map<String, Any?>) {
                    if (event == "backup_plan") openQueue(context)
                }
                override fun finish(outcome: RunOutcome, message: String) {
                    text = message
                }
            }
            opening.also { BackupJob(context, it, CancelSignal()) { false }.run() }.text
        }
        assertFalse(session, QUEUE_CLOSED in session)
        assertEquals(3, queue.state.value.items.size)
        assertTrue("Deux copies vérifiées" in send().orEmpty())
        assertTwoCopies()
    }

    @Test
    fun `file ouverte mais qui n'enregistre plus, la copie part et l'envoi n'est pas promis`() {
        onWorker { queue.updateSettings { it.copy(paused = true) } }
        SQLiteDatabase.openDatabase(File(context.noBackupFilesDir, "envoi.db").path, null, SQLiteDatabase.OPEN_READWRITE)
            .use { it.execSQL("DROP TABLE settings") }
        BackupMemory(context).operation = Operation(target, isoInstant(System.currentTimeMillis()), "carte", send = true)
        BackupModel.resume(context)
        val limit = System.nanoTime() + 20_000_000_000
        while (BackupModel.state.value.error == null && System.nanoTime() < limit) Thread.sleep(5)
        assertEquals(CopyService::class.java.name, shadowOf(context as Application).nextStartedService?.component?.className)
        assertTrue("${BackupModel.state.value}", BackupModel.state.value.error.orEmpty().startsWith("La copie continue"))
        assertNull(BackupModel.state.value.departure)
        assertTrue(BackupModel.state.value.sendBlocked)
        openQueue(context)
    }

    private fun waitForSend(ready: (SendUi) -> Boolean) {
        val limit = System.nanoTime() + 20_000_000_000
        while (SendModel.state.value.let { it.busy != null || !ready(it) }) {
            check(System.nanoTime() < limit) { "Rien ne vient : ${SendModel.state.value}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private companion object {
        const val CARD = "1234-ABCD"
        const val SSD = "SSD1-0001"
    }
}
