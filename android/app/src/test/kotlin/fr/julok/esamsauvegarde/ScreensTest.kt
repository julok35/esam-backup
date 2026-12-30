/* Parcours complet dans les vrais écrans, avec des supports simulés. Garde une image de chaque écran. */
package fr.julok.esamsauvegarde

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.backup.BackupUi
import fr.julok.esamsauvegarde.backup.Operation
import fr.julok.esamsauvegarde.backup.PluggedCard
import fr.julok.esamsauvegarde.backup.PreparedScreen
import fr.julok.esamsauvegarde.backup.SdCard
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.CopyService
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardBook
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.backup.IndexStore
import fr.julok.esamsauvegarde.core.backup.CardScan
import fr.julok.esamsauvegarde.core.backup.CardState
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.backup.ScannedFile
import fr.julok.esamsauvegarde.core.card.CardFingerprint
import fr.julok.esamsauvegarde.core.card.CardRecord
import fr.julok.esamsauvegarde.core.card.createCardRecord
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.index.planImport
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SendReadiness
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.send.BrowseScreen
import fr.julok.esamsauvegarde.send.DestinationScreen
import fr.julok.esamsauvegarde.core.queue.FolderMode
import fr.julok.esamsauvegarde.send.QueueFeed
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.ReviewScreen
import fr.julok.esamsauvegarde.send.SendStep
import fr.julok.esamsauvegarde.send.SendUi
import fr.julok.esamsauvegarde.ui.EsamTheme
import java.io.File
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSystemClock

/** Largeur et hauteur utiles du Galaxy S24 Ultra, thème sombre. */
internal const val PHONE = "w412dp-h915dp-night-xhdpi"
private const val LONG_NAME = "2026-10-18 Dolly, Max, Ficelle et les trois chèvres du refuge - Saint-Pierre-de-Chartreuse, vallon de Pratcel"

/** Une fenêtre ouverte par-dessus l'écran se dessine à part. */
private fun ComposeTestRule.window(): Bitmap {
    val view = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView
        ?: return onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap()
    return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { image -> runOnUiThread { view.draw(Canvas(image)) } }
}

/** Avec des gants, et avec TalkBack : tout ce qui se touche fait 48 dp de haut au moins, et dit ce que c'est. */
private fun ComposeTestRule.checkTargets(name: String) {
    val minimum = with(density) { 48.dp.toPx() } - 1
    for (node in onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
        val label = (node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            node.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()).joinToString(" ")
        assertTrue("$name : élément à toucher sans nom, ${node.config}", label.isNotBlank())
        assertTrue("$name : « $label » trop petit, ${node.size}", node.size.height >= minimum && node.size.width >= minimum)
    }
}

/** Contrôle l'écran, puis en garde l'image si un dossier de captures est demandé. [ours] : faux pour une fenêtre dessinée par Android. */
internal fun ComposeTestRule.shot(name: String, ours: Boolean = true) {
    waitForIdle()
    if (ours) checkTargets(name)
    val folder = File(System.getProperty("esam.captures") ?: return).apply { mkdirs() }
    File(folder, "$name.png").outputStream().use {
        window().compress(Bitmap.CompressFormat.PNG, 100, it)
    }
}

private fun plannedFile(name: String, size: Long, folder: String = "2026-10-18 Dolly et Max - Mont Granier") =
    PlannedFile(listOf(folder, "Drone M30T"), name, listOf(SourcePart("content://$name", size)), size, 0, "video/mp4")

/** Supports simulés, branchés et déjà choisis. */
abstract class PluggedScreens {
    @get:Rule(order = 0)
    val temporary = TemporaryFolder()

    @get:Rule(order = 1)
    val fresh = FreshApp()

    @get:Rule(order = 2)
    val screen = createAndroidComposeRule<MainActivity>()

