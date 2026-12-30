package fr.julok.esamsauvegarde.core.drive

import java.util.Collections
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DriveOrganizerTest {
    private class Entry(
        val id: String, var name: String, var parent: String, val sent: Boolean = true, val folder: Boolean = false,
        var trashed: Boolean = false, val sha: String? = "ab".repeat(32), val rights: String = "",
    )

    private val entries = Collections.synchronizedMap(linkedMapOf<String, Entry>())
    private val writes = Collections.synchronizedList(mutableListOf<RecordedRequest>())
    private val queries = Collections.synchronizedList(mutableListOf<String>())
    @Volatile private var onPatch: (Entry) -> MockResponse? = { null }

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.pathSegments.last()
                if (path == "files") {
                    val query = request.url.queryParameter("q")!!.also { queries += it }
                    val parent = Regex("'([^']+)' in parents").find(query)?.groupValues?.get(1)
                    val found = entries.values.filter { (parent == null || it.parent == parent) && !it.trashed }
                    return json("""{"files":[${found.joinToString(",") { describe(it) }}]}""")
                }
                val entry = entries[path] ?: return error(404, "notFound")
                if (request.method != "PATCH") return json(describe(entry))
                writes += request
                val change = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
                val refused = onPatch(entry)
                if (refused != null && refused.code >= 400) return refused
                change["name"]?.let { entry.name = it.jsonPrimitive.content }
                change["trashed"]?.let { entry.trashed = it.jsonPrimitive.content == "true" }
                request.url.queryParameter("addParents")?.let {
                    assertEquals(entry.parent, request.url.queryParameter("removeParents"))
                    entry.parent = it
                }
                return refused ?: json("""{"id":"${entry.id}"}""")
            }
        }
        start()
    }
    private val tokens = object : AccessTokens {
        override fun current() = "jeton"
        override fun invalidate(rejected: String) = Unit
    }
    private val http = DriveClient.newHttpClient()
    private val client = DriveClient(tokens, server.url("/")) { http }
    private val organizer = DriveOrganizer(client, tokens, server.url("/")) { http }

    init {
        listOf(
            Entry("a", "Interv A", "annee", folder = true, sent = false), Entry("b", "Interv B", "annee", folder = true, sent = false),
            Entry("f1", "DJI_1.MP4", "a"), Entry("f2", "DJI_2.MP4", "a", sha = "cd".repeat(32)),
            Entry("autre", "Collegue.MP4", "a", sent = false),
        ).forEach { entries[it.id] = it }
    }

    @After
    fun close() = server.close()

    @Test
    fun `parcourir montre les dossiers d'abord et ce qui est modifiable`() {
        entries["sous"] = Entry("sous", "Jour 2", "a", folder = true, sent = false)
        val shown = organizer.browse("a", "d")
        assertEquals(listOf("Jour 2", "Collegue.MP4", "DJI_1.MP4", "DJI_2.MP4"), shown.map { it.name })
        assertEquals(listOf("f1", "f2"), shown.filter { it.sent }.map { it.id })
        organizer.search(" l'Alpe ", "d")
        assertEquals("name contains 'l\\'Alpe' and trashed = false", queries.last())
        assertTrue(organizer.search("  ", "d").isEmpty())
        assertEquals(2, queries.size)
    }

    @Test
    fun `renommer garde l'extension et nettoie le nom`() {
        assertEquals("Dolly treuil.MP4", organizer.rename("f1", " Dolly  treuil "))
        assertEquals("Dolly.MP4", organizer.rename("f1", "Dolly.mp4"))
        assertEquals("Dolly.MP4", entries.getValue("f1").name)
        assertEquals("Vol 2. fin.MP4", organizer.rename("f1", "Vol 2. fin"))
        assertEquals("true", writes.last().url.queryParameter("supportsAllDrives"))
    }

    @Test
    fun `renommer refuse un nom vide ou deja pris, sans rien envoyer`() {
        assertRefused("Donnez un nom") { organizer.rename("f1", " .mp4 ") }
        assertRefused("existe déjà") { organizer.rename("f1", "dji_2") }
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `fichier marque abime, il garde sa marque, et personne d'autre ne la prend`() {
        entries["faux"] = Entry("faux", "DJI_3 (abîmé, ne pas utiliser).MP4", "a")
        assertRefused("abîmé") { organizer.rename("faux", "DJI_3") }
        assertRefused("réservé") { organizer.rename("f1", "DJI_1 (abîmé, ne pas utiliser)") }
        assertTrue(writes.isEmpty())
        assertEquals(1, organizer.move(listOf("faux"), client.getItem("b")).done)
        assertEquals("b" to "DJI_3 (abîmé, ne pas utiliser).MP4", entries.getValue("faux").let { it.parent to it.name })
    }

    @Test
    fun `un dossier et un fichier d'un collegue ne sont jamais modifies`() {
        assertRefused("dossier") { organizer.rename("a", "X") }
        assertRefused("pas envoyé par l'appli") { organizer.rename("autre", "X") }
        val ids = listOf("a", "autre")
        assertEquals(0, organizer.move(ids, client.getItem("b")).done)
        var warned = 0
        val report = organizer.trash(ids) { warned++ }
        assertEquals(0, report.done)
        assertEquals(2, report.problems.size)
        assertEquals(0, warned)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `deplacer quitte l'ancien dossier, et un nom pris n'arrete que ce fichier`() {
        entries["pris"] = Entry("pris", "dji_1.mp4", "b", sent = false)
        val report = organizer.move(listOf("f1", "f2"), client.getItem("b"))
        assertEquals(1, report.done)
        assertTrue(report.problems.single().startsWith("DJI_1.MP4 : un élément du même nom"))
        assertEquals("a", entries.getValue("f1").parent)
        assertEquals("b", entries.getValue("f2").parent)
        // Déjà arrivé : rien à refaire.
        assertEquals(1, organizer.move(listOf("f2"), client.getItem("b")).done)
        assertEquals(1, writes.size)
    }

    @Test
    fun `deux fichiers du meme nom ne finissent pas dans le meme dossier`() {
        entries["f3"] = Entry("f3", "DJI_1.MP4", "autre-dossier")
        assertEquals(1, organizer.move(listOf("f1", "f3"), client.getItem("b")).done)
    }

    @Test
    fun `corbeille annoncee avant la demande, meme si la reponse se perd`() {
        val withdrawn = mutableListOf<String?>()
        onPatch = { MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() }
        val report = organizer.trash(listOf("f1", "f2")) {
            assertFalse(entries.getValue(it.id).trashed)
            withdrawn += it.sha256
        }
        assertEquals(0, report.done)
        // Arrêt au premier : le second n'est ni annoncé ni touché.
        assertEquals(listOf<String?>("ab".repeat(32)), withdrawn)
        assertTrue(entries.getValue("f1").trashed)
        assertFalse(entries.getValue("f2").trashed)
        assertTrue(report.problems.single().contains("arrêté"))
    }

    @Test
    fun `droit manquant connu d'avance, aucune copie decomptee`() {
        entries["x"] = Entry("x", "X.MP4", "a", rights = """"canTrash":false,"canMoveItemWithinDrive":false,"canRename":false""")
        entries["y"] = Entry("y", "Y.MP4", "a", sha = null)
        var warned = 0
        val report = organizer.trash(listOf("x", "y")) { warned++ }
        assertTrue(report.problems[0].contains("Gestionnaire de contenu"))
        assertTrue(report.problems[1].contains("contrôle encore"))
        assertRefused("pas le droit") { organizer.rename("x", "Z") }
        assertEquals(0, organizer.move(listOf("x"), client.getItem("b")).done)
        assertEquals(0, warned)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `refus de Drive explique, les fichiers suivants continuent`() {
        onPatch = { if (it.id == "f1") error(403, "insufficientFilePermissions") else null }
        val report = organizer.trash(listOf("f1", "disparu", "f2")) {}
        assertEquals(1, report.done)
        assertTrue(report.problems[0].contains("Gestionnaire de contenu"))
        assertTrue(report.problems[1].contains("introuvable"))
        assertTrue(entries.getValue("f2").trashed)
    }

    @Test
    fun `rappel du dossier de l'annee`() {
        assertTrue(yearFolderReminder("2026", 2027)!!.contains("« 2027 »"))
        listOf("2027", "2028", "Secours", "2026 essais").forEach { assertEquals(null, yearFolderReminder(it, 2027)) }
    }

    @Test
    fun `intervention du 31 decembre envoyee en janvier, l'autre annee est signalee`() {
        val text = yearFolderMismatch("2027", 2026)!!
        assertTrue(text, text.contains("« 2027 »") && text.contains("« 2026 »"))
        listOf("2026", " 2026 ", "Secours", "2027 essais").forEach { assertEquals(null, yearFolderMismatch(it, 2026)) }
    }

    private fun assertRefused(text: String, action: () -> Unit) {
        try {
            action()
        } catch (e: DriveException) {
            assertTrue(e.userMessage, e.userMessage.contains(text))
            return
        }
        fail("Refus attendu")
    }

    private fun describe(entry: Entry) = entry.run {
        val type = if (folder) DriveClient.FOLDER_TYPE else "video/mp4"
        val mark = if (sent) ""","appProperties":{"${DriveClient.ATTEMPT_KEY}":"essai"}""" else ""
        val hash = sha?.let { ""","sha256Checksum":"$it"""" }.orEmpty()
        """{"id":"$id","name":"$name","mimeType":"$type","driveId":"d","parents":["$parent"],"trashed":$trashed,"capabilities":{$rights}$mark$hash}"""
    }

    private fun json(body: String) = FakeDrive.json(body)
    private fun error(code: Int, reason: String) = FakeDrive.error(code, reason)
}
