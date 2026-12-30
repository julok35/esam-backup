/* Onglet Envoi dans les vrais écrans : échecs, reprise à l'ouverture, causes de pause, dossier d'arrivée, bilan. */
package fr.julok.esamsauvegarde

import android.app.job.JobScheduler
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import fr.julok.esamsauvegarde.backup.noticeGone
import fr.julok.esamsauvegarde.core.drive.DamagedCopy
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.drive.UploadSource
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.queue.FolderMode
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueRunner
import fr.julok.esamsauvegarde.core.queue.QueueSettings
import fr.julok.esamsauvegarde.core.queue.QueueStatus
import fr.julok.esamsauvegarde.core.queue.QueueSupport
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.send.DestinationScreen
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import fr.julok.esamsauvegarde.send.SendModel
import fr.julok.esamsauvegarde.send.SendStep
import fr.julok.esamsauvegarde.send.SendUi
import fr.julok.esamsauvegarde.send.UNREADABLE_LINE
import fr.julok.esamsauvegarde.send.openPersistence
import fr.julok.esamsauvegarde.ui.EsamTheme
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.time.Duration
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowSystemClock

private const val S24 = "w412dp-h915dp-night-xhdpi"
private const val INTERVENTION = "2026-10-18 Dolly et Max - Mont Granier"
private const val RECOPY = "Ce fichier du SSD n'est plus identique à celui de la carte. Il n'est pas envoyé : gardez la carte."
private const val REFUSED = "Accès refusé au dossier : votre compte n'a pas le droit d'y ajouter des fichiers."
private const val SLOW = "Google ne répond pas correctement pour ce fichier."

private fun video(name: String, size: Long = 4_200_000_000) =
    PlannedFile(listOf(INTERVENTION, "Drone M30T"), name, listOf(SourcePart("content://$name", size)), size, 0, "video/mp4")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], shadows = [ShadowFileCalls::class], qualifiers = S24)
class SendScreensTest : PluggedScreens() {
    private val scheduler get() = context.getSystemService(JobScheduler::class.java)

    private fun queue(action: (UploadQueue) -> Unit) = runBlocking(Dispatchers.IO) { action(QueueStore.get(context)) }

    /** Remplit la file. [problems] : cause d'échec par nom de fichier, null pour un fichier en attente. */
    private fun fill(vararg problems: Pair<String, String?>, settings: QueueSettings = QueueSettings()) = queue { queue ->
        queue.clear()
        queue.add(SendPlan(INTERVENTION, problems.map { video(it.first) }), TargetFolder("annee", "2026"), 1)
        val causes = problems.toMap()
        for (item in queue.state.value.items) {
            causes[item.name]?.let { cause -> queue.modify(item.id) { it.copy(status = ItemStatus.FAILED, lastPassDone = true, problem = cause) } }
        }
        queue.updateSettings { settings }
    }

    private fun change(name: String, change: (QueueItem) -> QueueItem) =
        queue { queue -> queue.modify(queue.state.value.items.first { it.name == name }.id, change) }

