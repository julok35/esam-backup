package fr.julok.esamsauvegarde.core.drive

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DriveClientTest {
    private val drive = FakeDrive()
    private val tokens = FakeTokens(drive)
    private val http = DriveClient.newHttpClient()
    private val client = DriveClient(tokens, drive.url) { http }

    @After
    fun close() = drive.close()

    @Test
    fun `dossier cree dans un Drive partage`() {
        val folder = client.createFolder("parent", "2026-12-27 Essai \"appli\" - À supprimer")
        assertTrue(folder.isFolder)
        assertEquals("parent", folder.driveId)
        assertEquals(true, folder.canAddChildren)
        assertEquals("2026-12-27 Essai \"appli\" - À supprimer", folder.name)
        assertEquals("true", drive.requests.single().url.queryParameter("supportsAllDrives"))
    }

    @Test
    fun `compte lu et jeton renouvele sur refus`() {
        drive.validToken = "jeton-2"
        assertEquals("essai@example.org", client.about().email)
        assertEquals(1, tokens.renewals)
    }

    @Test
    fun `recherche sans resultat`() = assertNull(client.findUploaded(UploadState.newAttemptId(), "dossier-1"))

    @Test
    fun `recherche dans le Drive du dossier, et recherche partielle jamais prise pour une absence`() {
        client.findUploaded(UploadState.newAttemptId(), "dossier-1")
        assertEquals("drive", drive.requests.last().url.queryParameter("corpora"))
        assertEquals("drive-1", drive.requests.last().url.queryParameter("driveId"))
        drive.incompleteSearch = true
        try {
            client.findUploaded(UploadState.newAttemptId(), "dossier-1")
            fail()
        } catch (e: DriveException) {
            assertEquals(DriveErrorKind.TEMPORARY, e.kind)
        }
    }

    @Test
    fun `tout le contenu visible en une recherche, page par page, avec les dossiers parents`() {
        val year = client.getItem("dossier-1")
        val intervention = client.createFolder("dossier-1", "2026-10-18 Dolly")
        val deleted = client.createFolder("dossier-1", "Ancien")
        drive.folders.getValue(deleted.id).trashed = true
        for (n in 1..3) {
            val id = "f$n"
            drive.files[id] = FakeDrive.StoredFile(id, "$n.MP4", intervention.id, null, byteArrayOf(n.toByte()))
        }
        drive.pageSize = 2
        val found = client.listVisible(year)
        assertEquals(listOf("2026-10-18 Dolly", "1.MP4", "2.MP4", "3.MP4"), found.map { it.name })
        assertEquals(listOf("dossier-1"), found.first().parents)
        assertEquals(setOf(listOf(intervention.id)), found.drop(1).map { it.parents }.toSet())
        assertEquals("drive-1", drive.requests.last().url.queryParameter("driveId"))
    }

    @Test
    fun `element introuvable`() = try {
        client.getItem("absent")
        fail()
    } catch (e: DriveException) {
        assertEquals(DriveErrorKind.ACTION_REQUIRED, e.kind)
        assertEquals("notFound", e.reason)
    }

    @Test
    fun `classement des erreurs`() {
        fun kind(code: Int, reason: String) = DriveErrors.fromResponse(
            code, """{"error":{"errors":[{"reason":"$reason"}],"message":"compte@example.org"}}""", null,
        ).also { assertTrue(!it.message!!.contains("@") && !it.userMessage.contains("@")) }.kind

        assertEquals(DriveErrorKind.TOKEN_EXPIRED, kind(401, "authError"))
        listOf(429 to "rateLimitExceeded", 403 to "rateLimitExceeded", 403 to "userRateLimitExceeded", 500 to "x", 503 to "x")
            .forEach { (code, reason) -> assertEquals(reason, DriveErrorKind.TEMPORARY, kind(code, reason)) }
        listOf(
            "storageQuotaExceeded", "teamDriveFileLimitExceeded", "insufficientFilePermissions",
            "appNotAuthorizedToFile", "domainPolicy", "inconnu",
        ).forEach { assertEquals(it, DriveErrorKind.ACTION_REQUIRED, kind(403, it)) }
        assertEquals(DriveErrorKind.ACTION_REQUIRED, kind(404, "notFound"))
        assertEquals(30_000L, DriveErrors.fromResponse(429, "", "30").retryAfterMs)
        assertEquals("unknown", DriveErrors.fromResponse(400, "pas du JSON", null).reason)
    }

    @Test
    fun `cause donnee dans le detail recent`() {
        val body = """{"error":{"code":403,"details":[{"@type":"x"},{"reason":"SERVICE_DISABLED"}]}}"""
        assertTrue(DriveErrors.fromResponse(403, body, null).userMessage.contains("n'est pas activée"))
    }

    @Test
    fun `etat relu a l'identique et etat abime refuse`() {
        val state = UploadState(
            "r", "content://x", "é \"n\".mp4", "video/mp4", "p", 5, 7_200_000, true, 10, null, "ab",
            sessionUri = "https://x/?a=b&c=d", confirmedBytes = 4,
        )
        assertEquals(state, UploadState.fromJson(state.toJson()))
        assertNull(UploadState.fromJson(state.toJson().dropLast(5)))
        assertNull(UploadState.fromJson("{}"))
        assertNull(UploadState.fromJson(""))
    }
}
