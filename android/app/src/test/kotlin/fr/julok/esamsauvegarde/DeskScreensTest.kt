/* Rangement dans Drive, du vrai écran jusqu'à un faux Drive, et effet sur le bilan de la carte. */
package fr.julok.esamsauvegarde

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.backup.Delivery
import fr.julok.esamsauvegarde.backup.Operation
import fr.julok.esamsauvegarde.backup.PluggedCard
import fr.julok.esamsauvegarde.backup.SdCard
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.backup.WithdrawnStore
import fr.julok.esamsauvegarde.backup.noticeGone
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardBalance
import fr.julok.esamsauvegarde.core.backup.CardBook
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.backup.CardState
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveOrganizer
import fr.julok.esamsauvegarde.core.drive.UploadSource
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueRunner
import fr.julok.esamsauvegarde.core.queue.QueueSupport
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SendReadiness
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.desk.DeskDrive
import fr.julok.esamsauvegarde.desk.DeskModel
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendCheck
import fr.julok.esamsauvegarde.send.SendModel
import java.io.File
import java.nio.ByteBuffer
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], shadows = [ShadowFileCalls::class], qualifiers = PHONE)
class DeskScreensTest : PluggedScreens() {
    private class Entry(
        val id: String, var name: String, var parent: String, val folder: Boolean, val sent: Boolean, var sha: String = id.first().code.toString(16).repeat(32),
        var trashed: Boolean = false, val origin: MutableList<String> = mutableListOf(),
    )

    private val entries = Collections.synchronizedMap(
        listOf(
            Entry("annee", "2026", "racine", folder = true, sent = false),
            Entry("vieux", "2025", "racine", folder = true, sent = false),
            Entry("dolly", "2026-10-18 Dolly et Max - Mont Granier", "annee", folder = true, sent = false),
            Entry("rex", "2026-08-02 Rex - Chamrousse", "annee", folder = true, sent = false),
            Entry("a1", "DJI_0001_W.MP4", "dolly", folder = false, sent = true),
            Entry("b2", "DJI_0002_W.MP4", "dolly", folder = false, sent = true),
            Entry("c3", "Photo de Paul.JPG", "dolly", folder = false, sent = false),
        ).associateByTo(LinkedHashMap()) { it.id },
    )

    /** Méthode et corps de chaque demande de modification reçue par le faux Drive. */
    private val writes = Collections.synchronizedList(mutableListOf<Pair<String, String>>())

    /** Ce que l'appli savait au moment où Google a reçu la demande de corbeille. */
    private class Known(val inBothCopies: List<Set<String>>, val safety: CardSafety?, val plugged: CardBalance, val cards: List<CardBalance>)

    @Volatile private var atTrash: Known? = null
    @Volatile private var refuses = false