    private fun network(vararg transports: Int, validated: Boolean = true) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        transports.forEach { shadowOf(capabilities).addTransportType(it) }
        if (validated) shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, capabilities)
    }

    private fun openSend() {
        connectDrive()
        refresh()
        screen.onNodeWithText("Envoi").performClick()
    }

    private fun gone(text: String) = screen.waitUntil(20_000) { screen.onAllNodes(contains(text)).fetchSemanticsNodes().isEmpty() }

    /** Visible en entier entre le bandeau et le bouton du bas, sans avoir fait défiler. */
    private fun assertSeen(text: String, above: String) {
        val node = screen.onNode(contains(text))
        node.assertIsDisplayed()
        assertTrue("« $text » passe sous « $above »", node.getUnclippedBoundsInRoot().bottom <= screen.onNodeWithText(above).getUnclippedBoundsInRoot().top)
    }

    private fun threeCauses() = fill(
        "DJI_20261018143205_0001_W.MP4" to REFUSED, "DJI_20261018143205_0001_Z.MP4" to REFUSED,
        "DJI_20261018151210_0002_T.MP4" to RECOPY, "DJI_20261018151210_0002_W.MP4" to SLOW, "DJI_20261018151210_0002_Z.MP4" to "",
    )

    @Test
    fun `echecs visibles sans defiler, cause entiere, et rien a relancer pour un fichier a recopier`() {
        threeCauses()
        openSend()
        waitFor("n'est plus identique à celui de la carte")
        assertSeen("n'est plus identique à celui de la carte", above = "Relancer 4 échecs")
        assertSeen("Refaites sa sauvegarde dans l'onglet Carte : relancer l'envoi ne sert à rien", above = "Relancer 4 échecs")
        // Appli rouverte : la consigne reste en tête, au-dessus des causes.
        assertSeen("Ne pas formater la carte", above = "Relancer 4 échecs")
        screen.onNodeWithText("DJI_20261018151210_0002_T.MP4").assertIsDisplayed()
        screen.onNode(contains("5 échecs")).assertIsDisplayed()
        shot("envoi-echecs-1-haut")
        screen.onNode(contains(REFUSED)).performScrollTo()
        shot("envoi-echecs-2-suite")
        // Seuls les échecs qu'une relance peut réparer repartent.
        screen.onNodeWithText("Relancer 4 échecs").performClick()
        screen.waitUntil(20_000) { scheduler.getPendingJob(SendJobService.JOB_ID) != null }
        queue { queue ->
            val failed = queue.state.value.items.filter { it.status == ItemStatus.FAILED }
            assertEquals(listOf("DJI_20261018151210_0002_T.MP4"), failed.map { it.name })
        }
        waitFor("n'est plus identique")
        screen.onNode(contains("1 échec")).assertIsDisplayed()
        shot("envoi-echecs-3-relances")
    }

    @Test
    fun `seulement un fichier a recopier, aucune relance proposee`() {
        fill("DJI_20261018151210_0002_T.MP4" to RECOPY)
        openSend()
        waitFor("n'est plus identique")
        // Le bouton plein mène là où le message envoie.
        waitFor("Ouvrir l'onglet Carte")
        screen.onAllNodes(contains("Relancer")).assertCountEquals(0)
        shot("envoi-recopier")
    }

    @Test
    @Config(qualifiers = "+notnight")
    fun `echecs en theme clair`() {
        threeCauses()
        openSend()
        waitFor("n'est plus identique")
        shot("envoi-echecs-clair")
    }

    @Test
    @Config(fontScale = 1.5f)
    fun `echecs en police agrandie`() {
        threeCauses()
        openSend()
        waitFor("n'est plus identique")
        assertSeen("n'est plus identique", above = "Relancer 4 échecs")
        shot("envoi-echecs-police-1-5")
    }

    @Test
    @Config(fontScale = 2f)
    fun `echecs en police doublee`() {
        threeCauses()
        openSend()
        waitFor("n'est plus identique")
        // La consigne, longue, se lit en défilant ; la cause est là tout de suite.
        screen.onNode(contains("n'est plus identique")).assertIsDisplayed()
        shot("envoi-echecs-police-2")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-night-xhdpi")
    fun `echecs telephone couche`() {
        threeCauses()
        openSend()
        waitFor("n'est plus identique")
        shot("envoi-echecs-paysage")
    }

    @Test
    fun `dix mille fichiers, une cause ne cache pas la suivante`() {
        val names = (1..10_000).map { "DJI_20261018%06d_%04d_W.JPG".format(it, it % 10_000) }
        queue { queue ->
            queue.clear()
            queue.add(SendPlan(INTERVENTION, names.map { video(it, 12_000_000) }), TargetFolder("annee", "2026"), 1)
            // En mémoire puis d'un coup : dix mille écritures une à une ne sont pas le sujet.
            queue.state.value.items.take(40).forEachIndexed { i, item ->
                queue.modify(item.id) { it.copy(status = ItemStatus.FAILED, problem = if (i < 30) REFUSED else SLOW) }
            }
            queue.updateSettings { it.copy(paused = true) }
        }
        openSend()
        waitFor("30 fichiers : Accès refusé")
        waitFor("sur 10 000")
        shot("envoi-dix-mille")
        screen.onNode(hasScrollToIndexAction()).performScrollToNode(contains("Voir les 30 fichiers"))
        shot("envoi-dix-mille-suite")
        screen.onNode(contains("Voir les 30 fichiers")).performClick()
        // Un bouton commun en tête ; un fichier seul se relance depuis son menu, sans un bouton par ligne.
        screen.onAllNodesWithText("Relancer").assertCountEquals(0)
        screen.onAllNodes(hasContentDescription("Autres actions pour", substring = true))[0].performClick()
        waitFor("Relancer ce fichier")
    }

    @Test
    fun `appli tuee, l'envoi arrete se dit a l'ouverture et repart d'un appui`() {
        connectDrive()
        fill("DJI_20261018143205_0001_W.MP4" to null, "DJI_20261018143205_0001_Z.MP4" to null)
        refresh()
        // Dès l'ouverture, sans aller dans l'onglet Envoi.
        waitFor("Envoi arrêté. Reste 2 fichiers à envoyer, 8,4 Go.")
        shot("envoi-reprise-1-rappel")
        screen.onNodeWithText("Envoi").performClick()
        waitFor("ne repartira pas tout seul")
        screen.onNodeWithText("Reprendre l'envoi").assertIsEnabled()
        shot("envoi-reprise-2-onglet")
        assertNull(scheduler.getPendingJob(SendJobService.JOB_ID))
        screen.onNodeWithText("Carte").performClick()
        waitFor("Envoi arrêté.")
        screen.onNodeWithText("Reprendre l'envoi").performClick()
        gone("Envoi arrêté.")
        assertNotNull(scheduler.getPendingJob(SendJobService.JOB_ID))
    }

    @Test
    @Config(fontScale = 2f)
    fun `rappel de reprise en police doublee`() {
        connectDrive()
        fill("DJI_20261018143205_0001_W.MP4" to null)
        refresh()
        waitFor("Envoi arrêté.")
        waitForSsd()
        screen.onNodeWithText("Reprendre l'envoi").assertIsDisplayed()
        shot("envoi-reprise-3-police-2")
    }

    @Test
    fun `echecs rappeles dans les autres onglets`() {
        connectDrive()
        fill("DJI_20261018143205_0001_W.MP4" to SLOW)
        refresh()
        waitFor("Envoi : 1 fichier en échec.")
        screen.onNode(contains("Envoi : 1 fichier en échec.")).performClick()
        waitFor("Google ne répond pas correctement.")
    }

    @Test
    fun `chaque cause de pause est dite`() {
        val file = "DJI_20261018143205_0001_W.MP4" to null
        fill(file, settings = QueueSettings(paused = true))
        openSend()
        waitFor("à votre demande")
        shot("envoi-pause-1-demandee")

        // Posé chez Android, sans Internet.
        network(NetworkCapabilities.TRANSPORT_WIFI, validated = false)
        screen.onNodeWithText("Reprendre l'envoi").performClick()
        waitFor("Pas d'Internet pour le moment")
        shot("envoi-pause-2-internet")
        network(NetworkCapabilities.TRANSPORT_CELLULAR)
        waitFor("Pas de Wi-Fi pour le moment")
        screen.onNodeWithText("Utiliser aussi les données mobiles").assertIsDisplayed()
        shot("envoi-pause-3-wifi")
        network(NetworkCapabilities.TRANSPORT_WIFI)
        waitFor("Android reprendra l'envoi dans un moment")
        shot("envoi-pause-4-android")

        queue { it.updateSettings { s -> s.copy(blockedBy = "Google demande votre accord. Ouvrez l'appli, puis reconnectez-vous dans l'onglet Envoi.") } }
        waitFor("Google demande de nouveau votre accord")
        screen.onNodeWithText("Se reconnecter à Drive").assertIsEnabled()
        screen.onAllNodesWithText("Reprendre l'envoi").assertCountEquals(0)
        shot("envoi-pause-5-accord")
        queue { it.updateSettings { s -> s.copy(blockedBy = "Drive plein. Libérez de la place dans Drive, puis reprenez l'envoi.") } }
        waitFor("Drive plein")
        screen.onNodeWithText("Reprendre l'envoi").assertIsEnabled()
        shot("envoi-pause-6-plein")
    }

    @Test
    fun `file d'envoi qui ne s'ouvre pas, dite en rouge, puis rouverte`() {
        screen.waitUntil(20_000) { QueueStore.opened != null }
        screen.waitForIdle()
        // L'appli relancée sur un téléphone où la base ne s'ouvre plus.
        val base = File(context.noBackupFilesDir, "envoi.db")
        base.deleteRecursively()
        base.mkdirs()
        QueueStore::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        val opened = SendModel::class.java.getDeclaredField("openedQueue").apply { isAccessible = true }.get(null) as MutableStateFlow<*>
        screen.waitUntil(20_000) { opened.value != null }
        @Suppress("UNCHECKED_CAST")
        (opened as MutableStateFlow<UploadQueue?>).value = null
        openSend()
        waitFor("Envoi impossible")
        assertSeen("rien ne part vers Drive. Gardez les cartes.", above = "Réessayer")
        screen.onAllNodes(contains("Ouverture de la file")).assertCountEquals(0)
        shot("envoi-file-fermee")
        screen.onNodeWithText("Réessayer").performClick()
        waitFor("Envoi impossible")
        base.deleteRecursively()
        screen.onNodeWithText("Réessayer").performClick()
        waitFor("Choisir quoi envoyer")
        gone("Envoi impossible")
        gone("ne s'ouvre pas")
    }

    @Test
    fun `fichier abime reste dans Drive, nomme sans defiler`() {
        damaged()
        // Un seul message : pas de vert à côté d'un fichier qu'il reste à supprimer.
        screen.onAllNodes(contains("arrivés et vérifiés")).assertCountEquals(0)
        assertSeen("« DJI_20261018143205_0001_W_2.MP4 »", above = "Choisir quoi envoyer")
        shot("envoi-abime")
    }

    @Test
    @Config(fontScale = 2f)
    fun `fichier abime reste dans Drive, police doublee`() {
        damaged()
        screen.onNode(contains("Vos fichiers sont arrivés. Un autre, abîmé, est à supprimer dans Drive.")).assertIsDisplayed()
        shot("envoi-abime-police-2")
    }

    private fun damaged() {
        val name = "DJI_20261018143205_0001_W.MP4"
        fill(name to null)
        change(name) {
            it.copy(
                status = ItemStatus.SENT,
                upload = it.upload.copy(name = "DJI_20261018143205_0001_W_2.MP4", damaged = listOf(DamagedCopy("id", name))),
            )
        }
        openSend()
        waitFor("Vos fichiers sont arrivés. Un autre, abîmé, est à supprimer dans Drive.")
    }

    @Test
    fun `ligne illisible de la file, consigne sans defiler`() {
        fill("DJI_20261018143205_0001_W.MP4" to UNREADABLE_LINE)
        openSend()
        waitFor("ne se lit plus")
        assertSeen("Gardez la carte. Ajoutez de nouveau ce fichier", above = "Choisir quoi envoyer")
        shot("envoi-ligne-illisible")
    }

    @Test
    fun `dossier d'arrivee perdu, consigne entiere sans defiler`() {
        fill("DJI_20261018143205_0001_W.MP4" to null)
        openSend()
        lostFolders.forEachIndexed { rank, cause ->
            queue { it.updateSettings { s -> s.copy(blockedBy = cause.joinToString("\n")) } }
            // La cause, le danger puis la sortie. Le bouton plein suit, la reprise reste à côté.
            for (line in cause) {
                waitFor(line)
                assertSeen(line, above = "Choisir un autre dossier")
            }
            screen.onNodeWithText("Reprendre l'envoi").assertIsEnabled()
            shot("envoi-dossier-perdu-${rank + 1}")
        }
        // Tout oublier reste possible, plus bas dans la liste.
        screen.onNode(hasScrollToIndexAction()).performScrollToNode(contains("Vider la file"))
        screen.onNodeWithText("Vider la file").assertIsDisplayed()
    }

    @Test
    @Config(fontScale = 2f, qualifiers = "+notnight")
    fun `dossier d'arrivee perdu en grands caracteres et en clair, tout reste atteignable`() {
        fill("DJI_20261018143205_0001_W.MP4" to null, settings = QueueSettings(blockedBy = lostFolders[3].joinToString("\n")))
        openSend()
        waitFor(lostFolders[3][0])
        screen.onNodeWithText("Choisir un autre dossier").assertIsDisplayed()
        shot("envoi-dossier-perdu-4-police-2")
        screen.onNode(hasScrollToIndexAction()).performScrollToNode(contains("Vider la file"))
        screen.onNodeWithText("Vider la file").assertIsDisplayed()
        shot("envoi-dossier-perdu-4-police-2-bas")
    }

    /** Les phrases de `Destination`, une ligne par idée. */
    private val elsewhere = "Ou choisissez un autre dossier : la liste est gardée."
    private val lostFolders = listOf(
        listOf("Le dossier d'arrivée est supprimé, ou votre accès retiré.", "Retrouvez ce dossier ou demandez l'accès, puis reprenez l'envoi. $elsewhere"),
        listOf(
            "Le dossier d'arrivée est dans la corbeille de Drive.",
            "Les fichiers qui y sont déjà arrivés ne comptent plus comme copie. Ne formatez pas leur carte.",
            "Sortez-le de la corbeille avant 30 jours, puis reprenez l'envoi. $elsewhere",
        ),
        listOf("Votre compte n'a pas le droit d'ajouter des fichiers dans le dossier d'arrivée.", "Demandez ce droit au responsable de Drive, puis reprenez l'envoi. $elsewhere"),
        listOf(
            "Le dossier d'arrivée est supprimé, ou votre accès retiré.",
            "12 fichiers y étaient déjà arrivés et ne comptent plus comme copie. Ne formatez pas leur carte.",
            "Retrouvez ce dossier ou demandez l'accès, puis reprenez l'envoi. $elsewhere",
        ),
        listOf(
            "Le dossier d'arrivée est dans la corbeille de Drive.",
            "12 fichiers y sont déjà arrivés et ne comptent plus comme copie. Ne formatez pas leur carte.",
            "Sortez-le de la corbeille avant 30 jours, puis reprenez l'envoi. $elsewhere",
        ),
    )

    private val lost = QueueSettings(blockedBy = lostFolders[1].joinToString("\n"))

    private fun drive(vararg folders: FolderDrive.Folder) = FolderDrive().also { drive ->
        drive.folders += folders
        SendModel.askDrive = { drive.client }
    }

    /** L'envoi lui-même : Android simulé ne lance pas le service, le vrai moteur vide la vraie file. */
    private fun sendAll(drive: FolderDrive) = queue { queue ->
        val support = object : QueueSupport {
            override fun isReachable(item: QueueItem) = true
            override fun onGone(driveId: String) = noticeGone(context, driveId)
            override fun source(item: QueueItem) = object : UploadSource {
                private val bytes = item.name.encodeToByteArray()
                override val name = item.name
                override val declaredSize = bytes.size.toLong()
                override fun lastModified() = 1L
                override fun open() = object : ReadChannel {
                    private var at = 0
                    override val size = declaredSize
                    override fun read(buffer: ByteBuffer): Int {
                        if (at == bytes.size) return -1
                        val count = minOf(buffer.remaining(), bytes.size - at)
                        buffer.put(bytes, at, count)
                        at += count
                        return count
                    }
                    override fun seek(position: Long) { at = position.toInt() }
                    override fun close() = Unit
                }
            }
        }
        val outcome = QueueRunner(queue, support, drive.tokens, { _, _, _ -> }, object : Journal { override fun log(event: String, data: Map<String, Any?>) = Unit }) { drive.http }.run()
        assertEquals(outcome.message, QueueStatus.FINISHED, outcome.status)
    }

    @Test
    fun `dossier de l'annee perdu, un autre est choisi et la meme liste y arrive`() {
        val drive = drive(FolderDrive.Folder("annee", "2026", null, trashed = true), FolderDrive.Folder("neuf", "2026", null))
        fill("A.MP4" to null, "B.MP4" to null, "C.MP4" to null, settings = lost)
        change("A.MP4") { it.copy(status = ItemStatus.SENT) }
        openSend()
        waitFor("Choisir un autre dossier")
        screen.onNodeWithText("Choisir un autre dossier").performClick()
        waitFor("Le dossier de l'année a disparu de Drive")
        waitFor("2 fichiers à envoyer : la liste est gardée.")
        val danger = "1 fichier déjà arrivé dans l'ancien dossier « 2026 » ne compte plus comme copie. Ne formatez pas sa carte. Sortez ce dossier de la corbeille de Drive, sinon Google le supprime au bout de 30 jours."
        waitFor(danger)
        shot("envoi-autre-dossier-1-annee")
        // Le simulateur n'a pas les écrans de Google : la demande échoue, puis le nouveau dossier est posé à la main.
        val settings = DriveSettingsStore.get(context)
        screen.onNodeWithText("Choisir le dossier de l'année").performClick()
        screen.waitUntil(20_000) { settings.settings.value.consentAtMs == null && DriveEssay.busy.value == null }
        settings.update { it.choosing(DriveFolder("neuf", "2026", null)).copy(consentAtMs = 2) }

        waitFor("« $INTERVENTION » sera créé dans « 2026 »")
        waitFor("Les fichiers déjà arrivés dans l'ancien dossier « 2026 » ne comptent plus comme copie. Ne formatez pas leur carte.")
        screen.onNode(contains("reste dans l'ancien dossier")).assertDoesNotExist()
        queue { q -> assertEquals("A ne compte plus", listOf("B.MP4", "C.MP4"), q.state.value.items.map { it.name }) }
        screen.onNodeWithText("Utiliser aussi les données mobiles").assertDoesNotExist()
        shot("envoi-autre-dossier-2-choix")
        screen.onNode(contains("Envoyer ici")).performClick()
        screen.waitUntil(20_000) { scheduler.getPendingJob(SendJobService.JOB_ID) != null }
        waitFor("Mettre en pause")
        gone("Choisir un autre dossier")
        shot("envoi-autre-dossier-3-reparti")
        queue { assertNull(it.state.value.settings.blockedBy) }
        sendAll(drive)
        assertEquals(setOf("2026/$INTERVENTION/Drone M30T/B.MP4", "2026/$INTERVENTION/Drone M30T/C.MP4"), drive.paths())
        assertTrue(drive.folders.none { it.parent == "annee" })
        assertEquals("GET, POST, PUT", drive.methods.toSortedSet().joinToString())
        assertEquals("la prochaine sauvegarde suit", "neuf", settings.settings.value.folderFor(2026)?.id)
    }

    /** Le moteur garde l'exemplaire et ne le contrôlera qu'au prochain envoi : d'ici là, seul cet écran peut le dire. */
    @Test
    fun `pause puis Vider la file, l'exemplaire pas controle se voit, file vide comprise`() {
        val said = contains("l'appli n'a pas pu contrôler « A.MP4 »")
        fill("A.MP4" to null, "B.MP4" to null, settings = QueueSettings(paused = true))
        change("A.MP4") { it.copy(upload = it.upload.copy(sessionUri = "https://exemple/envoi")) }
        openSend()
        waitFor("Reprendre l'envoi")
        screen.onNode(said).assertDoesNotExist()
        queue { q -> q.remove(setOf(q.state.value.items.first { it.name == "A.MP4" }.id)) }
        screen.waitUntil(20_000) { screen.onAllNodes(said).fetchSemanticsNodes().isNotEmpty() }
        shot("envoi-pas-controle-1-file")
        queue { it.clear() }
        waitFor("Rien à envoyer pour l'instant")
        screen.onNode(said).assertIsDisplayed()
        shot("envoi-pas-controle-2-vide")
        // Rien d'autre ne l'efface : pour les essais suivants.
        queue { q -> q.state.value.loose.forEach { q.settled(it.upload) } }
    }

    @Test
    fun `dossier ferme mais pas a la corbeille, le fichier arrive y reste et compte toujours`() {
        drive(FolderDrive.Folder("annee", "2026", null, open = false), FolderDrive.Folder("neuf", "2026", null))
        fill("A.MP4" to null, "B.MP4" to null, settings = lost)
        change("A.MP4") { it.copy(status = ItemStatus.SENT) }
        openSend()
        DriveSettingsStore.get(context).update { it.choosing(DriveFolder("neuf", "2026", null)).copy(consentAtMs = 2) }
        waitFor("Choisir un autre dossier")
        screen.onNodeWithText("Choisir un autre dossier").performClick()
        waitFor("Le fichier déjà arrivé reste dans l'ancien dossier « 2026 » et n'est pas renvoyé.")
        screen.onNode(contains("Ne formatez pas")).assertDoesNotExist()
        queue { q -> assertEquals(2, q.state.value.items.size) }
    }

    @Test
    fun `dossier d'une intervention perdu, l'annee s'ouvre et l'intervention existante est completee`() {
        val drive = drive(
            FolderDrive.Folder("annee", "2026", null), FolderDrive.Folder("perdu", "Essais", "annee", open = false),
            FolderDrive.Folder("deja", INTERVENTION, "annee"),
        )
        queue { queue ->
            queue.add(SendPlan(INTERVENTION, listOf(video("A.MP4"), video("Z.MP4"))), TargetFolder("perdu", "Essais"), 1)
            queue.updateSettings { lost }
        }
        change("Z.MP4") { it.copy(status = ItemStatus.SENT) }
        openSend()
        waitFor("Choisir un autre dossier")
        screen.onNodeWithText("Choisir un autre dossier").performClick()
        // Dossier intact, mais fermé à ce compte : ce qui y est arrivé ne risque rien.
        waitFor("Le fichier déjà arrivé reste dans l'ancien dossier « Essais » et n'est pas renvoyé.")
        // Ouvrir l'intervention elle-même ne la range pas dans une autre du même nom.
        waitFor("sera créé dans « 2026 »")
        screen.onNodeWithText(INTERVENTION).performClick()
        waitFor("Google Drive / 2026 / $INTERVENTION")
        waitFor("sera créé dans « 2026 », ou complété")
        screen.onNode(contains("Envoyer ici")).performClick()
        screen.waitUntil(20_000) { scheduler.getPendingJob(SendJobService.JOB_ID) != null }
        sendAll(drive)
        assertEquals(setOf("2026/$INTERVENTION/Drone M30T/A.MP4"), drive.paths())
        assertEquals("aucune intervention en double", 1, drive.folders.count { it.name == INTERVENTION })
    }

    /** Chez un autre bénévole : hors du dossier de l'année, et son dossier parent est inconnu de l'appli. */
    @Test
    fun `un favori sert de nouvelle arrivee, a cote ou a la place de l'intervention`() {
        val drive = drive(
            FolderDrive.Folder("annee", "2026", null), FolderDrive.Folder("perdu", "Essais", null, trashed = true),
            FolderDrive.Folder("collegue", INTERVENTION, "inconnu"), FolderDrive.Folder("ferme", "Lecture seule", "inconnu", open = false),
        )
        queue { queue ->
            queue.add(SendPlan(INTERVENTION, listOf(video("A.MP4"))), TargetFolder("perdu", "Essais"), 1)
            queue.updateSettings { lost }
        }
        openSend()
        DriveSettingsStore.get(context).update { it.withFavorite(DriveFolder("collegue", INTERVENTION, null)).withFavorite(DriveFolder("ferme", "Lecture seule", null)) }
        waitFor("Choisir un autre dossier")
        screen.onNodeWithText("Choisir un autre dossier").performClick()
        waitFor("Lecture seule (favori)")
        shot("envoi-autre-dossier-6-favoris")
        screen.onNodeWithText("Lecture seule (favori)").performClick()
        waitFor("Votre compte n'a pas le droit d'ajouter des fichiers dans « Lecture seule ».")
        screen.onNodeWithText("$INTERVENTION (favori)").performClick()
        waitFor("« $INTERVENTION » sera complété, là où il est.")
        shot("envoi-autre-dossier-7-favori-ouvert")
        screen.onNode(contains("Envoyer ici")).performClick()
        screen.waitUntil(20_000) { scheduler.getPendingJob(SendJobService.JOB_ID) != null }
        sendAll(drive)
        val file = drive.files.single()
        assertEquals("collegue", drive.folders.first { it.id == file.parent }.parent)
        assertEquals("aucune intervention en double", 1, drive.folders.count { it.name == INTERVENTION })
    }

    @Test
    fun `ancien dossier de l'annee perdu, oublie pour les sauvegardes suivantes`() {
        drive(FolderDrive.Folder("annee", "2026", null, trashed = true), FolderDrive.Folder("suivant", "2027", null))
        fill("A.MP4" to null, settings = lost)
        openSend()
        val settings = DriveSettingsStore.get(context)
        settings.update { it.choosing(DriveFolder("suivant", "2027", null)) }
        waitFor("Choisir un autre dossier")
        screen.onNodeWithText("Choisir un autre dossier").performClick()
        // Le rappel d'année reste : rien ne part en silence dans le dossier d'une autre année.
        waitFor("L'intervention est de 2026, mais l'envoi irait dans le dossier « 2027 »")
        shot("envoi-autre-dossier-4-autre-annee")
        assertEquals("suivant", settings.settings.value.folderFor(2026)?.id)
    }

    @Test
    fun `dossier plein, le bouton suit la consigne et les fichiers repartent ailleurs`() {
        val drive = drive(FolderDrive.Folder("annee", "2026", null))
        fill("A.MP4" to "Ce dossier contient trop de fichiers. Choisissez un autre dossier.")
        openSend()
        waitFor("Appuyez sur « Choisir un autre dossier » : la liste est gardée.")
        shot("envoi-autre-dossier-5-plein")
        screen.onNodeWithText("Choisir un autre dossier").performClick()
        waitFor("Nouveau dossier")
        screen.onNodeWithText("Nouveau dossier").performClick()
        waitFor("Nom du dossier")
        screen.onNode(hasSetTextAction()).performTextInput("Suite")
        screen.onNodeWithText("Créer ce dossier").performClick()
        waitFor("sera créé dans « Suite »")
        screen.onNode(contains("Envoyer ici")).performClick()
        screen.waitUntil(20_000) { scheduler.getPendingJob(SendJobService.JOB_ID) != null }
        sendAll(drive)
        assertEquals(setOf("2026/Suite/$INTERVENTION/Drone M30T/A.MP4"), drive.paths())
    }

    @Test
    fun `Google muet, la liste et l'ancien dossier restent`() {
        SendModel.askDrive = { DriveClient(FolderDrive().tokens) { OkHttpClient.Builder().addInterceptor { throw IOException("coupé") }.build() } }
        fill("A.MP4" to null, settings = lost)
        openSend()
        waitFor("Choisir un autre dossier")
        screen.onNodeWithText("Choisir un autre dossier").performClick()
        waitFor("Pas de réponse. Vérifiez la connexion Internet")
        screen.onNodeWithText("Choisir un autre dossier").assertIsEnabled()
        queue { assertEquals(listOf("annee"), it.state.value.folders.mapNotNull { folder -> folder.driveId }) }
        assertEquals("annee", DriveSettingsStore.get(context).settings.value.folderFor(2026)?.id)
    }

    private fun takeOut(name: String) {
        val menu = hasContentDescription("Autres actions pour $name")
        screen.onNode(hasScrollToIndexAction()).performScrollToNode(menu)
        screen.onNode(menu).performClick()
        waitFor("Retirer de la file")
        screen.onNodeWithText("Retirer de la file").performClick()
        waitFor("Annuler")
    }

    /** Relu depuis la base, comme à la prochaine ouverture de l'appli. */
    private fun stored() = openPersistence(context, File(context.noBackupFilesDir, "envoi.db")).load().items

    private fun names(): List<String> {
        var names = emptyList<String>()
        queue { queue -> names = queue.state.value.items.map { it.name } }
        return names
    }

    @Test
    fun `retrait annule, la ligne revient a sa place avec son avancement, et l'envoi repart`() {
        val drive = drive(FolderDrive.Folder("annee", "2026", null))
        fill("A.MP4" to null, "B.MP4" to null, "C.MP4" to null)
        change("B.MP4") { it.copy(upload = it.upload.copy(sha256 = "ab".repeat(32), startedAtMs = 5)) }
        var before: QueueItem? = null
        queue { queue -> before = queue.state.value.items[1] }
        openSend()
        waitFor("En attente : 3")
        screen.onNodeWithText("En attente : 3").performScrollTo().performClick()
        takeOut("B.MP4")
        shot("envoi-retrait-1-annuler")
        assertEquals(listOf("A.MP4", "C.MP4"), names())
        // Ce qui survivrait à une fermeture de l'appli : le retrait est acquis.
        runBlocking(Dispatchers.IO) { assertEquals(listOf("A.MP4", "C.MP4"), stored().map { it.name }) }
        waitFor("0 fichier sur 2")
        assertNull(scheduler.getPendingJob(SendJobService.JOB_ID))
        screen.onNodeWithText("Annuler").performClick()
        waitFor("0 fichier sur 3")
        shot("envoi-retrait-2-annule")
        assertEquals(listOf("A.MP4", "B.MP4", "C.MP4"), names())
        queue { assertEquals(before, it.state.value.items[1]) }
        runBlocking(Dispatchers.IO) { assertEquals(listOf("A.MP4", "B.MP4", "C.MP4"), stored().map { it.name }) }
        screen.waitUntil(20_000) { scheduler.getPendingJob(SendJobService.JOB_ID) != null }
    }

    @Test
    @Config(fontScale = 2f)
    fun `retrait en grands caracteres, Annuler ne cache pas l'action principale`() {
        fill("A.MP4" to null, "B.MP4" to null, settings = QueueSettings(paused = true))
        openSend()
        waitFor("Reprendre l'envoi")
        val list = screen.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("En attente : 2"))
        screen.onNodeWithText("En attente : 2").performClick()
        takeOut("A.MP4")
        shot("envoi-retrait-3-police-2")
        val undo = screen.onNodeWithText("Annuler").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val resume = screen.onNodeWithText("Reprendre l'envoi").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("$undo $resume", undo.bottom <= resume.top)
    }

    @Test
    fun `retrait annule pendant une pause, la pause reste, et un second retrait rend le premier definitif`() {
        fill("A.MP4" to null, "B.MP4" to null, "C.MP4" to null, settings = QueueSettings(paused = true))
        openSend()
        waitFor("En attente : 3")
        screen.onNodeWithText("En attente : 3").performScrollTo().performClick()
        takeOut("A.MP4")
        takeOut("B.MP4")
        waitFor("0 fichier sur 1")
        screen.waitUntil(20_000) { screen.onAllNodesWithText("Annuler").fetchSemanticsNodes().size == 1 }
        screen.onNodeWithText("Annuler").performClick()
        waitFor("0 fichier sur 2")
        assertEquals(listOf("B.MP4", "C.MP4"), names())
        assertNull(scheduler.getPendingJob(SendJobService.JOB_ID))
        queue { assertTrue(it.state.value.settings.paused) }
    }

    @Test
    fun `onglet quitte pendant le delai, le retrait est acquis`() {
        fill("A.MP4" to null, "B.MP4" to null)
        openSend()
        waitFor("En attente : 2")
        screen.onNodeWithText("En attente : 2").performScrollTo().performClick()
        takeOut("A.MP4")
        screen.onNodeWithText("Carte").performClick()
        gone("Annuler")
        screen.onNodeWithText("Envoi").performClick()
        waitFor("0 fichier sur 1")
        assertEquals(listOf("B.MP4"), names())
    }

    private val login = QueueSettings(blockedBy = "Google demande votre accord. Ouvrez l'appli, puis reconnectez-vous dans l'onglet Envoi.")

    @Test
    fun `Drive reconnecte, l'envoi repart sans autre appui`() {
        fill("DJI_20261018143205_0001_W.MP4" to null, settings = login)
        openSend()
        waitFor("L'envoi reprendra ensuite tout seul")
        // Rien ne repart tant que rien n'a été demandé, même si l'accord change ailleurs.
        val settings = DriveSettingsStore.get(context)
        settings.update { it.copy(consentAtMs = 1) }
        screen.waitForIdle()
        assertNull(scheduler.getPendingJob(SendJobService.JOB_ID))
        // Le simulateur n'a pas les écrans de Google : la demande échoue, puis l'accord est posé à la main.
        screen.onNodeWithText("Se reconnecter à Drive").performClick()
        screen.waitUntil(20_000) { settings.settings.value.consentAtMs == null && DriveEssay.busy.value == null }
        screen.waitForIdle()
        assertNull(scheduler.getPendingJob(SendJobService.JOB_ID))
        settings.update { it.copy(consentAtMs = 2) }
        screen.waitUntil(20_000) { scheduler.getPendingJob(SendJobService.JOB_ID) != null }
        gone("Google demande de nouveau votre accord")
        queue { assertNull(it.state.value.settings.blockedBy) }
    }

    @Test
    fun `Drive reconnecte, un envoi mis en pause a la main reste en pause`() {
        fill("DJI_20261018143205_0001_W.MP4" to null, settings = login)
        openSend()
        waitFor("L'envoi reprendra ensuite tout seul")
        val settings = DriveSettingsStore.get(context)
        screen.onNodeWithText("Se reconnecter à Drive").performClick()
        screen.waitUntil(20_000) { settings.settings.value.consentAtMs == null && DriveEssay.busy.value == null }
        // Google abandonné, puis l'envoi mis en pause. L'accord ne revient que plus tard, depuis les réglages.
        queue { it.updateSettings { s -> s.copy(paused = true) } }
        waitFor("Ensuite, appuyez sur « Reprendre l'envoi »")
        settings.update { it.copy(consentAtMs = 2) }
        waitFor("à votre demande")
        assertNull(scheduler.getPendingJob(SendJobService.JOB_ID))
        queue { assertTrue(it.state.value.settings.paused) }
    }

    @Test
    @Config(fontScale = 2f)
    fun `accord a redonner, police doublee, l'action reste visible`() {
        fill("DJI_20261018143205_0001_W.MP4" to null, settings = login)
        openSend()
        waitFor("Google demande de nouveau votre accord")
        screen.onNodeWithText("Se reconnecter à Drive").assertIsDisplayed()
        assertSeen("Google demande de nouveau votre accord", above = "Se reconnecter à Drive")
        shot("envoi-accord-police-2")
    }

    @Test
    fun `copie refaite et arrivee, rien a refaire`() {
        fill("DJI_20261018151210_0002_T.MP4" to RECOPY, "DJI_20261018151210_0002_T_2.MP4" to null)
        change("DJI_20261018151210_0002_T.MP4") { it.copy(upload = it.upload.copy(expectedSha256 = "bon", startedAtMs = 1)) }
        change("DJI_20261018151210_0002_T_2.MP4") { it.copy(status = ItemStatus.SENT, upload = it.upload.copy(sha256 = "bon", startedAtMs = 2)) }
        openSend()
        waitFor("Rien à refaire")
        waitFor("Choisir quoi envoyer")
        // Déjà réparé : ni alerte, ni relance, ni bilan vert.
        for (text in listOf("incomplet", "en échec", "Relancer", "arrivés et vérifiés")) screen.onAllNodes(contains(text)).assertCountEquals(0)
        shot("envoi-rien-a-refaire")
    }

    @Test
    fun `pendant l'envoi, avancement fixe, attente de Google et SSD debranche`() {
        network(NetworkCapabilities.TRANSPORT_WIFI)
        fill("DJI_20261018143205_0001_W.MP4" to null, "DJI_20261018143205_0001_Z.MP4" to null)
        openSend()
        val run = checkNotNull(RunHub.start(context, RunKind.QUEUE, "File d'envoi"))
        try {
            run.overall(Overall(3_000_000_000, 8_400_000_000, "35 %", "0 fichier sur 2 - 3 Go sur 8,4 Go"))
            for (step in 1L..3) {
                run.onProgress(Phase.UPLOAD, step * 40_000_000, 8_400_000_000)
                ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
                Thread.sleep(1_050)
            }
            waitFor("Reste ")
            shot("envoi-cours-1")
            for (name in listOf("DJI_20261018143205_0001_W.MP4", "DJI_20261018143205_0001_Z.MP4")) {
                change(name) { it.copy(attempts = 1, problem = SLOW, retryAtMs = System.currentTimeMillis() + 600_000) }
            }
            waitFor("Nouvel essai automatique dans 10 min")
            shot("envoi-cours-2-google")
            run.message("SSD débranché. Rebranchez-le : l'envoi reprendra où il en était.", needsAction = true)
            waitFor("SSD débranché. Rebranchez-le")
            // « En pause » laisserait croire à une pause demandée.
            screen.onAllNodes(contains("En pause")).assertCountEquals(0)
            shot("envoi-cours-3-ssd")
        } finally {
            run.finish(RunOutcome.CANCELLED, "Essai")
        }
    }

    @Test
    fun `bilan de fin, vols incomplets nommes en entier`() {
        fill("DJI_20261018143205_0001_W.MP4" to null, "DJI_20261018143205_0001_T.MP4" to SLOW)
        change("DJI_20261018143205_0001_W.MP4") { it.copy(status = ItemStatus.SENT) }
        openSend()
        // Appli rouverte depuis la fin : la file suffit.
        waitFor("Vol 0001 du 18/10/2026 à 14 h 32 : il manque DJI_20261018143205_0001_T.MP4")
        shot("envoi-bilan-1-rouvert")
        val message = "2 fichiers sauvegardés et vérifiés, 1 envoyé et vérifié, 1 échec. Ne pas formater la carte : une seule copie vérifiée, sur le SSD.\n" +
            "Vol 0001 du 18/10/2026 à 14 h 32 : il manque DJI_20261018143205_0001_T.MP4 dans Drive."
        checkNotNull(RunHub.start(context, RunKind.QUEUE, "File d'envoi")).finish(RunOutcome.PARTIAL, message)
        waitFor("Terminé avec des échecs")
        waitFor("il manque DJI_20261018143205_0001_T.MP4 dans Drive.")
        screen.onNode(contains("il manque DJI_20261018143205_0001_T.MP4 dans Drive.")).performScrollTo()
        shot("envoi-bilan-2-fin")
        change("DJI_20261018143205_0001_T.MP4") { it.copy(status = ItemStatus.SENT, problem = null) }
        waitFor("Les fichiers de cette liste sont arrivés et vérifiés.")
        waitFor("Avant de formater une carte, regardez l'onglet Carte.")
        screen.onAllNodes(contains("1 échec")).assertCountEquals(0)
    }
}

