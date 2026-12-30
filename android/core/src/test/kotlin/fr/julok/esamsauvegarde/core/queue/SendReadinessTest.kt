package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.FakeDrive
import fr.julok.esamsauvegarde.core.drive.FakeDrive.Companion.error
import fr.julok.esamsauvegarde.core.drive.FakeTokens
import fr.julok.esamsauvegarde.core.queue.SendReadiness.Level
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Contrôle avant un départ, avec le faux Drive. */
class SendReadinessTest {
    private val drive = FakeDrive()
    private val tokens = FakeTokens(drive)
    private val http = DriveClient.newHttpClient()

    @After
    fun close() = drive.close()

    private val trashed = mutableListOf<String>()
    private fun check(id: String = "dossier") = SendReadiness.ofDestination(DriveClient(tokens, drive.url) { http }, id, "2026") { trashed += id }

    @Test
    fun `dossier accessible, pret, et rien n'est cree dans Drive`() {
        assertEquals(Level.READY, check().level)
        assertTrue(drive.requests.all { it.method == "GET" })
    }

    @Test
    fun `accord retire, dossier perdu ou a la corbeille, il faut agir`() {
        drive.folders["jete"] = FakeDrive.Folder("jete", "2026", "racine", trashed = true)
        assertEquals(Level.ACTION, check("jete").level)
        val lost = check("inconnu")
        assertEquals("la corbeille et l'absence sont signalées", listOf("jete", "inconnu"), trashed)
        assertEquals(Level.ACTION, lost.level)
        assertTrue(lost.text, lost.text.contains("« 2026 »"))
        tokens.needsUser = true
        assertEquals(SendReadiness(Level.ACTION, "Reconnectez-vous."), check())
    }

    @Test
    fun `panne de Drive ou reseau coupe, simple avertissement`() {
        for ((code, reason) in REFUSALS) {
            drive.getFailure = { error(code, reason) }
            check("jete")
            assertEquals("$code ne dit rien des fichiers", emptyList<String>(), trashed)
        }
        drive.getFailure = { error(503, "backendError") }
        assertEquals(SendReadiness(Level.WARNING, SendReadiness.UNVERIFIED), check("autre"))
        drive.close()
        assertEquals(Level.WARNING, check().level)
        assertEquals(emptyList<String>(), trashed)
    }

    @Test
    fun `une remarque ne cache jamais une action`() {
        val action = SendReadiness(Level.ACTION, "Agir.")
        assertEquals(action, action.withWarning("Remarque."))
        assertEquals(SendReadiness(Level.WARNING, "Remarque."), SendReadiness(Level.READY, "Prêt.").withWarning("Remarque."))
        val lost = SendReadiness(Level.READY, "Prêt.", copiesLost = true, copiesUnchecked = true)
        assertEquals("ce qui est dit des cartes survit aux remarques", lost.copy(level = Level.WARNING, text = "Remarque."), lost.withWarning("Remarque."))
        assertEquals("A. B.", SendReadiness(Level.WARNING, "A.").withWarning("B.").text)
    }

    private companion object {
        val REFUSALS = listOf(401 to "authError", 403 to "insufficientFilePermissions", 403 to "rateLimitExceeded", 408 to "x", 429 to "x", 500 to "x", 503 to "x")
    }
}