    protected val context: Context get() = RuntimeEnvironment.getApplication()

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
        // Le vrai contrôle interrogerait Google.
        BackupModel.askDrive = { _, _, _ -> SendReadiness(SendReadiness.Level.READY, "Prêt : l'envoi ira dans « 2026 ».") }
    }

    private fun store() = SsdStore(context, FakeDocuments.tree("SSD1-0001"))

    private fun inspect(volume: String) = PreparedBackup.inspect(SdCard(context, FakeDocuments.tree(volume)), store(), 0)

    /**
     * Note sur le SSD simulé ce que laisse une sauvegarde vérifiée, impossible à prouver sur Android simulé : les
     * [count] premiers fichiers de la carte, l'index et la fiche. [onDrive] : Drive a tout confirmé. Rend le numéro de la fiche.
     */
    internal fun recordCard(
        count: Int = Int.MAX_VALUE, onDrive: Boolean = false, volume: String = "1234-ABCD", label: String = "Drone M30T",
        target: BackupTarget = BackupTarget("2026", "2026-10-18 Dolly et Max - Mont Granier", "Drone M30T"),
    ): String {
        val card = inspect(volume)
        val entries = card.scan.files.take(count).map { file ->
            val path = target.path + file.candidate.name
            File(FakeDocuments.volumes.getValue("SSD1-0001"), "ESAM/" + path.joinToString("/")).apply { parentFile?.mkdirs() }
                .writeBytes(ByteArray(file.candidate.size.toInt()))
            val sha = MessageDigest.getInstance("SHA-256").digest(path.joinToString("/").toByteArray()).joinToString("") { "%02x".format(it) }
            IndexEntry(
                sha, file.candidate.size, file.candidate.name, file.candidate.mtime, path.joinToString("/"), target.source, target.intervention,
                "2026-10-18T10:00:00.000Z", card.fingerprint.id, cardPath = file.candidate.relativePath,
            )
        }
        val ssd = store()
        IndexStore(ssd).save(MediaIndex(IndexStore(ssd).peek().entries + entries))
        val hashes = entries.mapTo(HashSet()) { it.sha256 }
        val book = CardBook(ssd)
        val record = createCardRecord(card.fingerprint, "2026-10-18T10:00:00.000Z", label).copy(contents = hashes)
        book.save(record)
        if (onDrive) check(book.confirmOnDrive(record.id, hashes, "2026-10-18T12:00:00.000Z"))
        return record.id
    }

    /** Une carte de plus, autorisée en lecture seule, qui devient la carte choisie. */
    protected fun plugOther(volume: String = "5678-EF00", size: Int = 7_000) {
        val other = temporary.newFolder(volume)
        File(other, "DCIM/100GOPRO").mkdirs()
        File(other, "DCIM/100GOPRO/GOPR0001.MP4").writeBytes(ByteArray(size))
        FakeDocuments.volumes[volume] = other
        context.contentResolver.takePersistableUriPermission(FakeDocuments.tree(volume), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        CopyMemory(context).card = FakeDocuments.tree(volume)
    }

    protected fun connectDrive() = DriveSettingsStore.get(context).update {
        it.copy(email = "essai@example.org", folder = DriveFolder("annee", "2026", null))
    }

    /** Relit ce qui est enregistré, comme au retour dans l'appli. */
    protected fun refresh() {
        CopyModel.refresh(context)
        BackupModel.refresh(context)
    }

    protected fun waitFor(text: String) = screen.waitUntil(20_000) {
        screen.onAllNodes(contains(text)).fetchSemanticsNodes().isNotEmpty()
    }

    /** L'écran met des espaces insécables : le test écrit des espaces simples. */
    protected fun contains(text: String) = SemanticsMatcher("contient « $text »") { node ->
        val shown = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
        shown.any { text in it.replace('\u00A0', ' ') }
    }

    /** « SSD · Branché », suivi de la place libre une fois l'index écrit. Avec un bilan, les supports tiennent en une ligne. */
    protected fun waitForSsd() = screen.waitUntil(20_000) {
        listOf(hasText("Branché"), contains("· Branché"), hasText("Carte et SSD branchés"), hasText("Carte pas branchée"))
            .any { screen.onAllNodes(it).fetchSemanticsNodes().isNotEmpty() }
    }

    protected fun shot(name: String) = screen.shot(name)

    /** Dernière sauvegarde terminée, relue comme au retour dans l'appli. */
    internal fun showBackup(target: BackupTarget, safety: CardSafety?, outcome: RunOutcome? = null, message: String = "") {
        // Sur la carte simulée comme dans le bilan : tout, ou un fichier manquant.
        val cardId = if (safety == null) null else recordCard(if (safety.complete) Int.MAX_VALUE else 2, onDrive = safety.copies == 2)
        BackupMemory(context).operation = Operation(
            target, "2026-10-18T10:00:00.000Z", inspect("1234-ABCD").fingerprint.id, send = true,
            cardId = cardId, safety = safety, batchAtMs = 1,
        )
        if (outcome != null) checkNotNull(RunHub.start(context, RunKind.BACKUP, "Carte")).finish(outcome, message)
        refresh()
        waitForSsd()
        // Le bilan de la carte s'affiche au-dessus du reste et le pousse : un appui pendant ce temps tomberait à côté.
        screen.waitUntil(20_000) {
            when (val plugged = BackupModel.state.value.plugged) {
                PluggedCard.Unchecked -> false
                is PluggedCard.Known -> plugged.isLast && (safety == null || plugged.balance.state != CardState.NEVER_SAVED)
                else -> true
            }
        }
    }

}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], shadows = [ShadowFileCalls::class], qualifiers = PHONE)
class ScreensTest : PluggedScreens() {
    private fun field(label: String): SemanticsMatcher = hasText(label) and hasSetTextAction()

