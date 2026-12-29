package fr.julok.esamsauvegarde.core.drive

import fr.julok.esamsauvegarde.core.drive.FakeDrive.Companion.error
import fr.julok.esamsauvegarde.core.drive.FakeDrive.Companion.lostAnswer
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.ProgressListener
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveUploadTest {
    private val content = Random(7).nextBytes(3 * 1024 * 1024 + 123)
    private val drive = FakeDrive()
    private val source = MemorySource(content)
    private val store = TextStore()
    private val tokens = FakeTokens(drive)
    private val journal = MemoryJournal()
    private val control = UploadControl()
    private val http = DriveClient.newHttpClient()
    private val said = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val phases = linkedSetOf<Phase>()
    private var config = UploadConfig(
        backoffBaseMs = 1, backoffMaxMs = 5, maxStallMs = 20_000, checksumWaitMs = 60, checksumPollMs = 5,
        searchAttempts = 2, searchPauseMs = 1, bufferSize = 64 * 1024, finalAnswerTimeoutMs = 5_000,
    )
    private val first = UploadState(
        runId = "essai", sourceUri = "content://ssd/1", name = "DJI_0001.MP4", mimeType = "video/mp4",
        parentId = "dossier-secret", startedAtMs = 1,
    )

    /** Règles valables pour tous les scénarios, y compris les échecs. */
    @After
    fun checkGeneralRules() {
        val seen = drive.requests.toList()
        assertTrue("Méthode interdite", seen.all { it.method in setOf("GET", "POST", "PUT") })
        seen.filter { it.url.encodedPath.contains("/files") }.forEach {
            assertEquals(it.url.encodedPath, "true", it.url.queryParameter("supportsAllDrives"))
        }
        seen.filter { it.method == "GET" && it.url.encodedPath == "/drive/v3/files" }.forEach {
            assertEquals("true", it.url.queryParameter("includeItemsFromAllDrives"))
        }
        val written = (journal.lines + said).joinToString("\n")
        val secrets = listOf("jeton", "dossier-secret", "upload_id", "session-", "fichier-", "content://", "secret") +
            store.history.map { it.attemptId } + drive.url.port.toString()
        secrets.forEach { assertFalse("« $it » dans le journal", written.contains(it)) }
        store.history.forEach { state -> assertFalse(state.toString().contains("upload_id")) }
        http.dispatcher.executorService.shutdown()
        drive.close()
    }

    private fun upload(
        state: UploadState = store.load() ?: first,
        control: UploadControl = this.control,
        progress: ProgressListener = ProgressListener { phase, _, _ -> phases += phase },
    ) = DriveUpload(
        source, store, tokens, control, progress, journal, { said += it }, config, drive.url,
    ) { http }.run(state)

    private fun assertComplete(result: UploadResult) {
        assertEquals(result.message, UploadStatus.VERIFIED, result.status)
        assertArrayEquals(source.content, drive.files.values.last().content)
        assertNull("L'état est effacé après la réussite", store.text)
    }

    private fun dataRequests() = drive.requests.filter { it.contentRange?.matches(Regex("bytes \\d+-.*")) == true }

    @Test
    fun `envoi complet en une seule requete`() {
        val states = mutableListOf<UploadState?>()
        drive.onData += { _, _ -> states += store.load(); null }

        assertComplete(upload())

        assertEquals(listOf("bytes 0-${content.size - 1}/${content.size}"), dataRequests().map { it.contentRange })
        assertNotNull("Adresse de session enregistrée avant le premier octet", states.single()?.sessionUri)
        assertTrue(phases.containsAll(listOf(Phase.HASH, Phase.UPLOAD)))
        assertEquals("dossier-secret", drive.files.values.single().parent)
    }

    @Test
    fun `fichier vide`() {
        source.content = ByteArray(0)
        assertComplete(upload())
    }

    @Test
    fun `coupure au milieu puis reprise au bon octet`() {
        val kept = 1_234_567
        drive.onData += { session, body -> session.received.write(body, 0, kept); lostAnswer() }

        assertComplete(upload())

        assertEquals("bytes $kept-${content.size - 1}/${content.size}", dataRequests()[1].contentRange)
        assertEquals((content.size - kept).toLong(), dataRequests()[1].bodySize)
        assertEquals("Une seule session", 1, drive.sessions.size)
        assertTrue(store.history.any { it.confirmedBytes == kept.toLong() })
    }

    @Test
    fun `connexion fermee pendant l'emission du corps`() {
        drive.cutsInsideBody = 1
        val asked = CountDownLatch(1)
        // La coupure dure jusqu'à la première phrase d'attente affichée.
        val worker = thread {
            while (said.toList().none { it.startsWith("Réseau coupé") }) Thread.sleep(1)
            drive.cutsInsideBody = 0
            asked.countDown()
        }
        assertComplete(upload())
        worker.join()
        assertTrue(asked.await(1, TimeUnit.SECONDS))
        assertTrue(journal.lines.any { it.startsWith("network_error") })
    }

    @Test
    fun `308 sans Range repart de zero dans la meme session`() {
        drive.onData += { _, _ -> lostAnswer() }

        assertComplete(upload())

        assertEquals(2, dataRequests().size)
        assertTrue(dataRequests().all { it.contentRange!!.startsWith("bytes 0-") })
        assertEquals(1, drive.sessions.size)
    }

    @Test
    fun `308 apres le dernier octet n'est pas une fin`() {
        drive.onData += { session, body -> session.received.write(body, 0, 500_000); drive.status(session) }

        assertComplete(upload())

        assertTrue(dataRequests()[1].contentRange!!.startsWith("bytes 500000-"))
    }

    @Test
    fun `tout est recu mais pas termine puis termine`() {
        drive.onData += { session, body -> session.received.write(body); drive.status(session) }
        drive.onQuestion += { session -> drive.status(session) }
        drive.onQuestion += { session -> drive.finish(session); null }

        assertComplete(upload())

        assertEquals("Aucun octet renvoyé", 1, dataRequests().size)
    }

    @Test
    fun `reponse finale perdue puis 200 a la question`() {
        drive.onData += { session, body -> session.received.write(body); drive.finish(session); lostAnswer() }

        assertComplete(upload())

        assertEquals(1, dataRequests().size)
        assertEquals(1, drive.files.size)
    }

    @Test
    fun `session expiree avec fichier deja termine`() {
        drive.onData += { session, body ->
            session.received.write(body)
            drive.finish(session)
            session.expired = true
            lostAnswer()
        }
        drive.onQuestion += { error(410, "gone") }

        assertComplete(upload())

        assertEquals("Pas de doublon", 1, drive.files.size)
        assertEquals(1, drive.sessions.size)
    }

    @Test
    fun `session expiree sans fichier termine recommence ce fichier`() {
        drive.onData += { session, body ->
            session.received.write(body, 0, 1_000_000)
            session.expired = true
            lostAnswer()
        }

        assertComplete(upload())

        assertEquals(2, drive.sessions.size)
        assertTrue(dataRequests()[1].contentRange!!.startsWith("bytes 0-"))
        assertEquals(1, drive.files.size)
    }

    @Test
    fun `sessions toujours perdues arretent l'envoi`() {
        repeat(20) { drive.onData += { session, _ -> session.expired = true; error(404, "notFound") } }

        assertEquals(UploadStatus.ACTION_REQUIRED, upload().status)

        assertEquals(1 + config.maxLostSessions, drive.sessions.size)
        assertNotNull(store.text)
    }

    @Test
    fun `401 en cours d'envoi renouvelle le jeton et reprend`() {
        drive.onData += { session, body ->
            session.received.write(body, 0, 2_000_000)
            drive.validToken = "jeton-2"
            lostAnswer()
        }

        assertComplete(upload())

        assertEquals(1, tokens.renewals)
        assertTrue(dataRequests()[1].contentRange!!.startsWith("bytes 2000000-"))
        assertEquals("jeton-2", drive.requests.last().token)
    }

    @Test
    fun `jeton refuse malgre le renouvellement demande Julok`() {
        drive.validToken = "autre"
        tokens.renewalWorks = false

        assertEquals(UploadStatus.AUTHORIZATION_REQUIRED, upload().status)
        assertTrue(drive.requests.size < 10)
    }

    @Test
    fun `autorisation retiree pendant l'envoi garde l'etat`() {
        drive.onData += { session, body ->
            session.received.write(body, 0, 100_000)
            tokens.needsUser = true
            lostAnswer()
        }
        assertEquals(UploadStatus.AUTHORIZATION_REQUIRED, upload().status)

        tokens.needsUser = false
        assertComplete(upload())
        assertTrue(dataRequests().last().contentRange!!.startsWith("bytes 100000-"))
    }

    @Test
    fun `429 et 5xx sont reessayes`() {
        drive.onOpen += { error(429, "rateLimitExceeded") }
        drive.onOpen += { error(403, "userRateLimitExceeded") }
        drive.onOpen += { MockResponse.Builder().code(503).body("<html>").build() }
        drive.onData += { session, body -> session.received.write(body, 0, 10_000); error(500, "backendError") }
        drive.onQuestion += { error(502, "backendError") }

        assertComplete(upload())

        assertTrue(dataRequests()[1].contentRange!!.startsWith("bytes 10000-"))
    }

    @Test
    fun `erreur temporaire sans fin s'arrete en gardant l'etat`() {
        config = config.copy(maxStallMs = 50)
        repeat(1_000) { drive.onOpen += { error(503, "backendError") } }

        assertEquals(UploadStatus.STALLED, upload().status)
        assertNotNull(store.text)
    }

    @Test
    fun `Drive plein n'est pas reessaye`() {
        drive.onOpen += { error(403, "storageQuotaExceeded") }

        val result = upload()

        assertEquals(UploadStatus.ACTION_REQUIRED, result.status)
        assertTrue(result.message.startsWith("Drive plein"))
        assertEquals(1, drive.requests.size)
        assertComplete(upload())
    }

    @Test
    fun `Drive partage plein pendant l'envoi`() {
        drive.onData += { _, _ -> error(403, "teamDriveFileLimitExceeded") }

        val result = upload()

        assertEquals(UploadStatus.ACTION_REQUIRED, result.status)
        assertTrue(result.message.contains("Drive partagé plein"))
        assertEquals(1, dataRequests().size)
    }

    @Test
    fun `SSD debranche pendant l'envoi puis reprise`() {
        source.unplugAt = 1_500_000

        val result = upload()

        assertEquals(UploadStatus.SOURCE_LOST, result.status)
        assertTrue(result.message.startsWith("SSD débranché"))
        assertFalse(journal.lines.any { it.startsWith("network_error") })
        assertNotNull(store.load()?.sessionUri)

        // Au rebranchement, Drive annonce ce qu'il a gardé de la première requête.
        assertEquals(UploadStatus.SOURCE_LOST, upload().status)
        source.unplugged = false
        source.unplugAt = null
        drive.sessions.values.single().received.write(content, 0, 1_310_720)
        assertComplete(upload())
        assertEquals("bytes 1310720-${content.size - 1}/${content.size}", dataRequests().last().contentRange)
        assertEquals("L'empreinte n'est pas recalculée", 1, journal.lines.count { it.startsWith("source_hashed") })
    }

    @Test
    fun `fichier modifie avant la reprise`() {
        source.unplugAt = 1_500_000
        upload()
        val before = store.load()!!
        source.unplugged = false
        source.unplugAt = null
        drive.sessions.values.single().received.write(content, 0, 1_000_000)
        source.content = content.copyOf().also { it[10] = (it[10] + 1).toByte() }
        source.modified = 2_000

        assertComplete(upload())

        assertEquals(2, drive.sessions.size)
        assertNotEquals(before.attemptId, store.history.last().attemptId)
        assertEquals(1, drive.files.size)
    }

    @Test
    fun `date differente mais contenu identique reprend sans tout renvoyer`() {
        source.unplugAt = 1_500_000
        upload()
        source.unplugged = false
        source.unplugAt = null
        source.modified = null
        drive.sessions.values.single().received.write(content, 0, 1_000_000)

        assertComplete(upload())

        assertEquals(1, drive.sessions.size)
        assertTrue(dataRequests().last().contentRange!!.startsWith("bytes 1000000-"))
    }

    @Test
    fun `fichier raccourci pendant l'envoi`() {
        val progress = ProgressListener { phase, done, _ ->
            if (phase == Phase.UPLOAD && done > 500_000) source.content = content.copyOf(600_000)
        }
        assertEquals(UploadStatus.SOURCE_CHANGED, upload(progress = progress).status)
        assertNull("L'empreinte devra être recalculée", store.load()?.sha256)
        assertTrue(drive.files.isEmpty())
    }

    @Test
    fun `empreinte disponible apres un delai`() {
        val normal = drive.describe
        var asked = 0
        drive.describe = { if (++asked < 4) """{"id":"x","size":"${content.size}"}""" else normal(it) }
        config = config.copy(checksumWaitMs = 5_000)
        assertComplete(upload())
    }

    @Test
    fun `empreinte absente n'est pas une reussite`() {
        val normal = drive.describe
        drive.describe = { """{"id":"x","size":"${content.size}"}""" }
        assertEquals(UploadStatus.SENT_UNVERIFIED, upload().status)

        // Une nouvelle tentative ne fait que vérifier.
        drive.describe = normal
        val before = dataRequests().size
        assertComplete(upload())
        assertEquals(before, dataRequests().size)
    }

    @Test
    fun `taille absente n'est pas une reussite`() {
        drive.describe = { """{"id":"x","sha256Checksum":"${FakeDrive.sha256(content)}"}""" }
        assertEquals(UploadStatus.SENT_UNVERIFIED, upload().status)
    }

    @Test
    fun `empreinte differente`() {
        drive.describe = { """{"id":"x","size":"${content.size}","sha256Checksum":"${"0".repeat(64)}"}""" }
        assertEquals(UploadStatus.MISMATCH, upload().status)
        assertEquals("Rien n'est supprimé sur Drive", 1, drive.files.size)
    }

    @Test
    fun `taille differente`() {
        drive.describe = { """{"id":"x","size":"12","sha256Checksum":"${FakeDrive.sha256(content)}"}""" }
        assertEquals(UploadStatus.MISMATCH, upload().status)
    }

    @Test
    fun `reseau coupe pendant la verification`() {
        drive.getFailure = { lostAnswer() }
        assertEquals(UploadStatus.STALLED, upload().status)
        drive.getFailure = null
        assertComplete(upload())
        assertEquals(1, dataRequests().size)
    }

    @Test
    fun `processus tue puis relance depuis l'etat enregistre`() {
        var saved: String? = null
        drive.onData += { session, body ->
            session.received.write(body, 0, 2_345_678)
            // Photographie de l'état au moment où l'appli serait tuée, sans aucun nettoyage.
            saved = store.text
            control.cancel()
            lostAnswer()
        }
        assertEquals(UploadStatus.CANCELLED, upload().status)
        store.text = saved

        assertComplete(upload(control = UploadControl()))

        assertEquals("bytes 2345678-${content.size - 1}/${content.size}", dataRequests().last().contentRange)
        assertEquals(1, drive.sessions.size)
    }

    @Test
    fun `changement de reseau reprend aussitot`() {
        config = config.copy(backoffBaseMs = 60_000, backoffMaxMs = 60_000)
        var switched = 0
        drive.onData += { session, body ->
            session.received.write(body, 0, 700_000)
            control.restartConnection { switched++ }
            lostAnswer()
        }
        assertComplete(upload())
        assertEquals(1, switched)
    }

    @Test
    fun `annulation pendant une attente rend la main`() {
        config = config.copy(backoffBaseMs = 60_000, backoffMaxMs = 60_000)
        drive.onOpen += { error(503, "backendError") }
        val worker = thread {
            while (said.toList().none { it.contains("Nouvel essai") }) Thread.sleep(1)
            Thread.sleep(20)
            control.cancel()
        }
        assertEquals(UploadStatus.CANCELLED, upload().status)
        worker.join()
    }

    @Test
    fun `cadence reduite`() {
        source.content = Random(3).nextBytes(100_000)
        val started = System.nanoTime()
        assertComplete(upload(first.copy(minDurationMs = 600)))
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= 450)
    }

    @Test
    fun `adresse de session chez un autre hote est refusee`() {
        drive.onOpen += { MockResponse.Builder().setHeader("Location", "https://example.org/vol?upload_id=1").build() }
        assertEquals(UploadStatus.ACTION_REQUIRED, upload().status)
        assertTrue(dataRequests().isEmpty())
    }

    @Test
    fun `erreur 400 inconnue ouvre une nouvelle session`() {
        drive.onData += { _, _ -> error(400, "badRequest") }
        assertComplete(upload())
        assertEquals(2, drive.sessions.size)
    }

    @Test
    fun `etat non enregistre arrete avant l'envoi`() {
        val failing = object : UploadStateStore by store {
            override fun save(state: UploadState) {
                if (state.sessionUri != null) throw java.io.IOException("plein")
                store.save(state)
            }
        }
        val result = DriveUpload(
            source, failing, tokens, control, { _, _, _ -> }, journal, { said += it }, config, drive.url,
        ) { http }.run(first)
        assertEquals(UploadStatus.ACTION_REQUIRED, result.status)
        assertTrue(dataRequests().isEmpty())
    }

    @Test
    fun `coupure a chaque octet cle, contenu final identique et un seul fichier`() {
        val total = content.size
        for (kept in listOf(0, 1, 256 * 1024 - 1, 256 * 1024, 256 * 1024 + 1, total - 1, total)) {
            store.text = null
            val before = drive.files.size
            drive.onData += { session, body ->
                session.received.write(body, 0, kept)
                if (kept == total) drive.finish(session)
                lostAnswer()
            }
            assertComplete(upload())
            assertEquals("Coupure à $kept", before + 1, drive.files.size)
        }
    }

    @Test
    fun `longue requete coupee, le temps passe a envoyer n'est pas du temps perdu`() {
        config = config.copy(maxStallMs = 100)
        drive.onData += { session, body ->
            Thread.sleep(200)
            session.received.write(body, 0, 2_000_000)
            error(503, "backendError")
        }
        assertComplete(upload())
        assertEquals(1, drive.sessions.size)
    }

    @Test
    fun `refus 4xx d'une session, quel que soit son code, ouvre une nouvelle session`() {
        drive.onData += { _, _ -> error(400, "invalidContentRange") }
        assertComplete(upload())
        assertEquals(2, drive.sessions.size)
    }

    @Test
    fun `en-tete Range sans unite compris`() {
        drive.onData += { session, body ->
            session.received.write(body, 0, 500_000)
            MockResponse.Builder().code(308).setHeader("Range", "0-499999").build()
        }
        assertComplete(upload())
        assertEquals(2, dataRequests().size)
    }

    @Test
    fun `fichier different de sa copie de la carte, rien ne part`() {
        val state = first.copy(sha256 = "a".repeat(64), expectedSha256 = "a".repeat(64), size = 12, lastModified = 1_000)
        val result = upload(state)
        assertEquals(UploadStatus.ACTION_REQUIRED, result.status)
        assertTrue(result.message, result.message.contains("carte"))
        assertTrue(drive.requests.isEmpty())
    }
}
