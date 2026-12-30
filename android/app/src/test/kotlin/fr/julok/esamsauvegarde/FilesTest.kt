package fr.julok.esamsauvegarde

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.os.Process
import android.os.storage.StorageManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.backup.WithdrawnStore
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.core.backup.IndexStore
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.presence.Place
import fr.julok.esamsauvegarde.core.presence.Signal
import fr.julok.esamsauvegarde.drive.DriveSettings
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.files.FilesModel
import fr.julok.esamsauvegarde.files.FilesUi
import fr.julok.esamsauvegarde.files.SsdView
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.StorageVolumeBuilder

/** Onglet Fichiers, avec une vraie carte et un vrai SSD simulés. Drive n'est pas connecté. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Largeur et hauteur utiles du Galaxy S24 Ultra.
@Config(sdk = [34], shadows = [ShadowFileCalls::class], qualifiers = "w412dp-h915dp-xhdpi")
class FilesTest {
    @get:Rule(order = 0)
    val temporary = TemporaryFolder()

    // Règle « v2 » : l'état de l'onglet est publié depuis un autre fil, et l'ancienne redessinait sur ce fil-là.
    @get:Rule(order = 1)
    val fresh = FreshApp()

    @get:Rule(order = 2)
    val screen = createAndroidComposeRule<MainActivity>()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val folder = "01 - Secours/2026/2026-10-18 Dolly - Mont Granier/Drone"

    @Before
    fun plug() {
        // Réglages gardés en mémoire d'une classe de tests à l'autre.
        DriveSettingsStore.get(context).update { DriveSettings() }
        FakeDocuments.install()
        val card = volume("1234-ABCD", "Carte SD Julien")
        val ssd = volume("5678-EF01", "SSD Julien")
        val media = File(card, "DCIM/DJI_001").apply { mkdirs() }
        File(media, "a.MP4").writeText("video a")
        File(media, "b.MP4").writeText("video b, pas encore copiée")
        val saved = File(ssd, "ESAM/$folder").apply { mkdirs() }
        File(saved, "a.MP4").writeText("video a")
        File(saved, "main.MP4").writeText("copié à la main")
        val original = File(media, "a.MP4")
        val sha256 = MessageDigest.getInstance("SHA-256").digest(original.readBytes()).joinToString("") { "%02x".format(it) }
        val tree = FakeDocuments.tree("5678-EF01")
        IndexStore(SsdStore(context, tree)).save(
            MediaIndex(
                listOf(IndexEntry(sha256, original.length(), "a.MP4", original.lastModified(), "$folder/a.MP4", "Drone", "2026-10-18 Dolly - Mont Granier", "2026-10-18T10:00:00.000Z")),
            ),
        )
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(FakeDocuments.tree("1234-ABCD"), read)
        context.contentResolver.takePersistableUriPermission(tree, read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        CopyMemory(context).apply {
            this.card = FakeDocuments.tree("1234-ABCD")
            this.ssd = tree
        }
    }

    private fun volume(id: String, label: String): File {
        val root = temporary.newFolder(id)
        FakeDocuments.volumes[id] = root
        labels[id] = label
        mount(id)
        return root
    }

    private val labels = HashMap<String, String>()
    private val storage get() = shadowOf(context.getSystemService(StorageManager::class.java))

    private fun mount(id: String) = storage.addStorageVolume(
        StorageVolumeBuilder(id, FakeDocuments.volumes[id], labels[id], Process.myUserHandle(), Environment.MEDIA_MOUNTED).setFsUuid(id).build(),
    )

    /** Comme sur le téléphone : le dossier ne répond plus et le volume disparaît de la liste. */
    private fun unplug(id: String) {
        FakeDocuments.unplugged += id
        storage.resetStorageVolumeList()
        labels.keys.filterNot { it in FakeDocuments.unplugged }.forEach(::mount)
        runBlocking { FilesModel.watch(context) }
    }

    /** Attend que les trois supports soient lus et que [ready] soit vrai. */
    private fun ui(ready: (FilesUi) -> Boolean = { true }): FilesUi = runBlocking {
        var last: FilesUi? = null
        withTimeoutOrNull(20_000) { FilesModel.state.first { last = it; it.loading.isEmpty() && it.problems.isNotEmpty() && ready(it) } }
            ?: throw AssertionError("jamais prêt : $last")
    }

    private fun FilesUi.signals(name: String) = rows.single { it.file.name == name }.presences.let { all -> Place.entries.map { all.getValue(it).signal } }

    private fun open(vararg names: String) = names.forEach { name ->
        FilesModel.open(ui { ui -> ui.folders.any { it.name == name } }.folders.single { it.name == name })
    }

    @Test
    fun `voyants de la carte et du SSD, support retire jamais annonce absent`() {
        FilesModel.show(Place.CARD)
        FilesModel.refresh(context)
        open("DCIM", "DJI_001")
        val card = ui { it.rows.size == 2 }
        assertEquals(listOf(Signal.CONFORM, Signal.CONFORM, Signal.UNKNOWN), card.signals("a.MP4"))
        assertEquals(listOf(Signal.CONFORM, Signal.ABSENT, Signal.UNKNOWN), card.signals("b.MP4"))
        assertEquals(setOf(Place.DRIVE), card.problems.keys)

        FilesModel.show(Place.SSD)
        open("ESAM")
        assertEquals("dossier technique masqué", listOf("01 - Secours"), ui { it.path.size == 1 }.folders.map { it.name })
        open("01 - Secours", "2026", "2026-10-18 Dolly - Mont Granier", "Drone")
        val ssd = ui { it.rows.size == 2 }
        assertEquals(listOf(Signal.CONFORM, Signal.CONFORM, Signal.UNKNOWN), ssd.signals("a.MP4"))
        assertEquals(listOf(Signal.ABSENT, Signal.UNPROVEN, Signal.UNKNOWN), ssd.signals("main.MP4"))

        unplug("1234-ABCD")
        assertEquals(listOf(Signal.UNKNOWN, Signal.CONFORM, Signal.UNKNOWN), ui { Place.CARD in it.problems }.signals("a.MP4"))
        unplug("5678-EF01")
        assertEquals("SSD débranché : plus rien à montrer", true, ui { Place.SSD in it.problems }.isEmpty)
    }

    @Test
    fun `carte remplacee par une autre de meme numero, ses fichiers remplacent ceux de la premiere`() {
        FilesModel.show(Place.CARD)
        runBlocking { FilesModel.watch(context) }
        open("DCIM", "DJI_001")
        ui { it.rows.size == 2 }
        val media = File(FakeDocuments.volumes.getValue("1234-ABCD"), "DCIM/DJI_001")
        media.listFiles().orEmpty().forEach { it.delete() }
        File(media, "z.MP4").writeText("autre carte")
        for (action in listOf(Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_MOUNTED)) {
            context.sendBroadcast(Intent(action, Uri.fromFile(media)))
        }
        shadowOf(Looper.getMainLooper()).idle()
        runBlocking { FilesModel.watch(context) }
        assertEquals(listOf("z.MP4"), ui { it.rows.size == 1 }.rows.map { it.file.name })
    }

    @Test
    fun `double appui sur un dossier, ouvert une seule fois`() {
        FilesModel.show(Place.SSD)
        FilesModel.refresh(context)
        val esam = ui { it.place == Place.SSD && it.folders.isNotEmpty() }.folders.single()
        repeat(2) { FilesModel.open(esam) }
        assertEquals(listOf("ESAM"), ui { it.path.isNotEmpty() }.path.map { it.name })
    }

    /** Lance [change] pendant que l'appli lit [slow], qui reste bloqué tant que [change] n'est pas fini. */
    private fun whileReading(slow: String, change: () -> Unit) {
        val reading = CountDownLatch(1)
        val go = CountDownLatch(1)
        FakeDocuments.before = { _, id ->
            if (id.startsWith("$slow:") && Thread.currentThread() != Looper.getMainLooper().thread) {
                reading.countDown()
                go.await(20, TimeUnit.SECONDS)
            }
        }
        try {
            FilesModel.refresh(context)
            assertTrue("la lecture n'a pas commencé", reading.await(20, TimeUnit.SECONDS))
            change()
        } finally {
            FakeDocuments.before = { _, _ -> }
            go.countDown()
        }
    }

    @Test
    fun `autre carte choisie pendant la lecture de la premiere, seuls ses fichiers sont montres`() {
        val other = FakeDocuments.tree("AAAA-0001")
        File(volume("AAAA-0001", "Autre carte"), "z.MP4").writeText("autre carte")
        context.contentResolver.takePersistableUriPermission(other, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        FilesModel.show(Place.CARD)
        whileReading("1234-ABCD") {
            CopyMemory(context).card = other
            FilesModel.refresh(context, ifOld = true)
        }
        assertEquals(listOf("z.MP4"), ui().rows.map { it.file.name })
    }

    @Test
    fun `autre SSD choisi pendant la lecture du premier, les voyants sont les siens`() {
        val other = FakeDocuments.tree("AAAA-0002")
        volume("AAAA-0002", "SSD vide")
        context.contentResolver.takePersistableUriPermission(other, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        FilesModel.show(Place.CARD)
        whileReading("5678-EF01") {
            CopyMemory(context).ssd = other
            FilesModel.refresh(context, ifOld = true)
        }
        open("DCIM", "DJI_001")
        // Cette carte n'a jamais été sauvegardée sur ce SSD-là.
        assertEquals(Signal.NOT_YET, ui { it.rows.size == 2 }.signals("a.MP4")[Place.SSD.ordinal])
    }

    @Test
    fun `autre carte en cours de lecture, les fichiers de la premiere ne restent pas affiches`() {
        FilesModel.show(Place.CARD)
        FilesModel.refresh(context)
        assertEquals(listOf("DCIM"), ui().folders.map { it.name })
        val other = FakeDocuments.tree("AAAA-0001")
        File(volume("AAAA-0001", "Autre carte"), "z.MP4").writeText("autre carte")
        context.contentResolver.takePersistableUriPermission(other, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        CopyMemory(context).card = other
        whileReading("AAAA-0001") {
            val during = runBlocking { withTimeoutOrNull(5_000) { FilesModel.state.first { Place.CARD in it.loading && it.isEmpty } } }
            assertTrue("l'ancienne carte reste affichée", during != null)
        }
        assertEquals(listOf("z.MP4"), ui { it.rows.isNotEmpty() }.rows.map { it.file.name })
    }

    /** L'écran met des espaces insécables : le test écrit des espaces simples. */
    private fun shows(text: String) = SemanticsMatcher("contient « $text »") { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text.replace('\u00A0', ' ') }
    }

    private fun shot(name: String) {
        screen.waitForIdle()
        val folder = File(System.getProperty("esam.captures") ?: return).apply { mkdirs() }
        // Une fenêtre ouverte par-dessus l'écran se dessine à part.
        val view = (ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window ?: screen.activity.window).decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        screen.runOnUiThread { view.draw(Canvas(image)) }
        File(folder, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun walk(prefix: String) {
        FilesModel.show(Place.CARD)
        fun waitFor(text: String) = screen.waitUntil(20_000) { screen.onAllNodes(shows(text)).fetchSemanticsNodes().isNotEmpty() }
        waitFor("« Carte SD Julien »")
        waitFor("« SSD Julien »")
        waitFor("« Google Drive »")
        shot("$prefix-0-carte")
        screen.onNodeWithText("Fichiers").performClick()
        for (text in listOf("Carte", "« Carte SD Julien »", "Disque dur", "« SSD Julien »", "Cloud", "Pas encore connecté")) waitFor(text)
        waitFor("DCIM")
        // L'essai d'avant finit dans « DCIM » : son titre, montré un instant, n'est pas le dossier à ouvrir.
        ui { ui -> ui.path.isEmpty() && ui.folders.any { it.name == "DCIM" } }
        shot("$prefix-1-racine")
        screen.onNodeWithText("DCIM").performScrollTo().performClick()
        waitFor("DJI_001")
        screen.onNodeWithText("DJI_001").performScrollTo().performClick()
        waitFor("a.MP4")
        screen.onNodeWithContentDescription("Disque dur : absent alors qu'il devrait y être", substring = true, useUnmergedTree = true).assertExists()
        shot("$prefix-2-voyants")
        screen.onNodeWithText("a.MP4", substring = true).performClick()
        waitFor("SSD Julien : Copie présente et vérifiée.")
        shot("$prefix-3-detail")
        screen.onNodeWithText("Légende").performClick()
        waitFor("Présent et conforme")
        shot("$prefix-4-legende")
        screen.onNodeWithText("Fermer").performClick()
        screen.onNodeWithContentDescription("Retour").performClick()
        waitFor("Dans Carte SD Julien")
    }

    /** Un signe neutre avant la première copie, jamais une coche ni une croix. Décision de Julok du 30 décembre 2026. */
    private fun neverSaved(name: String) {
        val system = File(FakeDocuments.volumes.getValue("5678-EF01"), "ESAM/_systeme")
        checkNotNull(system.listFiles()).forEach { check(it.delete()) }
        FilesModel.show(Place.CARD)
        FilesModel.refresh(context)
        open("DCIM", "DJI_001")
        assertEquals(listOf(Signal.CONFORM, Signal.NOT_YET, Signal.UNKNOWN), ui { it.rows.size == 2 }.signals("a.MP4"))
        screen.onNodeWithText("Fichiers").performClick()
        screen.waitUntil(20_000) { screen.onAllNodes(shows("a.MP4")).fetchSemanticsNodes().isNotEmpty() }
        screen.onAllNodes(hasContentDescription("Disque dur : pas encore copié"), useUnmergedTree = true).assertCountEquals(2)
        screen.onNodeWithText("a.MP4", substring = true).performClick()
        screen.waitUntil(20_000) { screen.onAllNodes(shows("SSD Julien : Pas encore copié sur ce SSD.")).fetchSemanticsNodes().isNotEmpty() }
        shot(name)
    }

    @Test
    fun `carte jamais sauvegardee, signe neutre`() = neverSaved("fichiers-jamais")

    @Test
    @Config(qualifiers = "+night", fontScale = 1.5f)
    fun `carte jamais sauvegardee, de nuit et en grands caracteres`() = neverSaved("fichiers-jamais-grands")

    /** La fiche ne compte plus cette copie, mais le fichier a été envoyé : une croix, pas « pas encore copié ». */
    @Test
    fun `copie mise a la corbeille depuis l'appli, connue du SSD comme deja envoyee`() {
        val store = SsdStore(context, checkNotNull(CopyMemory(context).ssd))
        val sha256 = IndexStore(store).peek().entries.single().sha256
        val view = { SsdView(context, checkNotNull(CopyMemory(context).ssd)).files(emptyList()).sentBefore }
        assertEquals(emptySet<String>(), view())
        WithdrawnStore(context).add(sha256)
        assertEquals(setOf(sha256), view())
    }

    /** Index illisible : il ne prouve pas que rien n'a été copié. */
    @Test
    fun `index du SSD abime, la croix rouge reste`() {
        val system = File(FakeDocuments.volumes.getValue("5678-EF01"), "ESAM/_systeme")
        checkNotNull(system.listFiles()).forEach { it.writeText("{abîmé") }
        FilesModel.show(Place.CARD)
        FilesModel.refresh(context)
        open("DCIM", "DJI_001")
        assertEquals(Signal.ABSENT, ui { it.rows.size == 2 }.signals("a.MP4")[Place.SSD.ordinal])
    }

    @Test
    fun `ecran, noms des supports et voyants lisibles`() = walk("fichiers")

    @Test
    @Config(fontScale = 1.5f)
    fun `ecran en grands caracteres`() = walk("fichiers-grands")
}
