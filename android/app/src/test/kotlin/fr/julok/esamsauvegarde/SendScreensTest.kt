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
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import fr.julok.esamsauvegarde.core.drive.DamagedCopy
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.queue.FolderMode
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueSettings
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.drive.DriveEssay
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
import fr.julok.esamsauvegarde.ui.EsamTheme
import java.io.File
import java.time.Duration
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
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
        val elsewhere = "Pour un autre dossier : « Vider la file » (rien n'est effacé), puis choisissez de nouveau."
        val causes = listOf(
            "Le dossier d'arrivée est introuvable dans Drive. Rétablissez ce dossier ou votre accès, puis reprenez l'envoi.",
            "Le dossier d'arrivée est dans la corbeille de Drive. Sortez-le de la corbeille, puis reprenez l'envoi.",
            "Votre compte n'a pas le droit d'ajouter des fichiers dans le dossier d'arrivée. Demandez ce droit au responsable de Drive, puis reprenez l'envoi.",
        )
        fill("DJI_20261018143205_0001_W.MP4" to null)
        openSend()
        causes.forEachIndexed { rank, cause ->
            queue { it.updateSettings { s -> s.copy(blockedBy = "$cause $elsewhere") } }
            waitFor(cause)
            assertSeen(cause, above = "Reprendre l'envoi")
            shot("envoi-dossier-perdu-${rank + 1}")
        }
        // Le bouton nommé par la consigne existe, plus bas dans la liste.
        screen.onNode(hasScrollToIndexAction()).performScrollToNode(contains("Vider la file"))
        screen.onNodeWithText("Vider la file").assertIsDisplayed()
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

    private fun show(root: String, year: Int, folders: Int = 2, plan: Boolean = true) {
        val name = "$year-08-02 Rex - Chamrousse"
        val ui = SendUi(
            SendStep.DESTINATION, entries = listOf(LocalEntry("a", name, true)), chosen = setOf("a"), mode = FolderMode.KEEP_FOLDER,
            plan = if (plan) SendPlan(name, listOf(video("DJI_20260802143205_0001_W.MP4"))) else null,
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

    @Test
    fun `dossiers de Drive sans envoi en cours`() {
        show("2026", 2026, plan = false)
        screen.onNodeWithText("Nouveau dossier").assertIsDisplayed()
        screen.onNodeWithText("Terminer").assertIsDisplayed()
        screen.onNodeWithText("Envoyer ici", substring = true).assertDoesNotExist()
        screen.shot("envoi-dossiers-hors-envoi")
    }
}
