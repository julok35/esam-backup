/* États que les autres essais d'écran ne montrent pas : premier lancement, notifications coupées, calendrier, saisies gardées. */
package fr.julok.esamsauvegarde

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.backup.Operation
import fr.julok.esamsauvegarde.backup.PluggedCard
import fr.julok.esamsauvegarde.backup.SdCard
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.finishedTitle
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.ui.dayName
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun mute(context: Context) = shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)

/** Appli neuve : ni carte, ni SSD, ni compte. Chaque onglet dit quoi faire. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE)
class FirstLaunchTest {
    @get:Rule(order = 0)
    val fresh = FreshApp()

    @get:Rule(order = 1)
    val screen = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = screen.waitUntil(20_000) { screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun walk(prefix: String) {
        waitFor("Pour commencer")
        screen.onNodeWithText("Choisir la carte").assertIsDisplayed()
        screen.shot("$prefix-1-carte")
        screen.onNodeWithText("Envoi").performClick()
        waitFor("Drive n'est pas connecté")
        screen.shot("$prefix-2-envoi")
        screen.onNodeWithText("Fichiers").performClick()
        waitFor("Pas encore choisie")
        screen.shot("$prefix-3-fichiers")
        screen.onNodeWithText("Historique").performClick()
        waitFor("Chaque sauvegarde et chaque envoi")
        screen.shot("$prefix-4-historique")
    }

    @Test
    fun `premier lancement, chaque onglet dit quoi faire`() = walk("premier")

    @Test
    @Config(qualifiers = "+notnight", fontScale = 2f)
    fun `premier lancement, theme clair et police doublee`() = walk("premier-clair-2")

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-night-xhdpi")
    fun `premier lancement, telephone couche`() = walk("premier-paysage")

    @Test
    fun `notifications coupees, dites dans les reglages`() {
        mute(RuntimeEnvironment.getApplication())
        screen.onNodeWithContentDescription("Réglages").performClick()
        waitFor("rien n'annoncera la fin")
        screen.onNodeWithText("Autoriser les notifications").performScrollTo()
        screen.shot("reglages-notifications-coupees")
        screen.onNodeWithText("Autoriser les notifications").performClick()
        val opened = generateSequence { shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity }.map(Intent::getAction).toList()
        assertEquals(true, Settings.ACTION_APP_NOTIFICATION_SETTINGS in opened)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], shadows = [ShadowFileCalls::class], qualifiers = PHONE)
class DesignScreensTest : PluggedScreens() {
    private val target = BackupTarget("2026", "2026-10-18 Dolly et Max - Mont Granier", "Drone M30T")

    private fun assertNever(text: String) = screen.onAllNodes(contains(text)).assertCountEquals(0)

    private fun analyse() {
        waitFor("Branchée")
        screen.onNodeWithText("Analyser la carte").performClick()
        waitFor("3 fichiers à copier")
    }

    @Test
    fun `saisies gardees d'un onglet a l'autre, jamais d'une analyse a l'autre`() {
        refresh()
        analyse()
        val animals = hasSetTextAction() and hasText("Animal ou animaux")
        screen.onNode(animals).performScrollTo().performTextInput("Ficelle")
        screen.onNodeWithText("Fichiers").performClick()
        waitFor("Actualiser")
        // Aussi le nom du premier support de la liste : l'onglet est le dernier.
        screen.onAllNodesWithText("Carte").onLast().performClick()
        waitFor("Ficelle")
        screen.onNodeWithContentDescription("Retour").performClick()
        analyse()
        // Peut-être une autre carte : le nom d'avant ne doit pas revenir tout seul.
        assertNever("Ficelle")
    }

    @Test
    fun `notifications coupees, aucun son n'est promis pendant la copie`() {
        mute(context)
        BackupMemory(context).operation = Operation(target, "2026-10-18T10:00:00.000Z", "carte-1", send = false)
        refresh()
        val run = checkNotNull(RunHub.start(context, RunKind.BACKUP, "Carte"))
        try {
            run.overall(Overall(48_000_000_000, 78_000_000_000, "61 %", "52 fichiers sur 84 - 24 Go sur 39 Go"))
            waitFor("aucun son n'annoncera la fin")
            assertNever("Vous pouvez verrouiller")
            screen.onNodeWithText("Autoriser les notifications").assertIsEnabled()
            shot("copie-notifications-coupees")
        } finally {
            run.finish(RunOutcome.CANCELLED, "Essai")
        }
    }

    private fun calendar(name: String) {
        refresh()
        analyse()
        screen.onNode(contains("octobre 2026")).performScrollTo().performClick()
        waitFor("Choisir")
        // Calendrier de Material : son bouton d'année fait 40 dp, et ne se règle pas.
        screen.shot(name, ours = false)
        screen.onNodeWithText("Choisir").assertIsDisplayed()
    }

    @Test
    fun `calendrier`() = calendar("calendrier")

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-night-xhdpi")
    fun `calendrier, telephone couche`() = calendar("calendrier-paysage")

    /** Rien n'est noté sur le SSD : [safety] nul si la sauvegarde a été interrompue. */
    private fun nothingRecorded(safety: CardSafety?) {
        val card = PreparedBackup.inspect(SdCard(context, FakeDocuments.tree("1234-ABCD")), SsdStore(context, FakeDocuments.tree("SSD1-0001")), 0)
        BackupMemory(context).operation = Operation(target, "2026-10-18T10:00:00.000Z", card.fingerprint.id, send = true, safety = safety)
        refresh()
        screen.waitUntil(20_000) { (BackupModel.state.value.plugged as? PluggedCard.Known)?.isLast == true }
        waitFor("Carte et SSD branchés")
        val advice = BackupModel.state.value.plugged.advice
        assertTrue(advice, advice.startsWith("Ne pas formater") && "dernière sauvegarde" !in advice)
        assertNever("Branchez celui de la dernière sauvegarde")
        assertNever("autre SSD")
        assertNever("Changer de SSD")
        waitFor("Ne pas formater")
    }

    @Test
    fun `sauvegarde interrompue avant le premier fichier, le bon SSD n'est pas dit autre`() {
        nothingRecorded(safety = null)
        screen.onNodeWithText("Reprendre la sauvegarde").assertIsEnabled()
        shot("carte-interrompue-rien-copie")
    }

    @Test
    fun `sauvegarde finie sans un seul fichier copie, le bon SSD n'est pas dit autre`() {
        nothingRecorded(CardSafety(complete = false, saved = 0))
        waitFor("Aucun fichier de cette carte n'est sur ce SSD.")
        screen.onNodeWithText("Analyser la carte").assertIsEnabled()
        shot("carte-finie-rien-copie")
    }

    @Test
    fun `carte sauvegardee sur un autre SSD, sa sauvegarde n'est pas dite perdue`() {
        showBackup(target, CardSafety(complete = true, saved = 3, toSend = 3, sent = 3))
        waitFor("La carte peut être formatée dans l'appareil")
        // Un SSD de même nom, déjà utilisé, mais sans cette sauvegarde ni sa fiche.
        File(FakeDocuments.volumes.getValue("SSD1-0001"), "ESAM").apply { deleteRecursively(); mkdirs() }
        FakeDocuments.unplugged += "SSD1-0001"
        waitFor("Branchez le SSD pour contrôler cette carte")
        FakeDocuments.unplugged.clear()
        waitFor("Branchez celui de la dernière sauvegarde.")
        waitFor("Au dernier contrôle")
        assertNever("peut être formatée")
        // Le bouton plein suit le conseil, et les supports ne disent pas que tout va bien.
        waitFor("Changer de SSD")
        waitFor("Carte branchée, autre SSD")
        screen.onAllNodes(hasText("Analyser la carte")).assertCountEquals(0)
        shot("carte-autre-ssd")
    }

    private fun fill(status: ItemStatus, problem: String?) = runBlocking(Dispatchers.IO) {
        val name = "DJI_20261018143205_0001_W.MP4"
        val file = PlannedFile(listOf(target.intervention, "Drone M30T"), name, listOf(SourcePart("content://$name", 4_200_000_000)), 4_200_000_000, 0, "video/mp4")
        val queue = QueueStore.get(context)
        queue.add(SendPlan(target.intervention, listOf(file)), TargetFolder("annee", "2026"), 1)
        queue.modify(queue.state.value.items.single().id) { it.copy(status = status, lastPassDone = true, problem = problem) }
    }

    @Test
    fun `sauvegarde a refaire, le bouton mene a l'onglet Carte, puis retrait confirme`() {
        connectDrive()
        fill(ItemStatus.FAILED, "Ce fichier du SSD n'est plus identique à celui de la carte. Il n'est pas envoyé : gardez la carte.")
        refresh()
        screen.onNodeWithText("Envoi").performClick()
        waitFor("Ouvrir l'onglet Carte")
        waitFor("Ne pas formater la carte : des fichiers ne sont pas dans Drive.")
        shot("envoi-ouvrir-carte")
        screen.onNodeWithText("Ouvrir l'onglet Carte").performClick()
        waitFor("Analyser la carte")
        screen.onNodeWithText("Envoi").performClick()
        waitFor("Ouvrir l'onglet Carte")
        screen.onNodeWithContentDescription("Autres actions", substring = true).performScrollTo().performClick()
        waitFor("Retirer de la file")
        screen.onNodeWithText("Retirer de la file").performClick()
        waitFor("Le fichier reste sur le SSD.")
        shot("envoi-retire")
    }

    @Test
    fun `titre de la notification de fin, jamais plus rassurant que la carte`() {
        val done = "Sauvegarde terminée. 3 fichiers copiés et vérifiés."
        assertEquals("Copie sur le SSD terminée. Ne pas formater.", finishedTitle(RunOutcome.VERIFIED, RunKind.BACKUP, done))
        val both = CardSafety(complete = true, saved = 3, toSend = 3, sent = 3).advice
        assertEquals("Deux copies vérifiées. Ouvrez l'appli avant de formater.", finishedTitle(RunOutcome.VERIFIED, RunKind.BACKUP, "$done\n$both"))
        assertEquals("Réussi et vérifié", finishedTitle(RunOutcome.VERIFIED, RunKind.QUEUE, "Envoi terminé."))
        assertEquals("Terminé avec des échecs", finishedTitle(RunOutcome.PARTIAL, RunKind.BACKUP, done))
    }

    @Test
    fun `jours de l'historique`() {
        val today = LocalDate.of(2026, 12, 30)
        assertEquals(listOf("Aujourd'hui", "Hier", "Dimanche 18 octobre 2026", "Date inconnue"), listOf(today, today.minusDays(1), LocalDate.of(2026, 10, 18), null).map { dayName(it, today) })
    }
}