    /** Réponse de Google au lieu de l'élément demandé. Zéro : la connexion est coupée. */
    @Volatile private var failure: Int? = null

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer(request)
        }
        start()
    }
    private val queue by lazy { runBlocking(Dispatchers.IO) { QueueStore.get(context) } }
    private val ssd get() = SsdStore(context, FakeDocuments.tree(SSD))

    private val tokens = object : AccessTokens {
        override fun current() = "jeton"
        override fun invalidate(rejected: String) = Unit
    }
    private val http = DriveClient.newHttpClient()
    private val client by lazy { DriveClient(tokens, server.url("/")) { http } }

    @Before
    fun connect() {
        DeskModel.connect = { DeskDrive(client, DriveOrganizer(client, tokens, server.url("/"), { id, sha256 -> noticeGone(context, id, sha256) }) { http }) }
        DriveSettingsStore.get(context).update { it.copy(email = "essai@example.org", folder = DriveFolder("annee", "2026", "d")) }
    }

    @After
    fun close() {
        // Quoi qu'ait fait l'essai : rien n'est jamais supprimé, ni la corbeille vidée.
        assertTrue("$writes", writes.all { (method, _) -> method in setOf("POST", "PATCH") })
        server.close()
    }

    @Test
    fun `ranger, de l'onglet Envoi au dossier de destination`() = tidy("nuit")

    @Test
    @Config(qualifiers = "+notnight")
    fun `ranger en plein jour`() = tidy("jour")

    @Test
    @Config(fontScale = 2f)
    fun `ranger en tres grands caracteres`() = tidy("police-200")

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port-night-xhdpi")
    fun `ranger sur une tablette`() = tidy("large")

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-night-xhdpi")
    fun `ranger telephone couche`() = tidy("paysage")

    @Test
    @Config(qualifiers = "+notnight", fontScale = 2f)
    fun `confirmation de corbeille en tres grands caracteres et en plein jour`() {
        savedTwice()
        selectSecond()
        tap("Corbeille")
        waitFor("repasse à « Ne pas formater »")
        shot("rangement-5-corbeille-jour-police-200")
        screen.onNodeWithText("Garder dans Drive").assertIsDisplayed().performClick()
        assertNothingAsked()
    }

    @Test
    fun `dossier de l'annee passee, rappel dans l'onglet Envoi`() {
        DriveSettingsStore.get(context).update { it.copy(folder = DriveFolder("vieux", "2020", "d"), consentAtMs = System.currentTimeMillis()) }
        tap("Envoi")
        waitFor("2020")
        shot("envoi-rappel-annee")
    }

    @Test
    fun `Drive pas connecte, le rangement mene a l'onglet Envoi`() {
        openDesk()
        DriveSettingsStore.get(context).update { it.copy(email = null, folder = null) }
        waitFor("Drive n'est pas connecté")
        shot("rangement-15-pas-connecte")
        screen.onNodeWithText("Ouvrir l'onglet Envoi").performClick()
        screen.waitUntil(WAIT_MS) { screen.onAllNodes(contains("Connectez-vous d'abord")).fetchSemanticsNodes().isEmpty() }
    }

    private fun tidy(look: String) {
        openDesk()
        button("Ouvrez un dossier ou cherchez").assertIsNotEnabled()
        shot("rangement-1-accueil-$look")
        tap("2026")
        waitFor("Dolly et Max")
        waitFor("Nouvelle intervention")
        tap("Dolly et Max")
        waitFor("DJI_0001_W.MP4")
        shot("rangement-2-dossier-$look")

        tap("DJI_0001_W.MP4")
        waitFor("Déplacer, 1 fichier")
        shot("rangement-3-fichier-coche-$look")
        tap("Renommer")
        screen.onNode(hasSetTextAction()).performTextClearance()
        screen.onNode(hasSetTextAction()).performTextInput("Treuillage Dolly")
        shot("rangement-3b-renommer-$look")
        tap("Renommer ce fichier")
        waitFor("Nouveau nom : « Treuillage Dolly.MP4 »")
        assertEquals("Treuillage Dolly.MP4", entries.getValue("a1").name)

        // Le fichier d'un collègue ne se coche pas, et ne part pas avec les autres.
        reveal("Pas envoyé par l'appli")
        tap("Tout sélectionner")
        waitFor("Déplacer, 2 fichiers")
        button("Renommer").assertIsNotEnabled()
        tap("Déplacer, 2 fichiers")
        waitFor("Déplacer ici, 2 fichiers")
        screen.onNodeWithContentDescription("Retour").performClick()
        screen.waitUntil(WAIT_MS) { DeskModel.state.value.run { busy == null && here?.id == "annee" } }
        screen.waitForIdle()
        reveal("Rex - Chamrousse")
        tap("Rex - Chamrousse")
        waitFor("Aucun sous-dossier ici")
        shot("rangement-4-arrivee-$look")
        tap("Déplacer ici, 2 fichiers")
        waitFor("2 fichiers déplacés.")
        assertEquals(listOf("rex", "rex", "dolly"), listOf("a1", "b2", "c3").map { entries.getValue(it).parent })
        assertEquals("le premier dossier est noté sur chaque fichier", listOf("dolly", "dolly"), listOf("a1", "b2").flatMap { entries.getValue(it).origin })

        tap("Garder en favori")
        screen.waitUntil(WAIT_MS) { DriveSettingsStore.get(context).settings.value.favorites.isNotEmpty() }
        waitFor("Nouveau dossier")
        tap("Nouveau dossier")
        screen.onNode(hasSetTextAction()).performTextInput("Jour 2")
        tap("Créer ce dossier")
        waitFor("Rien de visible ici")
        // Relu comme à la prochaine ouverture : favori et dossiers récents sont gardés.
        val settings = DriveSettingsStore.get(context).settings.value
        assertEquals(listOf("rex"), settings.favorites.map { it.id })
        assertEquals(listOf("Jour 2", "2026-08-02 Rex - Chamrousse", "2026-10-18 Dolly et Max - Mont Granier"), settings.recents.map { it.name })
    }

    /** Vérifié jusqu'ici dans l'écran de destination de l'envoi, ouvert sans fichier. C'est le travail de cet écran-ci. */
    @Test
    fun `dossiers du Drive sans envoi en cours`() {
        openDesk()
        tap("2026")
        waitFor("Nouvelle intervention")
        screen.onNodeWithText("Nouveau dossier").assertExists()
        screen.onAllNodes(contains("Envoyer ici")).assertCountEquals(0)
        shot("rangement-6-annee")
        tap("Nouvelle intervention")
        waitFor("Animal ou animaux")
        screen.onNode(field("Animal ou animaux")).performTextInput("Ficelle")
        screen.onNode(field("Commune ou lieu")).performTextInput("Vif")
        waitFor("Ficelle - Vif")
        shot("rangement-7-intervention")
        tap("Créer ce dossier")
        waitFor("Rien de visible ici")
        assertTrue(entries.getValue("nouveau").name.endsWith(" Ficelle - Vif"))
        assertEquals("annee", entries.getValue("nouveau").parent)
    }

    // Sécurité : la carte repasse à une copie avant la demande à Google.

    @Test
    fun `corbeille, la carte repasse a une seule copie avant la demande a Google`() {
        val (cardId, hashes) = savedTwice()
        assertTrue(plugged().canFormat)
        assertEquals(2, BackupModel.state.value.cards.single().copies)
        selectSecond()

        // Un travail en cours : rien ne bouge dans Drive.
        val run = checkNotNull(RunHub.start(context, RunKind.QUEUE, "Envoi"))
        waitFor("Un travail est en cours")
        for (name in listOf("Corbeille", "Renommer", "Déplacer, 1 fichier")) button(name).assertIsNotEnabled()
        run.finish(RunOutcome.VERIFIED, "Fini")
        screen.waitUntil(WAIT_MS) { RunHub.runs.value.active.isEmpty() }
        button("Corbeille").assertIsEnabled()

        confirmTrash("rangement-5-corbeille")
        waitFor("1 fichier mis à la corbeille de Drive.")
        assertTrue(entries.getValue("b2").trashed)
        assertCorrectedBeforeGoogle(hashes[1])
        assertEquals(listOf("a1.MP4", "x9.MP4"), queue.state.value.items.map { it.name })

        // Carte toujours branchée : l'écran le dit, et le dit aussi dans « Cartes connues ».
        val now = plugged()
        assertEquals(CardState.ONE_COPY to 1, now.state to now.notOnDrive)
        assertFalse(now.canFormat)
        BackupModel.state.value.cards.single().let { assertEquals(cardId to 1, it.cardId to it.copies) }
        screen.onAllNodesWithText("Carte").onLast().performClick()
        waitFor("Ne pas formater")
        screen.onAllNodes(contains("peut être formatée")).assertCountEquals(0)
        waitFor("2 sur 3, 1 ne compte plus. Pour renvoyer, analysez de nouveau la carte.")
        shot("rangement-8-carte-apres-corbeille")
        // Et l'analyse propose bien de renvoyer ce fichier, et lui seul.
        tap("Analyser la carte")
        waitFor("1 fichier à envoyer dans « 2026 »")
        shot("rangement-9-a-renvoyer")
    }

    @Test
    fun `corbeille refusee par Google, le bilan reste du cote prudent`() {
        val (_, hashes) = savedTwice()
        refuses = true
        selectSecond()
        confirmTrash()
        waitFor("Aucun fichier mis à la corbeille de Drive.")
        waitFor("Ne pas formater la carte d'origine avant un nouvel envoi vérifié.")
        shot("rangement-12-corbeille-refusee")
        assertFalse(entries.getValue("b2").trashed)
        assertCorrectedBeforeGoogle(hashes[1])
        assertFalse(plugged().canFormat)
        assertEquals(1, BackupMemory(context).operation?.safety?.copies)
    }

    @Test
    fun `fiche du SSD impossible a corriger, rien n'est demande a Google`() {
        savedTwice()
        FakeDocuments.before = { action, id -> if (action == "ouvrir:rwt" && id.endsWith("cartes.copie.json")) throw IllegalStateException("SSD abîmé") }
        selectSecond()
        confirmTrash()
        waitFor("le bilan des cartes n'a pas pu être corrigé")
        assertEquals("aucune demande", null, atTrash)
        assertFalse(entries.getValue("b2").trashed)
        FakeDocuments.before = { _, _ -> }
        // Même avant toute correction, l'appli ne croit plus ce que les fiches en disent.
        assertEquals(1, CardBalance.all(ssd).single().copies)
        assertFalse(plugged().canFormat)
    }

    @Test
    fun `SSD absent pendant la corbeille, refusee sans rien changer, possible a son retour`() {
        val (_, hashes) = savedTwice()
        FakeDocuments.unplugged += SSD
        selectSecond()
        confirmTrash()
        waitFor("Branchez le SSD pour mettre à la corbeille")
        shot("rangement-10-ssd-absent")
        assertNothingAsked()
        assertTrue(WithdrawnStore(context).hashes.isEmpty())
        // Le fichier est toujours dans Drive : les deux copies sont vraies.
        assertEquals(2, BackupMemory(context).operation?.safety?.copies)
        FakeDocuments.unplugged.clear()
        assertTrue(plugged().canFormat)
        tap("DJI_0002_W.MP4")
        confirmTrash()
        waitFor("1 fichier mis à la corbeille de Drive.")
        assertCorrectedBeforeGoogle(hashes[1])
        assertFalse(plugged().canFormat)
    }

    /** La fiche est sur un autre SSD : lui seul peut être corrigé. */
    @Test
    fun `corbeille avec un autre SSD que celui de la carte, refusee sans rien changer`() {
        savedTwice()
        val system = File(FakeDocuments.volumes.getValue(SSD), "ESAM/_systeme")
        for (name in listOf("cartes.json", "cartes.copie.json")) assertTrue(File(system, name).delete())
        selectSecond()
        confirmTrash()
        waitFor("Branchez le SSD qui a servi pour la carte de ce fichier")
        assertNothingAsked()
        assertTrue(WithdrawnStore(context).hashes.isEmpty())
        assertEquals(2, BackupMemory(context).operation?.safety?.copies)
    }

    /** La file garde l'envoi arrivé : sans elle, il rendrait plus tard sa copie à la carte. Le reste s'en passe. */
    @Test
    fun `file d'envoi fermee, corbeille refusee sans rien changer, renommer marche quand meme`() {
        savedTwice()
        selectSecond()
        // L'envoi arrivé reste noté sur la fiche : la carte a toujours ses deux copies.
        closeQueue(context)
        confirmTrash()
        waitFor("la file d'envoi ne s'ouvre pas")
        shot("rangement-11-file-fermee")
        assertNothingAsked()
        assertTrue(WithdrawnStore(context).hashes.isEmpty())
        assertEquals(2, BackupMemory(context).operation?.safety?.copies)
        assertTrue(plugged().canFormat)
        DeskModel.rename(context, "b2", "Treuil")
        waitFor("Nouveau nom : « Treuil.MP4 »")
        openQueue(context)
        DeskModel.choose(setOf("b2"))
        DeskModel.trash(context)
        waitFor("1 fichier mis à la corbeille de Drive.")
        assertFalse(plugged().canFormat)
    }

    private fun assertNothingAsked() {
        assertEquals(emptyList<Pair<String, String>>(), writes)
        assertFalse(entries.getValue("b2").trashed)
    }

    @Test
    fun `lecture ou envoi d'avant la corbeille, la copie perdue ne revient pas, un nouvel envoi la rend`() {
        val (cardId, hashes) = savedTwice()
        val oldQueue = queue.state.value
        val oldRecord = CardBook(ssd).load()!!.single()
        selectSecond()
        confirmTrash()
        waitFor("1 fichier mis à la corbeille de Drive.")
        val memory = BackupMemory(context)
        memory.follow(Delivery(cardId, 77, hashes.toSet()))
        runBlocking(Dispatchers.IO) {
            memory.conclude(context, oldQueue)
            CardBook(ssd).save(oldRecord)
        }
        assertEquals(1, plugged().copies)
        assertTrue(rawOnDrive().none { hashes[1] in it })
        assertEquals(1, memory.operation?.safety?.copies)

        // Renvoyé et vérifié plus tard : il compte de nouveau, pour la carte comme pour le dernier bilan.
        send(88, "b2" to hashes[1])
        runBlocking(Dispatchers.IO) { memory.conclude(context, queue.state.value) }
        assertTrue(WithdrawnStore(context).hashes.isEmpty())
        assertTrue(plugged().canFormat)
        assertEquals(2, memory.operation?.safety?.copies)

        // Et une seconde mise à la corbeille compte autant que la première.
        entries["b3"] = Entry("b3", "DJI_0002_W.MP4", "dolly", folder = false, sent = true, sha = hashes[1])
        atTrash = null
        screen.onAllNodesWithText("Envoi").onLast().performClick()
        // L'écran était resté dans ce dossier : relu, il montre le nouvel exemplaire.
        screen.waitUntil(WAIT_MS) { runCatching { reveal("Ranger dans Drive") }.isSuccess }
        tap("Ranger dans Drive")
        DeskModel.open(context, DriveFolder("dolly", "2026-10-18 Dolly et Max - Mont Granier", "d"))
        screen.waitUntil(WAIT_MS) { runCatching { reveal("DJI_0002_W.MP4") }.isSuccess }
        tap("DJI_0002_W.MP4")
        confirmTrash()
        waitFor("1 fichier mis à la corbeille de Drive.")
        assertCorrectedBeforeGoogle(hashes[1])
        assertFalse(plugged().canFormat)
    }

    @Test
    fun `retrait de la file annule apres la corbeille, la copie perdue ne revient pas`() {
        val (cardId, hashes) = savedTwice()
        // Arrivé entre l'ouverture du menu de sa ligne et son retrait : « Annuler » le tient encore.
        val gone = queue.state.value.items.single { it.upload.sha256 == hashes[1] }
        assertTrue(gone.status.isArrived)
        runBlocking(Dispatchers.IO) { queue.remove(setOf(gone.id)) }
        selectSecond()
        confirmTrash()
        waitFor("1 fichier mis à la corbeille de Drive.")
        SendModel.restore(context, gone)
        screen.waitUntil(WAIT_MS) { SendModel.state.value.let { it.busy == null && it.error != null } }
        assertTrue(queue.state.value.items.none { it.id == gone.id })
        val memory = BackupMemory(context)
        memory.follow(Delivery(cardId, 77, hashes.toSet()))
        runBlocking(Dispatchers.IO) { memory.conclude(context, queue.state.value) }
        assertEquals(1, plugged().copies)
        assertFalse(plugged().canFormat)
        assertTrue(rawOnDrive().none { hashes[1] in it })
    }

    @Test
    fun `autre exemplaire encore dans Drive, le doute profite quand meme a la carte`() {
        val (_, hashes) = savedTwice()
        entries["b4"] = Entry("b4", "Copie.MP4", "rex", folder = false, sent = true, sha = hashes[1])
        selectSecond()
        confirmTrash()
        waitFor("1 fichier mis à la corbeille de Drive.")
        assertFalse(entries.getValue("b4").trashed)
        assertCorrectedBeforeGoogle(hashes[1])
        assertFalse(plugged().canFormat)
    }

    // Corbeille faite avec Google Drive, et constatée par l'appli.

    @Test
    fun `dossier d'arrivee vu a la corbeille, la carte repasse a Ne pas formater jusqu'au nouvel envoi verifie`() {
        val (_, hashes) = savedTwice()
        assertTrue(plugged().canFormat)
        entries.getValue("annee").trashed = true
        openDesk()
        tap("2026")
        waitFor("ce qu'il contient ne compte plus comme copie")
        shot("rangement-13-dossier-a-la-corbeille")
        assertEquals(hashes.toSet(), WithdrawnStore(context).hashes)
        assertEquals("les deux exemplaires de la fiche", listOf(emptySet<String>(), emptySet()), rawOnDrive())
        assertTrue(queue.state.value.items.isEmpty())
        assertEquals(1, BackupMemory(context).operation?.safety?.copies)
        assertFalse(plugged().canFormat)
        assertEquals(1, BackupModel.state.value.cards.single().copies)
        screen.onAllNodesWithText("Carte").onLast().performClick()
        waitFor("Ne pas formater")
        screen.onAllNodes(contains("peut être formatée")).assertCountEquals(0)
        shot("rangement-14-carte-dossier-a-la-corbeille")

        // Sorti de la corbeille : le voir ne suffit pas, il faut que chaque fichier soit vérifié de nouveau.
        entries.getValue("annee").trashed = false
        DeskModel.open(context, DriveFolder("annee", "2026", "d"))
        screen.waitUntil(WAIT_MS) { DeskModel.state.value.run { busy == null && here?.id == "annee" } }
        assertFalse(plugged().canFormat)
        send(88, "a1" to hashes[0], "b2" to hashes[1])
        assertFalse("il en manque un", plugged().canFormat)
        BackupMemory(context).follow(Delivery(BackupMemory(context).operation!!.cardId!!, 88, hashes.toSet()))
        send(88, "x9" to hashes[2])
        runBlocking(Dispatchers.IO) { BackupMemory(context).conclude(context, queue.state.value) }
        assertTrue(plugged().canFormat)
    }

    @Test
    fun `corbeille constatee sans le SSD, decomptee tout de suite, fiche corrigee a son retour`() {
        savedTwice()
        FakeDocuments.unplugged += SSD
        entries.getValue("annee").trashed = true
        openDesk()
        tap("2026")
        waitFor("ce qu'il contient ne compte plus comme copie")
        assertEquals(1, BackupMemory(context).operation?.safety?.copies)
        FakeDocuments.unplugged.clear()
        assertFalse(plugged().canFormat)
        assertEquals(listOf(emptySet<String>(), emptySet()), rawOnDrive())
    }

    @Test
    fun `corbeille constatee sans la file d'envoi, rien n'est dit formatable, puis decompte a son retour`() {
        val (_, hashes) = savedTwice()
        openDesk()
        closeQueue(context)
        entries.getValue("annee").trashed = true
        tap("2026")
        waitFor("ce qu'il contient ne compte plus comme copie")
        runBlocking { BackupModel.watchCard(context, fresh = true) }
        assertTrue(BackupModel.state.value.plugged is PluggedCard.Unreadable)
        assertTrue(BackupModel.state.value.cards.isEmpty())
        openQueue(context)
        // L'essai a effacé la base : ses envois sont remis tels que la vraie les aurait gardés.
        runBlocking(Dispatchers.IO) {
            val opened = QueueStore.get(context)
            opened.updateSettings { it.copy(paused = true) }
            opened.add(
                SendPlan("Essai", hashes.indices.map { PlannedFile(listOf("Dolly"), "$it.MP4", listOf(SourcePart("content://$it", 5)), 5, 0, "video/mp4") }),
                TargetFolder("annee", "2026"), 77,
            )
            opened.state.value.items.zip(hashes) { item, sha -> opened.modify(item.id) { it.copy(status = ItemStatus.SENT, upload = it.upload.copy(sha256 = sha)) } }
        }
        assertFalse(plugged().canFormat)
        assertTrue(WithdrawnStore(context).seen.isEmpty())
        assertEquals(hashes.toSet(), WithdrawnStore(context).hashes)
        assertEquals(listOf(emptySet<String>(), emptySet()), rawOnDrive())
    }

    @Test
    fun `fichier deja a la corbeille quand l'appli le relit, il ne compte plus`() {
        val (_, hashes) = savedTwice()
        selectSecond()
        entries.getValue("b2").trashed = true
        DeskModel.rename(context, "b2", "Treuil")
        waitFor("déjà dans la corbeille de Drive")
        assertEquals(setOf(hashes[1]), WithdrawnStore(context).hashes)
        assertFalse(plugged().canFormat)
        assertEquals(1, plugged().notOnDrive)
    }

    @Test
    fun `dossier introuvable, la carte repasse a Ne pas formater jusqu'au nouvel envoi verifie`() {
        val (cardId, hashes) = savedTwice()
        val folder = entries.remove("annee")!!
        openDesk()
        tap("2026")
        waitFor("supprimé, ou votre accès a été retiré")
        waitFor("Ne formatez pas les cartes concernées.")
        shot("rangement-15-dossier-introuvable")
        assertDiscounted(hashes)
        // Accès rendu : le voir ne suffit pas.
        entries["annee"] = folder
        DeskModel.open(context, DriveFolder("annee", "2026", "d"))
        screen.waitUntil(WAIT_MS) { DeskModel.state.value.run { busy == null && here?.id == "annee" } }
        assertFalse(plugged().canFormat)
        BackupMemory(context).follow(Delivery(cardId, 88, hashes.toSet()))
        send(88, "a1" to hashes[0], "b2" to hashes[1], "x9" to hashes[2])
        runBlocking(Dispatchers.IO) { BackupMemory(context).conclude(context, queue.state.value) }
        assertTrue(plugged().canFormat)
    }

    @Test
    fun `fichier introuvable quand l'appli le relit, il ne compte plus`() {
        val (_, hashes) = savedTwice()
        selectSecond()
        entries.remove("b2")
        DeskModel.rename(context, "b2", "Treuil")
        waitFor("Choisissez le dossier à nouveau")
        assertEquals(setOf(hashes[1]), WithdrawnStore(context).hashes)
        assertFalse(plugged().canFormat)
    }

    // Tout ce que l'appli regarde de Drive, et ce que Google peut répondre. Avant, « Vider la file » faisait oublier ces arrivées.

    private fun assertDiscounted(hashes: List<String>, how: String = "") {
        assertEquals(how, hashes.toSet(), WithdrawnStore(context).hashes)
        assertTrue(how, WithdrawnStore(context).seen.isEmpty())
        assertEquals(how, listOf(emptySet<String>(), emptySet()), rawOnDrive())
        assertEquals(how, 1, BackupMemory(context).operation?.safety?.copies)
        assertFalse(how, plugged().canFormat)
    }

    private fun checkBeforeLeaving() = runBlocking { SendCheck.run(context, true, 2026, tokens, server.url("/")) }

    private fun openYear() {
        DeskModel.open(context, DriveFolder("annee", "2026", "d"))
        screen.waitUntil(WAIT_MS) { DeskModel.state.value.run { busy == null && message != null } }
    }

    /** Un fichier de plus à envoyer vers le même dossier. */
    private fun addWaiting() = runBlocking(Dispatchers.IO) {
        queue.add(SendPlan("Suite", listOf(PlannedFile(listOf("Dolly"), "Suite.MP4", listOf(SourcePart("content://suite", 5)), 5, 0, "video/mp4"))), TargetFolder("annee", "2026"), 99)
    }

    private fun chooseElsewhere() {
        addWaiting()
        SendModel.askDrive = { client }
        SendModel.chooseElsewhere(context)
        screen.waitUntil(WAIT_MS) { SendModel.state.value.run { busy == null && (moving != null || error != null) } }
    }

    private fun sendNext() {
        addWaiting()
        val support = object : QueueSupport {
            override fun isReachable(item: QueueItem) = true
            override fun onGone(driveId: String) = noticeGone(context, driveId)
            override fun source(item: QueueItem) = object : UploadSource {
                override val name = item.name
                override val declaredSize = item.size
                override fun lastModified() = 1L
                override fun open() = object : ReadChannel {
                    private var at = 0L
                    override val size = declaredSize
                    override fun read(buffer: ByteBuffer): Int {
                        if (at == size) return -1
                        buffer.put(at.toByte())
                        at++
                        return 1
                    }
                    override fun seek(position: Long) { at = position }
                    override fun close() = Unit
                }
            }
        }
        val journal = object : Journal { override fun log(event: String, data: Map<String, Any?>) = Unit }
        runBlocking(Dispatchers.IO) {
            queue.updateSettings { it.copy(paused = false, blockedBy = null) }
            QueueRunner(queue, support, tokens, { _, _, _ -> }, journal, baseUrl = server.url("/")) { http }.run()
        }
    }

    private fun lostAfterClear(gone: () -> Unit, look: () -> Unit) {
        val (_, hashes) = savedTwice()
        runBlocking(Dispatchers.IO) { queue.clear() }
        assertTrue("vider la file ne change pas le bilan", plugged().canFormat)
        gone()
        look()
        assertDiscounted(hashes)
    }

    private val trashed = { entries.getValue("annee").trashed = true }
    private val removed = { entries.remove("annee"); Unit }

    @Test fun `file videe, corbeille vue au controle avant de partir`() = lostAfterClear(trashed) { checkBeforeLeaving() }
    @Test fun `file videe, corbeille vue dans le rangement`() = lostAfterClear(trashed, ::openYear)
    @Test fun `file videe, corbeille vue par Choisir un autre dossier`() = lostAfterClear(trashed, ::chooseElsewhere)
    @Test fun `file videe, corbeille vue par l'envoi suivant`() = lostAfterClear(trashed, ::sendNext)
    @Test fun `file videe, absence vue au controle avant de partir`() = lostAfterClear(removed) { checkBeforeLeaving() }
    @Test fun `file videe, absence vue dans le rangement`() = lostAfterClear(removed, ::openYear)
    @Test fun `file videe, absence vue par Choisir un autre dossier`() = lostAfterClear(removed, ::chooseElsewhere)
    @Test fun `file videe, absence vue par l'envoi suivant`() = lostAfterClear(removed, ::sendNext)

    @Test
    fun `controle avant de partir, la corbeille decompte sans rien vider`() {
        val (_, hashes) = savedTwice()
        trashed()
        val answer = checkBeforeLeaving()
        assertEquals(SendReadiness.Level.ACTION, answer.level)
        assertTrue(answer.text, "ne compte plus comme copie" in answer.text)
        assertDiscounted(hashes)
    }

    @Test
    fun `reseau coupe, panne, jeton ou droit refuse, le bilan ne change pas`() {
        savedTwice()
        for (code in listOf(0, 401, 403, 408, 429, 500, 503)) {
            failure = code
            openYear()
            checkBeforeLeaving()
            assertTrue("$code", WithdrawnStore(context).run { hashes.isEmpty() && seen.isEmpty() })
            assertTrue("$code", plugged().canFormat)
            DeskModel.home()
        }
        failure = null
    }

    @Test
    fun `file videe puis illisible, une perte vue ne laisse rien dire formatable`() {
        savedTwice()
        runBlocking(Dispatchers.IO) { queue.clear() }
        closeQueue(context)
        trashed()
        checkBeforeLeaving()
        assertTrue(BackupMemory(context).hasUnknownLoss)
        runBlocking { BackupModel.watchCard(context, fresh = true) }
        assertTrue(BackupModel.state.value.plugged is PluggedCard.Unreadable)
        assertTrue(BackupModel.state.value.cards.isEmpty())
    }

    @Test
    fun `renommer et deplacer ne changent pas le bilan`() {
        savedTwice()
        openFolder()
        tap("DJI_0002_W.MP4")
        tap("Renommer")
        screen.onNode(hasSetTextAction()).performTextClearance()
        screen.onNode(hasSetTextAction()).performTextInput("Treuil")
        tap("Renommer ce fichier")
        waitFor("Nouveau nom : « Treuil.MP4 »")
        DeskModel.choose(setOf("a1", "b2"))
        DeskModel.startMove()
        DeskModel.home()
        waitFor("Ouvrez le dossier d'arrivée")
        DeskModel.open(context, DriveFolder("rex", "Rex", "d"))
        waitFor("Déplacer ici, 2 fichiers")
        tap("Déplacer ici, 2 fichiers")
        waitFor("2 fichiers déplacés.")
        assertTrue(plugged().canFormat)
        assertEquals(2, BackupMemory(context).operation?.safety?.copies)
        assertTrue(WithdrawnStore(context).hashes.isEmpty())
    }

    @Test
    fun `aucun rangement pendant une copie ou un envoi, meme si l'ecran le demandait`() {
        savedTwice()
        openFolder()
        for (kind in listOf(RunKind.BACKUP, RunKind.QUEUE)) {
            val run = checkNotNull(RunHub.start(context, kind, "Travail"))
            for (action in listOf<() -> Unit>(
                { DeskModel.choose(setOf("b2")); DeskModel.trash(context) },
                { DeskModel.rename(context, "b2", "Autre") },
                { DeskModel.createFolder(context, "Jour 3") },
                { DeskModel.choose(setOf("b2")); DeskModel.startMove(); DeskModel.moveHere(context) },
            )) {
                action()
                screen.waitUntil(WAIT_MS) { DeskModel.state.value.run { busy == null && message != null } }
                assertTrue(DeskModel.state.value.message?.text.orEmpty().startsWith("Une copie ou un envoi est en cours."))
                DeskModel.cancelMove()
            }
            run.finish(RunOutcome.VERIFIED, "Fini")
            screen.waitUntil(WAIT_MS) { RunHub.runs.value.active.isEmpty() }
        }
        assertEquals(emptyList<Pair<String, String>>(), writes)
        assertTrue(plugged().canFormat)
    }

    /** Carte de trois fichiers, sauvegardée et envoyée : deux copies vérifiées partout. Rend sa fiche et ses empreintes. */
    private fun savedTwice(): Pair<String, List<String>> {
        val cardId = recordCard(onDrive = true)
        val hashes = CardBook(ssd).load()!!.single().contents!!.toList()
        entries.getValue("a1").sha = hashes[0]
        entries.getValue("b2").sha = hashes[1]
        entries["x9"] = Entry("x9", "DJI_0009_W.MP4", "rex", folder = false, sent = true, sha = hashes[2])
        send(77, "a1" to hashes[0], "b2" to hashes[1], "x9" to hashes[2])
        BackupMemory(context).operation = Operation(
            BackupTarget("2026", "2026-10-18 Dolly et Max - Mont Granier", "Drone M30T"), "2026-10-18T10:00:00.000Z", cardId, send = true, cardId = cardId,
            safety = CardSafety(complete = true, saved = 3, toSend = 3, sent = 3), batchAtMs = 77, hashes = hashes.toSet(),
        )
        BackupModel.refresh(context)
        assertEquals(2, BackupMemory(context).operation?.safety?.copies)
        return cardId to hashes
    }

    /** Fichiers arrivés et vérifiés, tels que la file les garde. */
    private fun send(atMs: Long, vararg files: Pair<String, String>) = runBlocking(Dispatchers.IO) {
        queue.updateSettings { it.copy(paused = true) }
        val known = queue.state.value.items.mapTo(HashSet()) { it.id }
        queue.add(
            SendPlan("Essai", files.map { (id, _) -> PlannedFile(listOf("Dolly"), "$id.MP4", listOf(SourcePart("content://$id$atMs", 5)), 5, 0, "video/mp4") }),
            TargetFolder("annee", "2026"), atMs,
        )
        queue.state.value.items.filter { it.id !in known }.zip(files) { item, (id, sha) ->
            queue.modify(item.id) { it.copy(status = ItemStatus.SENT, upload = it.upload.copy(sha256 = sha, fileId = id)) }
        }
    }

    /** Bilan de la carte branchée, relu tout de suite comme au retour dans l'appli. */
    private fun plugged(): CardBalance {
        var last: PluggedCard = PluggedCard.Unchecked
        screen.waitUntil(WAIT_MS) {
            runBlocking { BackupModel.watchCard(context, fresh = true) }
            last = BackupModel.state.value.plugged
            last is PluggedCard.Known
        }
        return (last as PluggedCard.Known).balance
    }

    /** Empreintes notées dans chacun des deux exemplaires des fiches, lues telles quelles sur le SSD simulé. */
    private fun rawOnDrive(): List<Set<String>> = listOf("cartes.json", "cartes.copie.json").map { name ->
        val card = JSONObject(File(FakeDocuments.volumes.getValue(SSD), "ESAM/_systeme/$name").readText()).getJSONArray("cards").getJSONObject(0)
        card.getJSONArray("onDrive").let { all -> List(all.length(), all::getString).toSet() }
    }

    private fun assertCorrectedBeforeGoogle(sha: String) {
        val known = checkNotNull(atTrash) { "Google n'a reçu aucune demande" }
        assertEquals("les deux exemplaires de la fiche", listOf(2, 2), known.inBothCopies.map { it.size })
        assertTrue(known.inBothCopies.none { sha in it })
        assertEquals(1, known.safety?.copies)
        assertEquals(1 to false, known.plugged.copies to known.plugged.canFormat)
        assertTrue(known.plugged.advice.startsWith("Ne pas formater"))
        assertEquals(listOf(1), known.cards.map { it.copies })
        assertTrue(sha in WithdrawnStore(context).hashes)
    }

    private fun openDesk() {
        tap("Envoi")
        // Sous la file, s'il y en a une : à faire défiler.
        screen.waitUntil(WAIT_MS) { runCatching { reveal("Ranger dans Drive") }.isSuccess }
        tap("Ranger dans Drive")
        waitFor("Dossier de l'année")
    }

    private fun openFolder() {
        openDesk()
        tap("2026")
        waitFor("Dolly et Max")
        tap("Dolly et Max")
        waitFor("DJI_0002_W.MP4")
        // Affichée n'est pas encore libre : une action demandée tout de suite serait ignorée.
        screen.waitUntil(WAIT_MS) { DeskModel.state.value.busy == null }
    }

    private fun selectSecond() {
        openFolder()
        tap("DJI_0002_W.MP4")
        waitFor("Déplacer, 1 fichier")
    }

    private fun confirmTrash(shot: String? = null) {
        tap("Corbeille")
        waitFor("repasse à « Ne pas formater »")
        if (shot != null) shot(shot)
        atTrash = null
        screen.onNodeWithText("Mettre à la corbeille").performClick()
    }

    private fun field(label: String) = contains(label) and hasSetTextAction()

    private fun button(text: String): SemanticsNodeInteraction = screen.onNodeWithText(text.replace(Regex("(\\d) "), "$1 "))

    private fun reveal(text: String) {
        if (screen.onAllNodes(contains(text)).fetchSemanticsNodes().isEmpty()) screen.onNode(hasScrollToNodeAction()).performScrollToNode(contains(text))
    }

    private fun tap(text: String) {
        // La liste d'un dossier s'affiche juste avant que l'appli soit libre : d'ici là, ses lignes sont inactives.
        screen.waitUntil(WAIT_MS) { DeskModel.state.value.busy == null }
        val exact = SemanticsMatcher("est « $text »") { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.replace('\u00A0', ' ') == text } }
        if (screen.onAllNodes(exact).fetchSemanticsNodes().isEmpty()) reveal(text)
        val found = if (screen.onAllNodes(exact).fetchSemanticsNodes().isNotEmpty()) exact else contains(text)
        screen.onAllNodes(found).onLast().performClick()
    }

    private fun answer(request: RecordedRequest): MockResponse {
        val id = request.url.pathSegments.last()
        if (request.method != "GET") writes += request.method to request.body?.utf8().orEmpty()
        if (id == "files" && request.method == "GET") {
            val parent = Regex("'([^']+)' in parents").find(request.url.queryParameter("q")!!)?.groupValues?.get(1)
            return json(JSONObject().put("files", JSONArray(entries.values.filter { (parent == null || it.parent == parent) && !it.trashed }.map(::describe))))
        }
        val change = request.body?.utf8()?.ifEmpty { null }?.let(::JSONObject)
        if (id == "files") {
            val entry = Entry("nouveau", change!!.getString("name"), change.getJSONArray("parents").getString(0), folder = true, sent = false)
            entries[entry.id] = entry
            return json(describe(entry))
        }
        failure?.let { return if (it == 0) MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build() else MockResponse(code = it, body = "{}") }
        val entry = entries[id] ?: return MockResponse(code = 404, body = "{}")
        if (request.method == "PATCH" && change != null) {
            if (change.has("name")) entry.name = change.getString("name")
            change.optJSONObject("appProperties")?.let { entry.origin += it.getString("esamOrigine") }
            if (change.optBoolean("trashed")) {
                atTrash = Known(
                    rawOnDrive(), BackupMemory(context).operation?.safety,
                    PreparedBackup.inspect(SdCard(context, FakeDocuments.tree("1234-ABCD")), ssd, 0).balance, CardBalance.all(ssd),
                )
                if (refuses) return MockResponse(code = 403, body = """{"error":{"code":403,"errors":[{"reason":"insufficientFilePermissions"}]}}""")
                entry.trashed = true
            }
            request.url.queryParameter("addParents")?.let { entry.parent = it }
        }
        return json(describe(entry))
    }

    private fun describe(entry: Entry) = JSONObject().apply {
        put("id", entry.id).put("name", entry.name).put("driveId", "d").put("parents", JSONArray(listOf(entry.parent))).put("trashed", entry.trashed)
        put("mimeType", if (entry.folder) DriveClient.FOLDER_TYPE else "video/mp4").put("capabilities", JSONObject())
        if (!entry.folder) put("sha256Checksum", entry.sha).put("size", "4200000000")
        if (entry.sent) put("appProperties", JSONObject().put("esamEssai", "essai"))
    }

    private fun json(body: JSONObject) = MockResponse(body = body.toString())

    private companion object {
        const val WAIT_MS = 20_000L
        const val SSD = "SSD1-0001"
    }
}
