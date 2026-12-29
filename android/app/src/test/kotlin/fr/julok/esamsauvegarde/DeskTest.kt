/* Rangement dans Drive, du vrai écran jusqu'à un faux Drive, et effet sur le bilan de la carte. */
package fr.julok.esamsauvegarde

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.Operation
import fr.julok.esamsauvegarde.backup.WithdrawnStore
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveOrganizer
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.desk.DeskDrive
import fr.julok.esamsauvegarde.desk.DeskModel
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.send.QueueStore
import java.io.File
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class DeskTest {
    private class Entry(val id: String, var name: String, var parent: String, val folder: Boolean, val sent: Boolean, var trashed: Boolean = false) {
        val sha = id.first().code.toString(16).repeat(32)
    }

    private val entries = Collections.synchronizedMap(
        listOf(
            Entry("annee", "2026", "racine", folder = true, sent = false),
            Entry("vieux", "2025", "racine", folder = true, sent = false),
            Entry("dolly", "2026-10-18 Dolly et Max - Mont Granier", "annee", folder = true, sent = false),
            Entry("rex", "2026-08-02 Rex - Chamrousse", "annee", folder = true, sent = false),
            Entry("a1", "DJI_0001_W.MP4", "dolly", folder = false, sent = true),
            Entry("b2", "DJI_0002_W.MP4", "dolly", folder = false, sent = true),
            Entry("c3", "Photo de Paul.JPG", "dolly", folder = false, sent = false),
        ).associateByTo(LinkedHashMap()) { it.id },
    )

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer(request)
        }
        start()
    }

    @get:Rule
    val screen = createAndroidComposeRule<MainActivity>()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val queue by lazy { runBlocking(Dispatchers.IO) { QueueStore.get(context) } }
    private val before = DeskModel.connect
    private val settingsBefore by lazy { DriveSettingsStore.get(context).settings.value }

    @Before
    fun connect() {
        val tokens = object : AccessTokens {
            override fun current() = "jeton"
            override fun invalidate(rejected: String) = Unit
        }
        val http = DriveClient.newHttpClient()
        val client = DriveClient(tokens, server.url("/")) { http }
        DeskModel.connect = { DeskDrive(client, DriveOrganizer(client, tokens, server.url("/")) { http }) }
        DeskModel.cancelMove()
        DeskModel.home()
        settingsBefore // Lu avant d'être changé, pour être rendu tel quel aux essais suivants.
        DriveSettingsStore.get(context).update {
            it.copy(email = "essai@example.org", folder = DriveFolder("annee", "2026", "d"), favorites = emptyList(), recents = emptyList())
        }
        runBlocking(Dispatchers.IO) { queue.clear() }
    }

    @After
    fun close() {
        DeskModel.connect = before
        DriveSettingsStore.get(context).update { settingsBefore }
        runBlocking(Dispatchers.IO) { queue.clear() }
        server.close()
    }

    @Test
    fun `ranger, de l'onglet Envoi au dossier de destination`() {
        openDesk()
        shot("rangement-1-accueil")
        tap("2026")
        waitFor("Dolly et Max")
        tap("Dolly et Max")
        waitFor("Pas envoyé par l'appli")
        shot("rangement-2-dossier")

        tap("DJI_0001_W.MP4")
        waitFor("Mettre à la corbeille, 1 fichier")
        shot("rangement-3-fichier-coche")
        tap("Renommer")
        screen.onNode(hasSetTextAction()).performTextClearance()
        screen.onNode(hasSetTextAction()).performTextInput("Treuillage Dolly")
        tap("Renommer ce fichier")
        waitFor("Nouveau nom : « Treuillage Dolly.MP4 »")
        assertEquals("Treuillage Dolly.MP4", entries.getValue("a1").name)

        tap("Tout sélectionner")
        waitFor("Mettre à la corbeille, 2 fichiers")
        screen.onNode(contains("Renommer")).assertIsNotEnabled()
        tap("Déplacer")
        waitFor("Déplacer ici, 2 fichiers")
        // Le fichier d'un collègue ne se coche pas, et ne part pas avec les autres.
        screen.onNodeWithContentDescription("Retour").performClick()
        waitFor("Rex - Chamrousse")
        tap("Rex - Chamrousse")
        waitFor("Aucun sous-dossier ici.")
        shot("rangement-4-arrivee")
        tap("Déplacer ici, 2 fichiers")
        waitFor("2 fichiers déplacés.")
        assertEquals(listOf("rex", "rex", "dolly"), listOf("a1", "b2", "c3").map { entries.getValue(it).parent })

        tap("Garder en favori")
        screen.waitUntil(WAIT_MS) { DriveSettingsStore.get(context).settings.value.favorites.isNotEmpty() }
        tap("Nouveau dossier")
        screen.onNode(hasSetTextAction()).performTextInput("Jour 2")
        tap("Créer ce dossier")
        waitFor("Rien de visible ici.")
        // Relu comme à la prochaine ouverture : favori et dossiers récents sont gardés.
        val settings = DriveSettingsStore.get(context).settings.value
        assertEquals(listOf("rex"), settings.favorites.map { it.id })
        assertEquals(listOf("Jour 2", "2026-08-02 Rex - Chamrousse", "2026-10-18 Dolly et Max - Mont Granier"), settings.recents.map { it.name })
    }

    @Test
    fun `corbeille, la carte repasse a une seule copie avant la demande a Google`() {
        val shas = listOf("a1", "b2").map { entries.getValue(it).sha }
        runBlocking(Dispatchers.IO) {
            queue.updateSettings { it.copy(paused = true) }
            val files = listOf("a1", "b2").map { PlannedFile(listOf("Dolly"), "$it.MP4", listOf(SourcePart("content://$it", 5)), 5, 0, "video/mp4") }
            queue.add(SendPlan("Essai", files), TargetFolder("annee", "2026"), 77)
            queue.state.value.items.forEachIndexed { i, item ->
                queue.modify(item.id) { it.copy(status = ItemStatus.SENT, upload = it.upload.copy(sha256 = shas[i], fileId = listOf("a1", "b2")[i])) }
            }
        }
        val memory = BackupMemory(context)
        memory.operation = Operation(
            BackupTarget("2026", "Dolly", "Drone"), "2026-10-18T10:00:00.000Z", "carte", send = true, olderSafe = false,
            safety = CardSafety(complete = true, saved = 2, toSend = 2, sent = 2), batchAtMs = 77, hashes = shas.toSet(),
        )
        assertEquals(2, memory.operation?.safety?.copies)
        openDesk()
        tap("2026")
        waitFor("Dolly et Max")
        tap("Dolly et Max")
        waitFor("DJI_0002_W.MP4")
        tap("DJI_0002_W.MP4")
        waitFor("Mettre à la corbeille, 1 fichier")

        // Un travail en cours : rien ne bouge dans Drive.
        val run = checkNotNull(RunHub.start(context, RunKind.QUEUE, "Envoi"))
        waitFor("Un travail est en cours")
        screen.onNode(contains("Mettre à la corbeille, 1 fichier")).assertIsNotEnabled()
        run.finish(RunOutcome.VERIFIED, "Fini")
        screen.waitUntil(WAIT_MS) { RunHub.runs.value.active.isEmpty() }
        screen.onNode(contains("Mettre à la corbeille, 1 fichier")).assertIsEnabled()

        tap("Mettre à la corbeille, 1 fichier")
        waitFor("repasse à « Ne pas formater »")
        shot("rangement-5-corbeille")
        safetyAtTrash = null
        screen.onAllNodes(contains("Mettre à la corbeille", exact = true)).onLast().performClick()
        waitFor("1 fichier mis à la corbeille de Drive.")
        assertTrue(entries.getValue("b2").trashed)
        assertEquals("bilan corrigé avant la demande", 1, safetyAtTrash?.copies)
        assertEquals(1, memory.operation?.safety?.sent)
        assertTrue(memory.operation?.safety?.advice.orEmpty().startsWith("Ne pas formater"))
        assertEquals(setOf(shas[1]), WithdrawnStore(context).hashes)
        assertEquals(listOf("a1.MP4"), queue.state.value.items.map { it.name })

        // Renvoyé et vérifié plus tard : il compte de nouveau.
        WithdrawnStore(context).restore(listOf(shas[1]))
        assertTrue(WithdrawnStore(context).hashes.isEmpty())
    }

    @Volatile private var safetyAtTrash: CardSafety? = null

    private fun openDesk() {
        tap("Envoi")
        waitFor("Ranger dans Drive")
        tap("Ranger dans Drive")
        waitFor("Dossier de l'année")
    }

    private fun tap(text: String) {
        val list = screen.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes()
        val exact = screen.onAllNodes(contains(text, exact = true)).fetchSemanticsNodes().isNotEmpty()
        if (!exact && screen.onAllNodes(contains(text)).fetchSemanticsNodes().isEmpty() && list.isNotEmpty()) {
            screen.onNode(hasScrollToNodeAction()).performScrollToNode(contains(text))
        }
        screen.onAllNodes(contains(text, exact)).onLast().performClick()
    }

    private fun waitFor(text: String) = try {
        screen.waitUntil(WAIT_MS) { screen.onAllNodes(contains(text)).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: Throwable) {
        shot("echec")
        throw AssertionError("« $text » jamais affiché : ${DeskModel.state.value}", e)
    }

    /** L'écran met des espaces insécables : le test écrit des espaces simples. */
    private fun contains(text: String, exact: Boolean = false) = SemanticsMatcher("contient « $text »") { node ->
        val shown = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text.replace('\u00A0', ' ') }
        shown.any { if (exact) it == text else text in it }
    }

    private fun shot(name: String) {
        screen.waitForIdle()
        val folder = File(System.getProperty("esam.captures") ?: return).apply { mkdirs() }
        File(folder, "$name.png").outputStream().use {
            screen.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun answer(request: RecordedRequest): MockResponse {
        val id = request.url.pathSegments.last()
        if (id == "files" && request.method == "GET") {
            val parent = Regex("'([^']+)' in parents").find(request.url.queryParameter("q")!!)!!.groupValues[1]
            return json(JSONObject().put("files", JSONArray(entries.values.filter { it.parent == parent && !it.trashed }.map(::describe))))
        }
        val change = request.body?.utf8()?.ifEmpty { null }?.let(::JSONObject)
        if (id == "files") {
            val entry = Entry("nouveau", change!!.getString("name"), change.getJSONArray("parents").getString(0), folder = true, sent = false)
            entries[entry.id] = entry
            return json(describe(entry))
        }
        val entry = entries[id] ?: return MockResponse(code = 404, body = "{}")
        if (request.method == "PATCH" && change != null) {
            if (change.has("name")) entry.name = change.getString("name")
            if (change.optBoolean("trashed")) {
                safetyAtTrash = BackupMemory(context).operation?.safety
                entry.trashed = true
            }
            request.url.queryParameter("addParents")?.let { entry.parent = it }
        }
        return json(describe(entry))
    }

    private fun describe(entry: Entry) = JSONObject().apply {
        put("id", entry.id).put("name", entry.name).put("driveId", "d").put("parents", JSONArray(listOf(entry.parent))).put("trashed", entry.trashed)
        put("mimeType", if (entry.folder) DriveClient.FOLDER_TYPE else "video/mp4").put("capabilities", JSONObject())
        if (!entry.folder) put("sha256Checksum", entry.sha).put("size", "4200000000")
        if (entry.sent) put("appProperties", JSONObject().put("esamEssai", "essai"))
    }

    private fun json(body: JSONObject) = MockResponse(body = body.toString())

    private companion object {
        const val WAIT_MS = 20_000L
    }
}