    @Test
    fun `de la carte branchee au bouton de sauvegarde`() {
        connectDrive()
        BackupMemory(context).rememberSource("Kévin")
        BackupMemory(context).rememberSource("Drone M30T")
        refresh()
        // La carte est lue juste après : l'image montre le bilan, pas l'attente.
        waitFor("Aucun fichier de cette carte")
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
    fun `file d'envoi fermee, analyse et sauvegarde vers le SSD marchent, sans promettre l'envoi`() {
        connectDrive()
        BackupMemory(context).rememberSource("Drone M30T")
        refresh()
        screen.waitUntil(20_000) { QueueStore.opened != null }
        closeQueue(context)
        waitFor("Branchée")
        screen.onNodeWithText("Analyser la carte").performClick()
        waitFor("3 fichiers à copier")
        waitFor("rien ne part vers Drive. Gardez les cartes.")
        shot("carte-file-fermee")
        screen.onNode(field("Animal ou animaux")).performScrollTo().performTextInput("Rex")
        screen.onNode(field("Commune ou lieu")).performScrollTo().performTextInput("Vif")
        screen.onNodeWithText("Drone M30T").performScrollTo().performClick()
        screen.onNodeWithText("Sauvegarder et envoyer").performClick()
        screen.waitUntil(20_000) { BackupModel.state.value.run { busy == null && prepared == null } }
        assertEquals("Vif", BackupMemory(context).operation?.target?.intervention?.substringAfter(" - "))
        assertEquals(CopyService::class.java.name, shadowOf(context as Application).nextStartedService?.component?.className)
        assertNull("Le départ n'est pas promis", BackupModel.state.value.departure)
        assertTrue(BackupModel.state.value.error, BackupModel.state.value.sendBlocked)
        // La file rouverte, le message s'efface tout seul.
        openQueue(context)
        screen.waitUntil(20_000) { BackupModel.state.value.error == null }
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
        showBackup(target, null)
        waitFor("Reprendre la sauvegarde")
        waitFor("Ne pas formater la carte")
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
                cardId = recordCard(), safety = CardSafety(complete = true, saved = 84, toSend = 84, sent = 0), batchAtMs = 1,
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
        waitFor("Dernière sauvegarde")
        // La carte vient d'être sauvegardée : l'image montre son bilan relu, pas celui d'avant.
        waitFor("n'ont qu'une copie")
        shot("carte-7-bilan")
        // L'envoi terminé, l'ancien « Ne pas formater » ne doit plus contredire le bilan.
        recordCard(onDrive = true)
        memory.operation = memory.operation?.let { it.copy(safety = it.safety?.copy(sent = 84)) }
        refresh()
        waitFor("Drive : 84 fichiers vérifiés")
        waitFor("La carte peut être formatée dans l'appareil")
        screen.onAllNodes(contains("Ne pas formater")).assertCountEquals(0)
        shot("carte-8-deux-copies")
        screen.onNodeWithText("Historique").performClick()
        waitFor("Copiée sur le SSD et vérifiée")
        shot("historique")
    }

    @Test
    fun `envoi pendant la copie, chacun visible depuis l'autre`() {
        connectDrive()
        val target = BackupTarget("2026", "2026-10-18 Dolly et Max - Mont Granier", "Drone M30T")
        BackupMemory(context).operation =
            Operation(target, "2026-10-18T10:00:00.000Z", "carte-1", send = true, sendWhileCopying = true)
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
            screen.onNodeWithText("Mettre en pause").assertIsEnabled()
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
        waitFor("1 fichier · 9 Ko")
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
        screen.onNode(contains("Essai A : Drive")).performScrollTo().performClick()
        waitFor("2. Dossier de test")
        shot("essais-drive")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-night-xhdpi")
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

/** Ce qui se passe quand tout ne va pas bien, et les réglages de lecture du téléphone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], shadows = [ShadowFileCalls::class], qualifiers = PHONE)
class HardScreensTest : PluggedScreens() {
    private val target = BackupTarget("2026", "2026-10-18 Dolly et Max - Mont Granier", "Drone M30T")
    private val oneCopy = CardSafety(complete = true, saved = 84, toSend = 84, sent = 0)
    private val success = "Sauvegarde terminée. 84 fichiers copiés et vérifiés, 0 déjà sauvegardé, 0 échec.\n" +
        "Vous pouvez retirer la carte, à l'arrêt."

    private fun fillQueue(files: List<PlannedFile>, change: suspend (List<Long>) -> Unit = {}) = runBlocking(Dispatchers.IO) {
        val queue = QueueStore.get(context)
        queue.add(SendPlan("Essai", files), TargetFolder("annee", "2026"), 1)
        change(queue.state.value.items.map { it.id })
        queue.updateSettings { it.copy(paused = true) }
    }

    @Test
    fun `carte incomplete, rien ne laisse croire a une reussite`() {
        showBackup(
            target, CardSafety(complete = false, saved = 81, toSend = 84, sent = 40, sendFailed = 2), RunOutcome.FAILED,
            "3 fichiers n'ont pas pu être copiés. Nettoyez les contacts de la carte, rebranchez-la, puis appuyez sur « Analyser la carte ».",
        )
        waitFor("Ne pas formater")
        waitFor("1 fichier de cette carte n'est pas sauvegardé.")
        waitFor("81 fichiers vérifiés")
        screen.onAllNodes(contains("peut être formatée")).assertCountEquals(0)
        shot("dur-incomplete")
    }

    @Test
    fun `abandon confirme, un appui ne suffit pas`() {
        showBackup(target, null)
        waitFor("Abandonner cette sauvegarde")
        screen.onNodeWithText("Abandonner cette sauvegarde").performClick()
        waitFor("Ne formatez pas la carte")
        shot("dur-abandon")
        screen.onNodeWithText("Garder").performClick()
        waitFor("Sauvegarde interrompue")
    }

    @Test
    fun `supports refuses ou douteux`() {
        CopyModel.error("Ce support est le SSD. Choisissez la carte de l'appareil.")
        val other = temporary.newFolder("autre")
        FakeDocuments.volumes["9999-0000"] = other
        refresh()
        waitForSsd()
        shot("dur-support-refuse")
        CopyModel.error(null)
        CopyModel.pickSsd(context, FakeDocuments.tree("9999-0000"))
        waitFor("C'est le SSD, écrire dessus")
        shot("dur-question-ssd")
    }

    @Test
    fun `carte vide`() {
        FakeDocuments.volumes["1234-ABCD"] = temporary.newFolder("vide").also { File(it, "DCIM").mkdirs() }
        refresh()
        waitFor("Analyser la carte")
        waitFor("Branchée")
        screen.onNodeWithText("Analyser la carte").performClick()
        waitFor("Cette carte est vide.")
        waitFor("ne la formatez pas")
        shot("dur-carte-vide")
    }

    @Test
    fun `noms tres longs`() {
        showBackup(target.copy(intervention = LONG_NAME, source = "Téléphone de Marie-Christine, équipe du secteur nord"), oneCopy, RunOutcome.VERIFIED, success)
        waitFor("Ne pas formater la carte")
        shot("dur-noms-longs")
        connectDrive()
        fillQueue(listOf(plannedFile("DJI_20261018143205_0001_W_montage_intervention_complete_version_definitive.MP4", 4_200_000_000, LONG_NAME)))
        screen.onNodeWithText("Envoi").performClick()
        waitFor("En attente : 1")
        screen.onNode(contains("En attente : 1")).performScrollTo().performClick()
        waitFor("definitive.MP4")
        shot("dur-noms-longs-file")
    }

    @Test
    fun `dix mille fichiers en file`() {
        connectDrive()
        fillQueue((1..10_000).map { plannedFile("DJI_20261018_%05d_W.JPG".format(it), 12_000_000) })
        screen.onNodeWithText("Envoi").performClick()
        waitFor("10 000")
        shot("dur-dix-mille")
    }

    @Test
    fun `envoi sans compte connecte`() {
        DriveSettingsStore.get(context).update { it.copy(email = null, folder = null) }
        screen.onNodeWithText("Envoi").performClick()
        waitFor("Se connecter")
        shot("dur-envoi-non-connecte")
    }

    @Test
    fun `courbe de vitesse et arret confirme`() {
        BackupMemory(context).operation = Operation(target, "2026-10-18T10:00:00.000Z", "carte-1", send = true)
        refresh()
        val run = checkNotNull(RunHub.start(context, RunKind.BACKUP, "Carte"))
        try {
            run.overall(Overall(48_000_000_000, 78_000_000_000, "61 %", "52 fichiers sur 84 - 24 Go sur 39 Go"))
            for (step in 1L..5) {
                run.onProgress(Phase.COPY, step * step * 40_000_000, 4_000_000_000)
                ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
                Thread.sleep(1_050)
            }
            waitFor("Vitesse et température")
            screen.onNodeWithText("Vitesse et température").performScrollTo().performClick()
            waitFor("Maximum")
            screen.onNodeWithContentDescription("Courbe de vitesse", substring = true).performScrollTo()
            shot("dur-courbe")
            screen.onNodeWithText("Arrêter la sauvegarde").performClick()
            waitFor("Continuer")
            shot("dur-arret")
        } finally {
            run.finish(RunOutcome.CANCELLED, "Essai")
        }
    }

    @Test
    @Config(qualifiers = "+notnight")
    fun `theme clair`() {
        connectDrive()
        showBackup(target, oneCopy, RunOutcome.VERIFIED, success)
        waitFor("Ne pas formater la carte")
        shot("clair-1-bilan")
        showBackup(target, oneCopy.copy(sent = 84))
        waitFor("Deux copies vérifiées")
        shot("clair-2-deux-copies")
        File(FakeDocuments.volumes.getValue("1234-ABCD"), "DCIM/DJI_001/DJI_20261018153205_0002_W.MP4").writeBytes(ByteArray(40_000))
        // « de nouveau » tant que la carte n'a pas été relue avec ce fichier de plus.
        screen.onNode(hasText("Analyser la carte") or hasText("Analyser de nouveau")).performClick()
        waitFor("1 fichier à copier")
        shot("clair-3-analysee")
        screen.onNodeWithContentDescription("Retour").performClick()
        fillQueue(listOf("W", "Z", "T").map { plannedFile("DJI_20261018143205_0001_$it.MP4", 4_200_000_000) }) { ids ->
            val queue = QueueStore.get(context)
            queue.modify(ids[0]) { it.copy(status = ItemStatus.SENT) }
            queue.modify(ids[1]) { it.copy(status = ItemStatus.FAILED, problem = "Accès refusé au dossier") }
        }
        screen.onNodeWithText("Envoi").performClick()
        waitFor("Accès refusé au dossier")
        shot("clair-4-file")
        screen.onNodeWithText("Historique").performClick()
        waitFor("Copiée sur le SSD et vérifiée")
        shot("clair-5-historique")
        screen.onNodeWithText("Fichiers").performClick()
        waitFor("Actualiser")
        shot("clair-6-fichiers")
        screen.onNodeWithContentDescription("Réglages").performClick()
        waitFor("Essais techniques")
        shot("clair-7-reglages")
    }

    @Test
    @Config(fontScale = 2f)
    fun `police doublee`() {
        connectDrive()
        showBackup(target, oneCopy, RunOutcome.VERIFIED, success)
        // Écrit seulement une fois la carte lue. La consigne, elle, est aussi plus bas, dans le bilan de la dernière sauvegarde.
        waitFor("Carte branchée : Drone M30T")
        // La réponse et l'action restent atteignables.
        screen.onAllNodes(contains("Ne pas formater la carte")).onFirst().assertIsDisplayed()
        screen.onNodeWithText("Analyser la carte").assertIsDisplayed()
        shot("double-police-1-bilan")
        screen.onNode(contains("Cartes connues")).performScrollTo()
        shot("double-police-1b-cartes-connues")
        val run = checkNotNull(RunHub.start(context, RunKind.BACKUP, "Carte"))
        try {
            run.overall(Overall(48_000_000_000, 78_000_000_000, "61 %", "52 fichiers sur 84 - 24 Go sur 39 Go"))
            waitFor("61 %")
            shot("double-police-2-en-cours")
        } finally {
            run.finish(RunOutcome.CANCELLED, "Essai")
        }
        fillQueue(listOf(plannedFile("DJI_20261018143205_0001_W.MP4", 4_200_000_000))) { ids ->
            QueueStore.get(context).modify(ids[0]) { it.copy(status = ItemStatus.FAILED, problem = "Accès refusé au dossier") }
        }
        screen.onNodeWithText("Envoi").performClick()
        waitFor("Accès refusé au dossier")
        shot("double-police-3-file")
        screen.onNodeWithText("Fichiers").performClick()
        waitFor("Actualiser")
        shot("double-police-4-fichiers")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-notnight-xhdpi", fontScale = 1.5f)
    fun `telephone couche, grands caracteres`() {
        connectDrive()
        showBackup(target, null)
        waitFor("Reprendre la sauvegarde")
        shot("paysage-grands-caracteres")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-night-xhdpi")
    fun `bilan et copie telephone couche`() {
        showBackup(target, oneCopy, RunOutcome.VERIFIED, success)
        waitFor("Ne pas formater la carte")
        shot("paysage-bilan")
        val run = checkNotNull(RunHub.start(context, RunKind.BACKUP, "Carte"))
        try {
            run.overall(Overall(48_000_000_000, 78_000_000_000, "61 %", "52 fichiers sur 84 - 24 Go sur 39 Go"))
            waitFor("61 %")
            shot("paysage-en-cours")
        } finally {
            run.finish(RunOutcome.CANCELLED, "Essai")
        }
    }
}

/** Bilan d'analyse, avec des cartes que les supports simulés ne savent pas produire. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE)
class PreparedScreensTest {
    @get:Rule(order = 0)
    val fresh = FreshApp()

    @get:Rule(order = 1)
    val screen = createComposeRule()

    private fun show(count: Int, saved: Boolean = false, freeBytes: Long? = 800_000_000_000, unreadable: List<String> = emptyList(), known: CardRecord? = null) {
        val files = (1..count).map { ImportCandidate("DJI_20261018_%05d_W.MP4".format(it), 480_000_000, 1_000L * it, "DCIM/$it") }
        val index = if (!saved) MediaIndex() else MediaIndex(
            files.map { IndexEntry("%064x".format(it.mtime), it.size, it.name, it.mtime, "01 - Secours/2026/x/${it.name}", "Drone", "x", "2026-10-18T10:00:00Z") },
        )
        val scan = CardScan(files.map { ScannedFile(it, LocalEntry(it.relativePath, it.name, false, it.size, it.mtime)) }, unreadable)
        val prepared = PreparedBackup(scan, index, planImport(index, files), CardFingerprint("carte-1", "DJI", emptyList()), known, null, freeBytes)
        screen.setContent { EsamTheme { Surface { PreparedScreen(BackupUi(date = LocalDate.of(2026, 10, 18)), prepared, free = true, onChangeSsd = {}) } } }
    }

    @Test
    fun `dix mille fichiers, SSD trop petit, dossier illisible`() {
        show(10_000, freeBytes = 120_000_000_000, unreadable = listOf("DCIM/DJI_002", "DCIM/DJI_003/DJI_0042.MP4"))
        // La sauvegarde est impossible : son bouton n'est pas là, et la raison est à sa place.
        screen.onNodeWithText("Pas assez de place sur le SSD").assertIsDisplayed()
        screen.onAllNodes(hasText("Sauvegarder", substring = true)).assertCountEquals(0)
        screen.onNodeWithText("Changer de SSD").assertIsEnabled()
        screen.shot("dur-ssd-plein")
    }

    private fun showSend(ui: SendUi, content: @Composable (SendUi) -> Unit) = screen.setContent { EsamTheme { Surface { content(ui) } } }

    private fun folder(name: String) = DriveItem(name, name, DriveClient.FOLDER_TYPE, null, true, null, null, false)

    @Test
    fun `choix du dossier dans Drive, noms longs`() {
        val plan = SendPlan("2026-08-02 Rex - Chamrousse", (1..1_200).map { plannedFile("DJI_%04d.MP4".format(it), 400_000_000) })
        val folders = listOf("2026-10-18 Dolly et Max - Mont Granier", LONG_NAME, "2026-08-02 Rex - Chamrousse").map(::folder)
        showSend(SendUi(SendStep.DESTINATION, plan = plan, drivePath = listOf(folder("2026")), driveFolders = folders, mode = FolderMode.CONTENTS_ONLY, date = LocalDate.of(2026, 10, 18))) {
            DestinationScreen(it, mobileByDefault = false)
        }
        screen.shot("dur-destination")
    }

    @Test
    fun `verification d'un envoi avec des fichiers ecartes`() {
        val files = (1..1_200).map { plannedFile("DJI_%04d.MP4".format(it), 400_000_000) }
        val entry = LocalEntry("a", LONG_NAME, true)
        showSend(
            SendUi(
                SendStep.REVIEW, entries = listOf(entry), chosen = setOf("a"),
                plan = SendPlan(LONG_NAME, files, incomplete = listOf("DJI_1300.MP4"), broken = listOf("DJI_1301.MP4"), emptyFolders = 1),
            ),
        ) { ReviewScreen(it) }
        screen.shot("dur-verification")
    }

    @Test
    fun `dossier du SSD vide`() {
        showSend(SendUi(SendStep.BROWSE, path = listOf(LocalEntry("a", "2026", true)))) { BrowseScreen(it) }
        screen.shot("dur-dossier-vide")
    }

    @Test
    fun `carte deja sauvegardee`() {
        show(84, saved = true)
        screen.onNodeWithText("Rien de nouveau", substring = true).assertIsDisplayed()
        // Une seule copie : le vert ne doit pas passer pour l'autorisation de formater.
        screen.onNodeWithText("Ne pas formater la carte", substring = true).assertIsDisplayed()
        screen.shot("dur-deja-sauvegardee")
    }
}
