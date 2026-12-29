/* Parcours complet dans les vrais écrans, avec des supports simulés. Garde une image de chaque écran. */
package fr.julok.esamsauvegarde

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Environment
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.backup.Operation
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.send.QueueFeed
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendModel
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Largeur et hauteur utiles du Galaxy S24 Ultra.
@Config(sdk = [34], shadows = [ShadowFileCalls::class], qualifiers = "w412dp-h915dp-xhdpi")
class ScreensTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @get:Rule
    val screen = createAndroidComposeRule<MainActivity>()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun plug() {
        FakeDocuments.install()
        val card = temporary.newFolder("carte")
        val media = File(card, "DCIM/DJI_001").apply { mkdirs() }
        val shot = LocalDateTime.of(2026, 10, 18, 14, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        for (name in listOf("DJI_20261018143205_0001_W.MP4", "DJI_20261018143205_0001_T.MP4", "DJI_20261018143205_0001_W.SRT")) {
            File(media, name).apply { writeBytes(ByteArray(40_000)) }.setLastModified(shot)
        }
        val ssd = temporary.newFolder("ssd")
        for (path in listOf("2026/2026-10-18 Dolly et Max - Mont Granier/Drone M30T", "2026/2026-08-02 Rex - Chamrousse", "2025/2025-05-01 Lili - Vif")) {
            File(ssd, "ESAM/01 - Secours/$path").mkdirs()
        }
        File(ssd, "ESAM/01 - Secours/2026/2026-08-02 Rex - Chamrousse/DJI_20260802101500_0004_Z.MP4").writeBytes(ByteArray(9_000))
        FakeDocuments.volumes["1234-ABCD"] = card
        FakeDocuments.volumes["SSD1-0001"] = ssd
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(FakeDocuments.tree("1234-ABCD"), read)
        context.contentResolver.takePersistableUriPermission(FakeDocuments.tree("SSD1-0001"), read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        CopyMemory(context).apply {
            this.card = FakeDocuments.tree("1234-ABCD")
            this.ssd = FakeDocuments.tree("SSD1-0001")
        }
        BackupModel.leave()
        SendModel.close()
    }

    private fun connectDrive() = DriveSettingsStore.get(context).update {
        it.copy(email = "essai@example.org", folder = DriveFolder("annee", "2026", null))
    }

    /** Relit ce qui est enregistré, comme au retour dans l'appli. */
    private fun refresh() {
        CopyModel.refresh(context)
        BackupModel.refresh(context)
    }

    private fun waitFor(text: String) = screen.waitUntil(20_000) {
        screen.onAllNodes(contains(text)).fetchSemanticsNodes().isNotEmpty()
    }

    /** L'écran met des espaces insécables : le test écrit des espaces simples. */
    private fun contains(text: String) = SemanticsMatcher("contient « $text »") { node ->
        val shown = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
        shown.any { text in it.replace('\u00A0', ' ') }
    }

    private fun waitForSsd() = screen.waitUntil(20_000) { screen.onAllNodesWithText("Branché").fetchSemanticsNodes().isNotEmpty() }

    private fun shot(name: String) {
        screen.waitForIdle()
        val folder = File(System.getProperty("esam.captures") ?: return).apply { mkdirs() }
        File(folder, "$name.png").outputStream().use {
            screen.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun field(label: String): SemanticsMatcher = hasText(label) and hasSetTextAction()

    @Test
    fun `de la carte branchee au bouton de sauvegarde`() {
        connectDrive()
        BackupMemory(context).rememberSource("Kévin")
        BackupMemory(context).rememberSource("Drone M30T")
        refresh()
        waitFor("Branchée")
        shot("carte-1-prete")
        screen.onNodeWithText("Analyser la carte").performClick()
        waitFor("3 fichiers à copier")
        shot("carte-2-analysee")
        // L'intervention du même jour est proposée, et reste un choix explicite.
        screen.onNodeWithText("2026-10-18 Dolly et Max - Mont Granier").performScrollTo().performClick()
        waitFor("Dossier : 2026-10-18 Dolly et Max - Mont Granier")
        screen.onNodeWithText("Nouvelle intervention").performScrollTo().performClick()
        screen.onNode(field("Animal ou animaux")).performScrollTo().performTextInput("Rex")
        screen.onNode(field("Commune ou lieu")).performScrollTo().performTextInput("Vif")
        waitFor("Dossier : 2026-10-18 Rex - Vif")
        // Un appareil déjà utilisé se choisit en un appui.
        screen.onNodeWithText("Drone M30T").performScrollTo().performClick()
        screen.onNode(hasText("Drone M30T") and hasSetTextAction()).assertExists()
        shot("carte-3-saisie")
        // Replié, l'ordre de copie reste lisible ; un appui montre les choix.
        screen.onNodeWithText("Les plus anciens d'abord").performScrollTo().performClick()
        screen.onNodeWithText("Thermique (T)").performScrollTo().performClick()
        waitFor("Thermique (T), puis le reste. Les plus anciens d'abord")
        shot("carte-3b-ordre")
        screen.onNodeWithText("Envoyer chaque fichier dès qu'il est copié").performScrollTo().performClick()
        waitFor("La copie peut être plus lente.")
        shot("carte-3c-envoi")
        // Le bouton reste visible, quel que soit le défilement.
        screen.onNodeWithText("Sauvegarder et envoyer").assertIsEnabled()
        screen.onNodeWithContentDescription("Retour").performClick()
        waitFor("Analyser la carte")
    }

    @Test
    fun `carte absente signalee avant tout appui`() {
        FakeDocuments.unplugged += "1234-ABCD"
        refresh()
        waitForSsd()
        waitFor("Pas branchée")
        screen.onNodeWithText("Branchez la carte").assertIsNotEnabled()
        shot("carte-0-absente")
    }

    @Test
    fun `sauvegarde en cours, support debranche, puis bilan`() {
        val target = BackupTarget("2026", "2026-10-18 Dolly et Max - Mont Granier", "Drone M30T")
        val memory = BackupMemory(context)
        memory.operation = Operation(target, "2026-10-18T10:00:00.000Z", "carte-1", send = true, olderSafe = false)
        refresh()
        waitForSsd()
        waitFor("Reprendre la sauvegarde")
        shot("carte-6-interrompue")

        val run = checkNotNull(RunHub.start(context, RunKind.BACKUP, "Carte"))
        try {
            run.message("Sauvegarde dans « ${target.intervention} »")
            run.overall(Overall(48_000_000_000, 78_000_000_000, "61 % - 52 fichiers", "52 fichiers sur 84 - 24 Go sur 39 Go"))
            for (step in 1L..3) {
                run.onProgress(Phase.COPY, step * 90_000_000, 4_000_000_000)
                ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
                Thread.sleep(1_050)
            }
            waitFor("61 %")
            shot("carte-4-en-cours")
            screen.onNodeWithText("Historique").performClick()
            waitFor("61 %")
            shot("historique-et-rappel")
            screen.onNodeWithText("Carte").performClick()
            run.message("La carte n'est plus branchée. Rebranchez-la : la copie reprendra toute seule.", needsAction = true)
            waitFor("Rebranchez-la")
            // Rien n'avance : pas de temps restant trompeur.
            waitFor("En pause")
            shot("carte-5-debranchee")
        } finally {
            memory.operation = memory.operation?.copy(
                cardId = "carte-1", safety = CardSafety(complete = true, saved = 84, toSend = 84, sent = 0), batchAtMs = 1,
            )
            run.finish(
                RunOutcome.VERIFIED,
                "Sauvegarde terminée. 84 fichiers copiés et vérifiés, 0 déjà sauvegardé, 0 échec.\n" +
                    "Vous pouvez retirer la carte, à l'arrêt.\nL'envoi vers Drive commence : gardez le SSD branché.\n" +
                    "Ne pas formater la carte : une seule copie vérifiée, sur le SSD.",
            )
        }
        refresh()
        waitForSsd()
        waitFor("Dernière carte : sauvegardée")
        shot("carte-7-bilan")
        // L'envoi terminé, l'ancien « Ne pas formater » ne doit plus contredire le bilan.
        memory.operation = memory.operation?.let { it.copy(safety = it.safety?.copy(sent = 84)) }
        refresh()
        waitFor("Drive : 84 fichiers vérifiés")
        screen.onAllNodes(contains("Ne pas formater")).assertCountEquals(0)
        shot("carte-8-deux-copies")
        screen.onNodeWithText("Historique").performClick()
        waitFor("Réussi et vérifié")
        shot("historique")
    }

    @Test
    fun `envoi pendant la copie, chacun visible depuis l'autre`() {
        connectDrive()
        val target = BackupTarget("2026", "2026-10-18 Dolly et Max - Mont Granier", "Drone M30T")
        BackupMemory(context).operation =
            Operation(target, "2026-10-18T10:00:00.000Z", "carte-1", send = true, olderSafe = false, sendWhileCopying = true)
        refresh()
        val copy = checkNotNull(RunHub.start(context, RunKind.BACKUP, "Carte"))
        val send = checkNotNull(RunHub.start(context, RunKind.QUEUE, "File d'envoi", alongside = true))
        QueueFeed.set(Coming(60, 30_000_000_000))
        try {
            copy.overall(Overall(48_000_000_000, 78_000_000_000, "61 %", "24 fichiers sur 84 - 24 Go sur 39 Go"))
            send.overall(Overall(9_000_000_000, 39_000_000_000, "23 %", "9 fichiers sur 84 - 9 Go sur 39 Go"))
            waitFor("L'envoi avance en même temps")
            waitFor("23 %")
            shot("double-1-carte")
            screen.onNodeWithText("Historique").performClick()
            waitFor("61 %")
            waitFor("23 %")
            shot("double-2-historique")
            screen.onNodeWithText("Envoi").performClick()
            waitFor("La copie de la carte continue")
            screen.onNodeWithText("Pause").assertIsEnabled()
            shot("double-3-envoi")
        } finally {
            QueueFeed.set(null)
            send.finish(RunOutcome.CANCELLED, "Essai")
            copy.finish(RunOutcome.CANCELLED, "Essai")
        }
    }

    @Test
    fun `envoi, des interventions du SSD jusqu'a la verification`() {
        screen.onNodeWithText("Envoi").performClick()
        connectDrive()
        refresh()
        waitFor("Choisir quoi envoyer")
        shot("envoi-1-vide")
        screen.onNodeWithText("Choisir quoi envoyer").performClick()
        // Ouvre directement l'année la plus récente.
        waitFor("2026-08-02 Rex - Chamrousse")
        screen.onNodeWithText("Cochez ce qu'il faut envoyer").assertIsNotEnabled()
        screen.onNodeWithContentDescription("Choisir 2026-08-02 Rex - Chamrousse").performClick()
        shot("envoi-2-choix")
        screen.onNodeWithText("Continuer avec 1 élément").performClick()
        waitFor("1 fichier, 9 Ko")
        shot("envoi-3-verification")
        screen.onNodeWithContentDescription("Retour").performClick()
        waitFor("Continuer avec 1 élément")
        screen.onNodeWithText("2026-08-02 Rex - Chamrousse").performClick()
        waitFor("DJI_20260802101500_0004_Z.MP4")
    }

    @Test
    fun `file d'envoi avec un echec`() {
        connectDrive()
        val queue = runBlocking(Dispatchers.IO) { QueueStore.get(context) }
        val files = listOf("W" to 4_200_000_000L, "Z" to 3_900_000_000L, "T" to 800_000_000L).map { (camera, size) ->
            PlannedFile(
                listOf("2026-10-18 Dolly et Max - Mont Granier", "Drone M30T"), "DJI_20261018143205_0001_$camera.MP4",
                listOf(SourcePart("content://$camera", size)), size, 0, "video/mp4",
            )
        }
        runBlocking(Dispatchers.IO) {
            queue.add(SendPlan("Essai", files), TargetFolder("annee", "2026"), 1)
            val ids = queue.state.value.items.map { it.id }
            queue.modify(ids[0]) { it.copy(status = ItemStatus.SENT) }
            queue.modify(ids[1]) { it.copy(status = ItemStatus.FAILED, problem = "Accès refusé au dossier") }
            queue.updateSettings { it.copy(paused = true) }
        }
        try {
            screen.onNodeWithText("Envoi").performClick()
            waitFor("Reprendre l'envoi")
            waitFor("Accès refusé au dossier")
            shot("envoi-4-file")
        } finally {
            runBlocking(Dispatchers.IO) { queue.clear() }
        }
    }

    @Test
    fun `reglages et essais techniques`() {
        connectDrive()
        refresh()
        screen.onNodeWithContentDescription("Réglages").performClick()
        waitFor("Dossier de l'année : 2026")
        shot("reglages")
        screen.onNodeWithText("Essais techniques").performScrollTo().performClick()
        waitFor("1. Carte mémoire")
        shot("essais")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-xhdpi")
    fun `telephone couche`() {
        refresh()
        waitFor("Branchée")
        shot("paysage")
    }

    @Test
    @Config(fontScale = 1.5f)
    fun `grands caracteres`() {
        refresh()
        waitFor("Analyser la carte")
        screen.onNodeWithText("Analyser la carte").performClick()
        waitFor("3 fichiers à copier")
        shot("grands-caracteres")
    }
}
