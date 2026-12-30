/* États rares ou de passage, rendus pour être relus en image : fichiers en cours d'envoi, historique ouvert, grande largeur, essais. */
package fr.julok.esamsauvegarde

import android.app.Notification
import android.app.NotificationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.robolectric.shadows.ShadowNetworkCapabilities
import android.os.BatteryManager
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import android.app.Activity
import android.content.Intent
import fr.julok.esamsauvegarde.copy.CopyMemory
import java.io.File
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], shadows = [ShadowFileCalls::class], qualifiers = PHONE)
class StateScreensTest : PluggedScreens() {
    private val target = BackupTarget("2026", "2026-10-18 Dolly et Max - Mont Granier", "Drone M30T")

    /** Fichiers en cours : seul le service les publie, et il ne travaille pas dans un test. [FreshApp] remet cet état à zéro. */
    private fun publish(live: Map<Long, FileProgress>) {
        val field = SendJobService::class.java.getDeclaredField("mutableLive").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (field.get(null) as MutableStateFlow<Map<Long, FileProgress>>).value = live
    }

    private fun network(vararg transports: Int, validated: Boolean = true) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        transports.forEach { shadowOf(capabilities).addTransportType(it) }
        if (validated) shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, capabilities)
    }

    private fun sending(name: String) {
        network(NetworkCapabilities.TRANSPORT_WIFI)
        connectDrive()
        val size = 4_200_000_000
        val files = listOf("W", "Z", "T").map {
            PlannedFile(listOf(target.intervention, "Drone M30T"), "DJI_20261018143205_0001_$it.MP4", listOf(SourcePart("content://$it", size)), size, 0, "video/mp4")
        }
        val queue = runBlocking(Dispatchers.IO) { QueueStore.get(context) }
        runBlocking(Dispatchers.IO) { queue.add(SendPlan("Essai", files), TargetFolder("annee", "2026"), 1) }
        val ids = queue.state.value.items.map { it.id }
        refresh()
        val run = checkNotNull(RunHub.start(context, RunKind.QUEUE, "File d'envoi"))
        try {
            run.overall(Overall(6_300_000_000, 12_600_000_000, "50 %", "1 fichier sur 3 - 6,3 Go sur 12,6 Go"))
            publish(mapOf(ids[0] to FileProgress(FileProgress.Stage.CHECKING, size), ids[1] to FileProgress(FileProgress.Stage.SENDING, size / 2)))
            screen.onNodeWithText("Envoi").performClick()
            waitFor("En cours : 2")
            shot(name)
        } finally {
            run.finish(RunOutcome.CANCELLED, "Essai")
        }
    }

    @Test
    fun `envoi, deux fichiers en cours`() = sending("etat-envoi-en-cours")

    @Test
    @Config(qualifiers = "+notnight", fontScale = 2f)
    fun `envoi, deux fichiers en cours, theme clair et police doublee`() = sending("etat-envoi-en-cours-clair-2")

    /** Le bilan arrive au-dessus de la liste déjà affichée : sans aide, elle garderait sa place et le cacherait. */
    @Test
    fun `envoi fini avec des echecs, le bilan se voit sans defiler`() {
        network(NetworkCapabilities.TRANSPORT_WIFI)
        connectDrive()
        val size = 4_200_000_000
        // Assez de lignes pour dépasser l'écran : une liste courte montre tout, et ne prouverait rien.
        val files = (1..8).map { PlannedFile(listOf(target.intervention, "Drone M30T"), "DJI_2026101814320${it}_000${it}_T.MP4", listOf(SourcePart("content://$it", size)), size, 0, "video/mp4") }
        val queue = runBlocking(Dispatchers.IO) { QueueStore.get(context) }
        runBlocking(Dispatchers.IO) {
            queue.add(SendPlan("Essai", files), TargetFolder("annee", "2026"), 1)
            queue.state.value.items.forEachIndexed { i, item ->
                queue.modify(item.id) { it.copy(status = ItemStatus.FAILED, lastPassDone = true, problem = if (i < 4) "Accès refusé au dossier" else "Fichier absent du SSD") }
            }
        }
        refresh()
        val run = checkNotNull(RunHub.start(context, RunKind.QUEUE, "File d'envoi"))
        screen.onNodeWithText("Envoi").performClick()
        waitFor("Accès refusé au dossier")
        run.finish(RunOutcome.PARTIAL, "8 fichiers sauvegardés et vérifiés, 8 échecs. Ne pas formater la carte : une seule copie vérifiée, sur le SSD.")
        waitFor("Terminé avec des échecs")
        screen.waitForIdle()
        shot("etat-envoi-fini-echec")
        screen.onNode(contains("Ne pas formater la carte")).assertIsDisplayed()
    }

    @Test
    fun `historique, une ligne ouverte`() {
        showBackup(target, CardSafety(complete = true, saved = 3, toSend = 3), RunOutcome.VERIFIED, "Sauvegarde terminée. 3 fichiers copiés et vérifiés.\nNe pas formater la carte : une seule copie vérifiée, sur le SSD.")
        screen.onNodeWithText("Historique").performClick()
        waitFor("Sauvegarde de la carte")
        screen.onAllNodes(contains("Sauvegarde de la carte")).onFirst().performClick()
        waitFor("Ne pas formater")
        shot("etat-historique-ouvert")
    }

    private fun settled() {
        screen.waitForIdle()
        screen.waitUntil(20_000) { screen.onAllNodes(contains("Lecture")).fetchSemanticsNodes().isEmpty() }
    }

    private fun files(prefix: String) {
        connectDrive()
        refresh()
        screen.onNodeWithText("Fichiers").performClick()
        waitFor("Stockage temporaire")
        screen.onNode(contains("Stockage temporaire")).performClick()
        settled()
        shot("$prefix-ssd")
        screen.onNode(contains("Stockage définitif")).performScrollTo().performClick()
        // L'onglet calcule son état à part : le dossier du SSD disparaît quand Drive prend sa place.
        screen.waitUntil(20_000) { screen.onAllNodes(hasText("ESAM")).fetchSemanticsNodes().isEmpty() }
        shot("$prefix-drive")
    }

    @Test
    fun `fichiers, SSD puis Drive`() {
        recordCard()
        files("etat-fichiers")
    }

    private fun essays(name: String) {
        connectDrive()
        refresh()
        screen.onNodeWithContentDescription("Réglages").performClick()
        screen.onNodeWithText("Essais techniques").performScrollTo().performClick()
        waitFor("1. Carte mémoire")
        shot(name)
        screen.onNode(contains("Essai A : Drive")).performScrollTo().performClick()
        waitFor("2. Dossier de test")
        shot("$name-drive")
    }

    @Test
    @Config(qualifiers = "+notnight")
    fun `essais, theme clair`() = essays("etat-essais-clair")

    @Test
    @Config(fontScale = 2f)
    fun `essais, police doublee`() = essays("etat-essais-police-2")

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port-night-xhdpi")
    fun `grande largeur`() {
        showBackup(target, CardSafety(complete = true, saved = 3, toSend = 3, sent = 3))
        waitFor("La carte peut être formatée dans l'appareil")
        shot("etat-large-carte")
        screen.onNodeWithText("Envoi").performClick()
        screen.waitForIdle()
        shot("etat-large-envoi")
    }

    /** Le bilan prend la place : l'état des supports reste en haut, et « Changer » à un appui. */
    @Test
    fun `accueil avec un bilan, les supports tiennent en une ligne qui s'ouvre`() {
        showBackup(target, CardSafety(complete = true, saved = 3, toSend = 3, sent = 3))
        waitFor("Carte et SSD branchés")
        screen.onNodeWithText("Carte et SSD branchés").assertIsDisplayed()
        screen.onAllNodes(contains("Source originelle")).assertCountEquals(0)
        screen.onNodeWithText("Carte et SSD branchés").performClick()
        waitFor("Source originelle")
        screen.waitForIdle()
        shot("etat-supports-ouverts")
    }

    private fun battery(percent: Int, charging: Boolean, name: String, text: String) {
        shadowOf(context.getSystemService(BatteryManager::class.java)).run {
            setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, percent)
            setIsCharging(charging)
        }
        screen.onNode(hasContentDescription("Réglages")).performClick()
        waitFor(text)
        screen.onNode(contains(text)).performScrollTo()
        shot(name)
    }

    @Test
    fun `reglages, batterie en charge`() = battery(82, true, "etat-batterie-charge", "82 %, en charge")

    @Test
    fun `reglages, batterie faible`() = battery(18, false, "etat-batterie-faible", "Batterie à 18 %, et le téléphone ne se recharge pas")

    /** Entier au-dessus du bouton : [assertIsDisplayed] se contente d'un bord visible. */
    private fun assertAbove(text: String, action: String) {
        val bottom = screen.onNode(contains(text)).getUnclippedBoundsInRoot().bottom
        val top = screen.onNode(contains(action)).getBoundsInRoot().top
        assertTrue("« $text » finit à $bottom, « $action » commence à $top", bottom < top)
    }

    /** Le seul écran où l'on tape : date, animal et lieu se voient ensemble. */
    @Test
    fun `carte analysee, les trois champs tiennent sans defiler`() {
        refresh()
        waitFor("Analyser la carte")
        screen.onNodeWithText("Analyser la carte").performClick()
        waitFor("Même intervention ?")
        assertAbove("Commune ou lieu", "Ni animal ni lieu")
    }

    /** Le bouton ouvre lui-même le choix : passer par l'accueil ramènerait à « Analyser la carte », sur le même SSD plein. */
    @Test
    fun `SSD plein, le bouton ouvre le choix du SSD, puis l'accueil une fois choisi`() {
        recordCard(count = 1)
        SimulatedRoom.blocks = 1
        refresh()
        waitFor("Analyser la carte")
        screen.onNodeWithText("Analyser la carte").performClick()
        waitFor("Pas assez de place sur le SSD")

        fun askForSsd(): Intent {
            screen.onNodeWithText("Changer de SSD").performClick()
            val asked = checkNotNull(shadowOf(screen.activity).nextStartedActivityForResult) { "Aucun choix demandé" }.intent
            assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, asked.action)
            return asked
        }
        // Choix annulé : rien ne bouge, les saisies non plus.
        val cancelled = askForSsd()
        screen.runOnUiThread { shadowOf(screen.activity).receiveResult(cancelled, Activity.RESULT_CANCELED, null) }
        screen.waitForIdle()
        screen.onNodeWithText("Pas assez de place sur le SSD").assertIsDisplayed()

        FakeDocuments.volumes["SSD2-0002"] = temporary.newFolder("ssd2").also { File(it, "ESAM").mkdirs() }
        val chosen = askForSsd()
        screen.runOnUiThread { shadowOf(screen.activity).receiveResult(chosen, Activity.RESULT_OK, Intent().setData(FakeDocuments.tree("SSD2-0002"))) }
        waitFor("Sauvegarder une carte")
        screen.waitUntil(20_000) { CopyMemory(context).ssd == FakeDocuments.tree("SSD2-0002") }
        screen.onAllNodes(contains("Pas assez de place")).assertCountEquals(0)
    }

    @Test
    fun `essai B, son bouton est fixe en bas`() {
        refresh()
        screen.onNode(hasContentDescription("Réglages")).performClick()
        screen.onNodeWithText("Essais techniques").performScrollTo().performClick()
        waitFor("1. Carte mémoire")
        waitFor("Il manque la vidéo : voir le point 3.")
        assertAbove("Chercher les vidéos", "Il manque la vidéo")
        val root = screen.onRoot().getBoundsInRoot().bottom
        assertTrue(screen.onNodeWithText("Copier et vérifier").getBoundsInRoot().bottom < root - 80.dp)
        screen.onNodeWithText("Copier et vérifier").assertIsDisplayed()
    }

    /** Une notification ne se rend pas en image ici : ses mots, au moins, sont relus. */
    @Test
    fun `alerte batterie, ce qu'il faut faire est ecrit`() {
        RunNotifications.batteryLow(context, "Batterie à 20 %. Rechargez le téléphone.")
        val shown = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.last()
        assertEquals("Batterie faible", shown.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Batterie à 20 %. Rechargez le téléphone.", shown.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }
}