/** Choix du dossier d'arrivée, sans Google. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = S24)
class DestinationScreensTest {
    @get:Rule(order = 0)
    val fresh = FreshApp()

    @get:Rule(order = 1)
    val screen = createComposeRule()

    private fun folder(name: String) = DriveItem(name, name, DriveClient.FOLDER_TYPE, null, true, null, null, false)

    private fun show(root: String, year: Int, folders: Int = 2) {
        val name = "$year-08-02 Rex - Chamrousse"
        val ui = SendUi(
            SendStep.DESTINATION, entries = listOf(LocalEntry("a", name, true)), chosen = setOf("a"), mode = FolderMode.KEEP_FOLDER,
            plan = SendPlan(name, listOf(video("DJI_20260802143205_0001_W.MP4"))),
            drivePath = listOf(folder(root)), driveFolders = (1..folders).map { folder("$year-07-%02d Rex - Vif".format(it)) },
            date = LocalDate.of(year, 8, 2),
        )
        screen.setContent { EsamTheme { Surface { DestinationScreen(ui, mobileByDefault = false) } } }
    }

    private fun top(text: String) = screen.onNodeWithText(text, substring = true).getUnclippedBoundsInRoot().top

    @Test
    fun `dossier d'abord, donnees mobiles ensuite, annee differente annoncee`() {
        show("2020", 2020)
        screen.onNodeWithText("Intervention de 2020", substring = true).assertIsDisplayed()
        assertTrue(top("Intervention de 2020") < top("Google Drive / 2020"))
        assertTrue(top("Nouvelle intervention") < top("Utiliser aussi les données mobiles"))
        screen.onNodeWithText("Wi-Fi seulement.", substring = true).assertIsDisplayed()
        screen.shot("envoi-destination-autre-annee")
    }

    @Test
    fun `dossier d'une mauvaise annee signale`() {
        show("2026", 2020)
        screen.onNodeWithText("L'intervention est de 2020", substring = true).assertIsDisplayed()
        screen.shot("envoi-destination-mauvaise-annee")
    }

    @Test
    fun `beaucoup de dossiers, le reglage du reseau reste proche`() {
        show(LocalDate.now().year.toString(), LocalDate.now().year, folders = 20)
        screen.onNodeWithText("Intervention de", substring = true).assertDoesNotExist()
        screen.onNodeWithText("Utiliser aussi les données mobiles").assertIsDisplayed()
        screen.onNodeWithText("Voir les 15 autres dossiers").performClick()
        screen.onNodeWithText("Voir les 15 autres dossiers").assertDoesNotExist()
    }
}
