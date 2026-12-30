// Phrases de l'onglet Envoi : cause et consigne de chaque échec, et raison d'une file qui n'avance pas.
package fr.julok.esamsauvegarde

import fr.julok.esamsauvegarde.core.drive.DamagedCopy
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.PhaseStats
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.LooseCopy
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueSettings
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.run.progressText
import fr.julok.esamsauvegarde.send.NetworkState
import fr.julok.esamsauvegarde.send.Surroundings
import fr.julok.esamsauvegarde.send.failureGroups
import fr.julok.esamsauvegarde.send.otherYearNote
import fr.julok.esamsauvegarde.send.pauseWhileSending
import fr.julok.esamsauvegarde.send.standingOf
import fr.julok.esamsauvegarde.ui.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SendStatusTest {
    private var next = 1L

    private fun item(problem: String? = null, status: ItemStatus = if (problem == null) ItemStatus.PENDING else ItemStatus.FAILED, retryAtMs: Long = 0) =
        QueueItem(
            next++, 1, 1, "A.MP4", "2026", listOf(SourcePart("content://a", 10)), 10,
            UploadState(runId = "", sourceUri = "content://a", name = "A.MP4", mimeType = "video/mp4", parentId = "", startedAtMs = 0),
            status, retryAtMs = retryAtMs, problem = problem,
        )

    private fun queue(vararg items: QueueItem, settings: QueueSettings = QueueSettings()) = QueueSnapshot(items = items.toList(), settings = settings)

    @Test
    fun `echecs regroupes par cause, celui a recopier d'abord et sans relance`() {
        val groups = failureGroups(
            listOf(
                item("Google ne répond pas correctement pour ce fichier."),
                item("Google ne répond pas correctement pour ce fichier."),
                item(),
                item("Ce fichier du SSD n'est plus identique à celui de la carte. Il n'est pas envoyé : gardez la carte."),
            ),
        )
        assertEquals(listOf(1, 2), groups.map { it.items.size })
        assertFalse(groups[0].canRetry)
        assertTrue(groups[0].advice, "Gardez la carte" in groups[0].advice && "ne sert à rien" in groups[0].advice)
        assertTrue(groups[1].canRetry)
    }

    @Test
    fun `copie abimee, reglee seulement si le meme contenu est arrive d'un envoi plus recent`() {
        fun file(sha: String, at: Long, problem: String?) = item(problem, if (problem == null) ItemStatus.SENT else ItemStatus.FAILED)
            .let { it.copy(upload = it.upload.copy(sha256 = sha, expectedSha256 = sha, startedAtMs = at)) }
        val damaged = file("aa", 5, "Ce fichier du SSD n'est plus identique à celui de la carte. Il n'est pas envoyé : gardez la carte.")
        assertTrue(failureGroups(listOf(damaged, file("aa", 9, null))).single().settled)
        for (other in listOf(file("aa", 1, null), file("bb", 9, null))) {
            val group = failureGroups(listOf(damaged, other)).single()
            assertTrue(group.advice, !group.settled && "Gardez la carte" in group.advice)
        }
    }

    @Test
    fun `fichier abime reste dans Drive sous un vrai nom, dit meme si le bon est arrive`() {
        val sent = item(status = ItemStatus.SENT).let {
            it.copy(upload = it.upload.copy(name = "A_2.MP4", damaged = listOf(DamagedCopy("id-secret", "A.MP4"))))
        }
        val group = failureGroups(listOf(sent)).single()
        assertTrue(group.advice, "« A.MP4 »" in group.advice && "« A_2.MP4 »" in group.advice && "id-secret" !in group.advice)
        assertFalse(group.canRetry)
        // Le fichier est déjà listé parmi les arrivés : le lister deux fois fermerait l'écran.
        assertTrue(group.items.isEmpty())
    }

    @Test
    fun `fichier abime dont la ligne est retiree, dit quand meme`() {
        val upload = item(status = ItemStatus.SENT).upload
        val group = failureGroups(emptyList(), listOf(LooseCopy(upload.copy(name = "A.MP4", fileId = "id-secret"), isWrong = true))).single()
        assertTrue(group.advice, "« A.MP4 » est abîmé" in group.advice && "id-secret" !in group.advice)
    }

    @Test
    fun `envoi abandonne et pas controle, dit sans dire l'envoi incomplet`() {
        val loose = listOf(LooseCopy(item(status = ItemStatus.SENT).upload.copy(name = "A.MP4", fileId = "id-secret")))
        for (items in listOf(emptyList(), listOf(item(status = ItemStatus.SENT)), listOf(item(status = ItemStatus.PENDING)))) {
            val group = failureGroups(items, loose).single()
            assertTrue(group.advice, "n'a pas pu contrôler « A.MP4 »" in group.advice && "id-secret" !in group.advice)
            assertTrue(group.onlyCleaning && !group.canRetry)
            assertEquals(items.none { it.status == ItemStatus.PENDING }, "sont arrivés" in group.cause)
        }
    }

    @Test
    fun `chaque echec dit quoi faire, meme inconnu`() {
        for (problem in listOf("", "Erreur imprévue (X).", "Accès refusé au dossier", "Le fichier reçu par Drive était différent. Il est renvoyé en entier.")) {
            val group = failureGroups(listOf(item(problem))).single()
            assertTrue(problem, group.cause.isNotBlank() && "elancez" in group.advice)
            assertFalse("Rien n'est renvoyé tout seul", "Il est renvoyé" in group.cause)
        }
        val full = failureGroups(listOf(item("Ce dossier contient trop de fichiers. Choisissez un autre dossier."))).single()
        assertTrue(full.advice, !full.canRetry && full.otherFolder && "« Choisir un autre dossier »" in full.advice)
    }

    @Test
    fun `chaque raison d'attente est dite, avec ou sans geste`() {
        fun standing(
            settings: QueueSettings = QueueSettings(), scheduled: Boolean = true, network: NetworkState = NetworkState.READY,
            coming: Coming? = null, running: Boolean = false, copying: Boolean = false, suspended: String? = null,
        ) = checkNotNull(standingOf(queue(item(), settings = settings), coming, running, copying, Surroundings(scheduled, network), suspended))

        val asked = standing(QueueSettings(paused = true))
        assertTrue(asked.text, asked.needsResume && "à votre demande" in asked.text)
        val stopped = standing(scheduled = false)
        assertTrue(stopped.text, stopped.needsResume && "ne repartira pas tout seul" in stopped.text && "Reste 1 fichier" in stopped.short)
        val login = standing(QueueSettings(blockedBy = "Google demande votre accord. Ouvrez l'appli, puis reconnectez-vous dans l'onglet Envoi."))
        assertTrue(login.needsLogin && login.needsResume)
        assertEquals("Drive plein.", standing(QueueSettings(blockedBy = "Drive plein.")).text)

        val offline = standing(network = NetworkState.NONE)
        assertTrue(offline.text, "Internet" in offline.text && "Rien à faire" in offline.text && !offline.needsResume)
        val wifi = standing(network = NetworkState.NO_WIFI)
        assertTrue(wifi.text, "Wi-Fi" in wifi.text && wifi.needsWifi)
        assertFalse(standing(QueueSettings(allowMobileData = true), network = NetworkState.NO_WIFI).needsWifi)
        assertEquals("Envoi suspendu.", standing(suspended = "Envoi suspendu.").text)
        for (waiting in listOf(offline, wifi, standing(coming = Coming(1, 1)), standing(running = true, copying = true))) {
            assertEquals(Tone.INFO, waiting.tone)
        }
        assertNull("Android n'a pas encore répondu", standingOf(queue(item()), null, false, false, null))
    }

    @Test
    fun `attente de Google pendant l'envoi, seulement si rien n'avance`() {
        val problem = "Google ne répond pas correctement pour ce fichier."
        val waiting = queue(item(problem, ItemStatus.PENDING, retryAtMs = 130_000))
        val standing = checkNotNull(pauseWhileSending(waiting, null, emptyMap(), NetworkState.READY, 10_000))
        assertEquals("$problem Nouvel essai automatique dans 2 min. Rien à faire.", standing.text)
        assertNull(pauseWhileSending(waiting, null, mapOf(9L to FileProgress(FileProgress.Stage.SENDING, 1)), NetworkState.READY, 10_000))
        assertNull(pauseWhileSending(queue(item()), null, emptyMap(), NetworkState.READY, 10_000))
        assertNotNull(pauseWhileSending(queue(item()), null, emptyMap(), NetworkState.NONE, 10_000))
    }

    @Test
    fun `temps restant dans la notification, seulement quand l'envoi avance`() {
        val state = RunState(
            "1", RunKind.QUEUE, "File", phase = Phase.UPLOAD, currentSpeed = 10e6,
            phases = listOf(PhaseStats(Phase.UPLOAD, 3_000_000_000, 3_000_000_000, 300_000, 12e6)),
            overall = Overall(3_000_000_000, 9_000_000_000, "33 % - 1 fichier sur 3", "1 fichier sur 3"),
        )
        assertEquals("Reste 10 min - 33 % - 1 fichier sur 3, 10 Mo/s", progressText(state))
        for (still in listOf(state.copy(phase = Phase.WAITING), state.copy(needsAction = true))) assertFalse("Reste" in progressText(still))
    }

    @Test
    fun `dossier d'une autre annee annonce, celui de l'annee en cours non`() {
        assertTrue(otherYearNote("2025", 2025, 2026).orEmpty().contains("« 2025 », pas dans celui de 2026"))
        assertNull(otherYearNote("2026", 2026, 2026))
        assertNull("Dossier inadapté : le moteur a déjà sa phrase", otherYearNote("2026", 2025, 2026))
    }
}
