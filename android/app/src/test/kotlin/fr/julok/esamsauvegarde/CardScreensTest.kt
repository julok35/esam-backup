/* Onglet Carte : ce qu'il dit de la carte branchée, du départ et d'une carte sans rien de nouveau. */
package fr.julok.esamsauvegarde

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.backup.Departure
import fr.julok.esamsauvegarde.backup.PluggedCard
import fr.julok.esamsauvegarde.backup.Watched
import fr.julok.esamsauvegarde.backup.answerOf
import fr.julok.esamsauvegarde.backup.departureFix
import fr.julok.esamsauvegarde.copy.CopyService
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.queue.SendReadiness
import fr.julok.esamsauvegarde.core.queue.SendReadiness.Level
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.JobNetwork
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.RunSession
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.ui.Tone
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], shadows = [ShadowFileCalls::class], qualifiers = PHONE)
class CardScreensTest : PluggedScreens() {
    private val target = BackupTarget("2026", "2026-10-18 Dolly et Max - Mont Granier", "Drone M30T")
    private val twoCopies = CardSafety(complete = true, saved = 3, toSend = 3, sent = 3)
    private val finished = "Sauvegarde terminée. 3 fichiers copiés et vérifiés, 0 déjà sauvegardé, 0 échec."

    private fun assertNever(text: String) = screen.onAllNodes(contains(text)).assertCountEquals(0)

    private fun waitGone(text: String) = screen.waitUntil(20_000) { screen.onAllNodes(contains(text)).fetchSemanticsNodes().isEmpty() }

    private fun analyse() {
        // Avec un bilan ou une reprise, les supports tiennent en une ligne.
        screen.waitUntil(20_000) { listOf("Branchée", "Carte et SSD branchés").any { screen.onAllNodes(contains(it)).fetchSemanticsNodes().isNotEmpty() } }
        screen.onNodeWithText("Analyser la carte").performClick()
    }

    private fun otherCardAfterTwoCopies() {
        connectDrive()
        showBackup(target, twoCopies, RunOutcome.VERIFIED, "$finished\n${twoCopies.advice}")
        waitFor("La carte peut être formatée dans l'appareil")
        plugOther()
        waitFor("Aucun fichier de cette carte n'est sur ce SSD.")
        // Chaque bloc dit de quelle carte il parle.
        waitFor("Carte branchée : sans nom (5678-EF00)")
        waitFor("Dernière sauvegarde : une autre carte")
        // Le bilan de la première carte reste, sans rien autoriser.
        waitFor("Drive : 3 fichiers vérifiés")
        waitFor("Rebranchez la carte avant de la formater")
        assertNever("peut être formatée")
    }

    @Test
    fun `une autre carte est branchee, le feu vert de la premiere disparait`() {
        otherCardAfterTwoCopies()
        shot("raccord-1-autre-carte")
        screen.onNodeWithText("Cartes connues : 1").performScrollTo().performClick()
        waitFor("Sauvegardée le 18/10/2026")
        screen.onNode(contains("Sauvegardée le")).performScrollTo()
        assertNever("peut être formatée")
        shot("raccord-2-cartes-connues")
        // Dans l'historique, la phrase écrite ce jour-là n'est plus une autorisation.
        screen.onNodeWithText("Historique").performClick()
        waitFor("Copiée sur le SSD et vérifiée")
        screen.onNode(contains("Copiée sur le SSD et vérifiée")).performClick()
        waitFor("Deux copies vérifiées ce jour-là")
        assertNever("peut être formatée")
    }

    @Test
    @Config(qualifiers = "+notnight", fontScale = 1.5f)
    fun `une autre carte est branchee, theme clair et grands caracteres`() {
        otherCardAfterTwoCopies()
        shot("raccord-1-clair-grand")
    }

    @Test
    @Config(fontScale = 2f)
    fun `une autre carte est branchee, police doublee`() {
        otherCardAfterTwoCopies()
        screen.onNode(contains("Carte branchée : sans nom (5678-EF00)")).assertIsDisplayed()
        screen.onNode(contains("Dernière sauvegarde : une autre carte")).assertIsDisplayed()
        shot("raccord-1-police-2")
    }

    @Test
    fun `carte ou SSD retire, le feu vert disparait`() {
        showBackup(target, twoCopies)
        waitFor("La carte peut être formatée dans l'appareil")
        FakeDocuments.unplugged += "SSD1-0001"
        waitFor("Branchez le SSD pour contrôler cette carte.")
        assertNever("peut être formatée")
        shot("raccord-3-sans-ssd")
        FakeDocuments.unplugged.clear()
        waitFor("La carte peut être formatée dans l'appareil")
        FakeDocuments.unplugged += "1234-ABCD"
        waitFor("Aucune carte branchée")
        assertNever("peut être formatée")
        shot("raccord-4-sans-carte")
    }

    @Test
    fun `fichier ajoute sur la carte, relue au retour dans l'appli`() {
        showBackup(target, twoCopies)
        waitFor("La carte peut être formatée dans l'appareil")
        screen.onNodeWithText("Historique").performClick()
        // Retiré de l'écran, le bilan est oublié : la carte peut resservir.
        waitFor("Rien pour l'instant")
        assertEquals(PluggedCard.Unchecked, BackupModel.state.value.plugged)
        File(FakeDocuments.volumes.getValue("1234-ABCD"), "DCIM/DJI_001/DJI_20261019100000_0002_W.MP4").writeBytes(ByteArray(500))
        screen.onNodeWithText("Carte").performClick()
        waitFor("1 fichier de cette carte n'est pas sauvegardé.")
        assertNever("peut être formatée")
    }

    @Test
    fun `reprise avec une autre carte, l'analyser au lieu de la reprendre`() {
        showBackup(target, null)
        waitFor("Reprendre la sauvegarde")
        plugOther()
        waitFor("Ce n'est pas sa carte qui est branchée")
        waitGone("Reprendre la sauvegarde")
        shot("raccord-5-reprise-autre-carte")
        analyse()
        waitFor("1 fichier à copier")
        waitFor("ne pourra plus être reprise")
        shot("raccord-6-remplace-interrompue")
    }

    @Test
    fun `analyse, nombre de fichiers et volume lus sur la carte`() {
        connectDrive()
        recordCard(count = 1)
        refresh()
        analyse()
        waitFor("2 fichiers à copier")
        waitFor("Lu sur la carte : 3 fichiers, 120 Ko.")
        waitFor("2 vidéos, 1 autre.")
        waitFor("Comparez avec l'appareil")
        shot("raccord-7-analyse")
        // La carte est échangée pendant la saisie.
        plugOther()
        waitFor("Ce n'est plus la carte analysée.")
        screen.onNodeWithText("Sauvegarder et envoyer").performClick()
        waitFor("La carte ou le SSD a changé depuis l'analyse.")
        assertFalse(CopyService.isBusy)
    }

    @Test
    fun `carte retiree puis remise, l'analyse d'avant est jetee`() {
        analyse()
        waitFor("3 fichiers à copier")
        val card = checkNotNull(FakeDocuments.volumes.remove("1234-ABCD"))
        waitFor("La carte ou le SSD a changé depuis l'analyse.")
        FakeDocuments.volumes["1234-ABCD"] = card
        waitFor("Branchée")
        assertNever("3 fichiers à copier")
        assertNull(BackupModel.state.value.prepared)
    }

    @Test
    fun `carte reutilisee pendant que l'ecran etait cache, l'analyse d'avant est jetee`() {
        analyse()
        waitFor("3 fichiers à copier")
        BackupModel.stopWatching()
        File(FakeDocuments.volumes.getValue("1234-ABCD"), "DCIM/DJI_001/DJI_20261019100000_0002_W.MP4").writeBytes(ByteArray(500))
        runBlocking { BackupModel.watchCard(context, fresh = true) }
        waitFor("La carte ou le SSD a changé depuis l'analyse.")
        assertNull(BackupModel.state.value.prepared)
    }

    @Test
    fun `ecran cache depuis l'analyse, la sauvegarde relit la carte`() {
        fun startAfter(hidden: Boolean): Boolean {
            analyse()
            waitFor("3 fichiers à copier")
            if (hidden) BackupModel.stopWatching()
            screen.onNodeWithText("Sauvegarder").performClick()
            screen.waitUntil(20_000) { BackupModel.state.value.run { prepared == null && busy == null } }
            BackupModel.forget(context)
            return BackupModel.takePrepared() == null
        }
        DriveSettingsStore.get(context).update { it.copy(folder = null) }
        assertFalse("Analyse à l'écran : elle sert", startAfter(hidden = false))
        assertTrue("Écran caché : la carte est relue", startAfter(hidden = true))
    }

    @Test
    fun `envoi de nombreux petits fichiers, la carte n'est pas relue a chaque fois`() {
        val read = Watched("carte", "ssd", "sauvegarde", arrived = 10, atMs = 100_000)
        assertTrue(read.covers(read.copy(arrived = 14, atMs = 103_000)))
        assertFalse(read.covers(read.copy(arrived = 14, atMs = 131_000)))
        assertTrue(read.covers(read.copy(atMs = 131_000)))
        assertFalse(read.covers(read.copy(atMs = 161_000)))
        // Un changement de support ou de sauvegarde n'attend jamais.
        assertFalse(read.covers(read.copy(card = "autre", atMs = 100_001)))
        assertFalse(read.covers(read.copy(ssd = null, atMs = 100_001)))
        assertFalse(read.covers(read.copy(operation = "autre", atMs = 100_001)))
    }

    @Test
    fun `carte deja dans Drive puis resservie, l'analyse n'annonce pas deux copies`() {
        connectDrive()
        recordCard(count = 2, onDrive = true)
        refresh()
        analyse()
        waitFor("1 fichier à copier")
        assertNever("eux copies vérifiées")
        assertNever("peut être formatée")
    }

    @Test
    fun `rien de nouveau, seul l'envoi est propose`() {
        connectDrive()
        val old = BackupTarget("2026", "2026-08-02 Rex - Chamrousse", "Drone M30T")
        recordCard(target = old)
        refresh()
        analyse()
        waitFor("Rien de nouveau")
        waitFor("3 fichiers n'ont qu'une copie vérifiée, sur le SSD.")
        waitFor("2026-08-02 Rex - Chamrousse")
        assertNever("Animal ou animaux")
        shot("raccord-8-rien-de-nouveau")
        screen.onNodeWithText("Envoyer 3 fichiers vers Drive").performClick()
        // Le même dossier du SSD, sans rien ressaisir.
        screen.waitUntil(20_000) { BackupMemory(context).operation?.target == old }
        assertEquals(true, BackupMemory(context).operation?.send)
    }

    @Test
    @Config(qualifiers = "+notnight", fontScale = 1.5f)
    fun `rien de nouveau, theme clair et grands caracteres`() {
        connectDrive()
        recordCard()
        refresh()
        analyse()
        waitFor("Rien de nouveau")
        shot("raccord-8-clair-grand")
    }

    @Test
    fun `rien de nouveau et deux copies, feu vert et rien a envoyer`() {
        connectDrive()
        recordCard(onDrive = true)
        refresh()
        // Le bilan arrive tout seul, et change le bouton.
        waitFor("Analyser de nouveau")
        screen.onNodeWithText("Analyser de nouveau").performClick()
        waitFor("Rien de nouveau")
        waitFor("La carte peut être formatée dans l'appareil")
        assertNever("Envoyer")
        shot("raccord-9-rien-deux-copies")
        plugOther()
        waitFor("Ce n'est plus la carte analysée.")
        assertNever("peut être formatée")
    }

    /** [readiness] nul : Drive n'a pas encore répondu. */
    private fun depart(readiness: SendReadiness?, check: (RunSession) -> Unit) {
        connectDrive()
        val asked = mutableListOf<Int>()
        val pending = CompletableDeferred<SendReadiness>()
        BackupModel.askDrive = { _, _, year ->
            asked += year
            readiness ?: pending.await()
        }
        refresh()
        analyse()
        waitFor("3 fichiers à copier")
        screen.onNodeWithText("Sauvegarder et envoyer").performClick()
        screen.waitUntil(20_000) { asked.isNotEmpty() }
        assertEquals(listOf(2026), asked)
        // La sauvegarde a été demandée à Android sans attendre la réponse, quelle qu'elle soit.
        val started = generateSequence { shadowOf(RuntimeEnvironment.getApplication()).nextStartedService }.mapNotNull { it.component?.className }.toList()
        assertTrue("$started", CopyService::class.java.name in started)
        assertTrue(BackupMemory(context).operation?.send == true)
        // Le simulateur ne fait pas tourner le service : l'avancement est posé à la main.
        val run = checkNotNull(RunHub.start(context, RunKind.BACKUP, "${target.intervention} / ${target.source}"))
        try {
            run.overall(Overall(3_000_000_000, 78_000_000_000, "3 %", "4 fichiers sur 84 - 1,5 Go sur 39 Go"))
            waitFor("3 %")
            check(run)
        } finally {
            pending.complete(SendReadiness(Level.READY, "Prêt : l'envoi ira dans « 2026 »."))
            run.finish(RunOutcome.CANCELLED, "Essai")
        }
    }

    @Test
    fun `depart possible, avec un avertissement`() = depart(
        SendReadiness(Level.WARNING, "Pas de Wi-Fi pour le moment : l'envoi l'attendra. Pour envoyer maintenant, autorisez les données mobiles."),
    ) {
        waitFor("Vous pouvez partir")
        waitFor("Pas de Wi-Fi pour le moment")
        waitFor("Laissez la carte et le SSD branchés.")
        assertNever("connecter à Drive")
        // Sans réseau du tout, autoriser les données mobiles ne changerait rien.
        assertNever("Autoriser les données mobiles")
    }

    @Test
    fun `depart sans Wi-Fi, donnees mobiles autorisees depuis l'avertissement`() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val mobile = ShadowNetworkCapabilities.newInstance()
        shadowOf(mobile).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(mobile).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, mobile)
        depart(SendReadiness(Level.WARNING, checkNotNull(JobNetwork.departureWarning(context, allowMobileData = false)))) {
            waitFor("Pas de Wi-Fi pour le moment")
            shot("raccord-10-depart-avertissement")
            BackupModel.askDrive = { _, allowed, _ -> SendReadiness(if (allowed) Level.READY else Level.ACTION, "Prêt : l'envoi ira dans « 2026 ».") }
            screen.onNodeWithText("Autoriser les données mobiles").performClick()
            waitFor("L'envoi ira dans « 2026 »")
            assertTrue(runBlocking(Dispatchers.IO) { QueueStore.get(context) }.state.value.settings.allowMobileData)
        }
    }

    @Test
    fun `depart, dossier perdu dans Drive, la consigne sur les cartes passe devant`() =
        depart(SendReadiness(Level.READY, "Prêt : l'envoi ira dans « 2026 ».", copiesLost = true, copiesUnchecked = true)) {
            waitFor("Ne formatez pas les cartes concernées")
            waitFor("L'appli n'a pas pu contrôler tous les dossiers déjà envoyés.")
            waitFor("Vous pouvez partir")
            assertNever("sans envoi pour l'instant")
            shot("depart-dossier-perdu")
        }

    @Test
    fun `depart, dossiers pas tous controles, l'ecran le dit sans retenir l'envoi`() =
        depart(SendReadiness(Level.READY, "Prêt : l'envoi ira dans « 2026 ».", copiesUnchecked = true)) {
            waitFor("Contrôlez Drive avant de formater une carte")
            waitFor("Vous pouvez partir")
            assertNever("sans envoi pour l'instant")
            shot("depart-controle-incomplet")
        }

    @Test
    fun `depart bloque et dossier perdu, les deux se lisent`() = depart(refused.copy(copiesLost = true)) {
        waitFor("Ne formatez pas les cartes concernées")
        waitFor("À faire avant de partir")
        shot("depart-dossier-perdu-et-bloque")
    }

    private val refused = SendReadiness(Level.ACTION, "L'appli n'a plus accès au dossier « 2026 ». Choisissez-le de nouveau.")

    @Test
    fun `depart avec un envoi bloque, puis Drive reconnecte`() = depart(refused) {
        waitFor("À faire avant de partir")
        waitFor("L'envoi vers Drive ne suivra pas.")
        waitFor("La copie vers le SSD continue.")
        assertNever("Vous pouvez partir")
        assertNever("L'envoi suivra tout seul")
        // Le texte et le bouton annoncent le même geste.
        waitFor("Choisissez-le de nouveau.")
        screen.onNodeWithText("Choisir le dossier de l'année").assertIsEnabled()
        assertNever("connecter à Drive")
        shot("raccord-11-depart-bloque")
        BackupModel.askDrive = { _, _, _ -> SendReadiness(Level.READY, "Prêt : l'envoi ira dans « 2026 ».") }
        BackupModel.reconnected(context)
        waitFor("L'envoi ira dans « 2026 »")
        waitFor("Vous pouvez partir")
        assertNever("ne suivra pas")
        shot("raccord-12-depart-pret")
    }

    @Test
    @Config(qualifiers = "+notnight", fontScale = 1.5f)
    fun `depart bloque, theme clair et grands caracteres`() = depart(refused) {
        waitFor("L'envoi vers Drive ne suivra pas.")
        shot("raccord-11-clair-grand")
    }

    private val expired = SendReadiness(Level.ACTION, "L'autorisation Google n'est plus acceptée. Reconnectez-vous.")

    @Test
    fun `depart, reponse de Drive attendue`() = depart(null) {
        waitFor("Attendez avant de partir")
        assertNever("suivra tout seul")
        assertNever("Vous pouvez")
        shot("raccord-15-depart-controle")
    }

    @Test
    fun `depart bloque par la connexion, puis SSD debranche`() = depart(expired) { run ->
        waitFor("Reconnectez-vous.")
        screen.onNodeWithText("Se reconnecter à Drive").assertIsEnabled()
        assertNever("Choisir le dossier")
        shot("raccord-16-depart-connexion")
        BackupModel.askDrive = { _, _, _ -> SendReadiness(Level.READY, "Prêt : l'envoi ira dans « 2026 ».") }
        BackupModel.reconnected(context)
        waitFor("Vous pouvez partir")
        // Plus rien n'avance : l'autorisation de partir disparaît.
        run.message("Le SSD n'est plus branché. Rebranchez-le : la copie reprendra toute seule.", needsAction = true)
        waitGone("Vous pouvez partir")
        shot("raccord-17-depart-debranche")
    }

    @Test
    @Config(fontScale = 2f)
    fun `depart bloque, police doublee`() = depart(expired) {
        waitFor("À faire avant de partir")
        screen.onNode(contains("Reconnectez-vous.")).assertIsDisplayed()
        // Fixe en bas : la réparation ne demande pas de défiler.
        screen.onNodeWithText("Se reconnecter à Drive").assertIsDisplayed()
        shot("raccord-16-police-2")
    }

    private fun spoilCards() {
        val system = File(FakeDocuments.volumes.getValue("SSD1-0001"), "ESAM/_systeme")
        for (name in listOf("cartes.json", "cartes.copie.json")) File(system, name).writeText("{\"vers")
    }

    private fun warnedWithoutScrolling(name: String) {
        waitFor("Gardez toutes les cartes")
        screen.onNode(contains("Gardez toutes les cartes")).assertIsDisplayed()
        screen.onNode(contains("Les fiches des cartes ne se lisent plus sur ce SSD")).assertIsDisplayed()
        assertNever("peut être formatée")
        shot(name)
    }

    @Test
    fun `fiches des cartes illisibles, l'avertissement est en tete`() {
        recordCard(count = 2, onDrive = true)
        spoilCards()
        refresh()
        analyse()
        warnedWithoutScrolling("raccord-20-fiches-illisibles")
    }

    @Test
    fun `fiches des cartes illisibles, rien de nouveau a copier`() {
        recordCard(onDrive = true)
        spoilCards()
        refresh()
        analyse()
        waitFor("Rien de nouveau")
        waitFor("Carte branchée : « ")
        assertNever("Aucune carte branchée")
        warnedWithoutScrolling("raccord-21-fiches-illisibles-rien")
    }

    @Test
    fun `lecteur qui decroche sans cesse, la sauvegarde dit quoi essayer`() {
        showBackup(
            target, null, RunOutcome.INTERRUPTED,
            "La carte ou le SSD se débranche à chaque lecture. Essayez un autre lecteur, un autre câble " +
                "ou une autre prise, puis appuyez sur « Reprendre la sauvegarde ». Gardez la carte.",
        )
        waitFor("Ne pas formater la carte")
        waitFor("se débranche à chaque lecture")
        screen.onNodeWithText("Reprendre la sauvegarde").assertIsDisplayed()
        shot("raccord-22-decroche")
    }

    @Test
    fun `plusieurs cartes connues, celles a ne pas formater comptees`() {
        recordCard(onDrive = true)
        plugOther()
        recordCard(volume = "5678-EF00", label = "GoPro", target = BackupTarget("2026", "2026-10-18 Dolly et Max - Mont Granier", "GoPro"))
        plugOther("9ABC-0001", size = 8_000)
        recordCard(volume = "9ABC-0001", label = "Téléphone de Kévin", target = BackupTarget("2026", "2026-08-02 Rex - Chamrousse", "Kévin"))
        // Sa copie a disparu du SSD depuis.
        assertTrue(File(FakeDocuments.volumes.getValue("SSD1-0001"), "ESAM/01 - Secours/2026/2026-08-02 Rex - Chamrousse/Kévin").deleteRecursively())
        refresh()
        waitForSsd()
        waitFor("Cartes connues : 3, dont 2 à ne pas formater")
        shot("raccord-18-cartes-repliees")
        screen.onNode(contains("Cartes connues : 3")).performScrollTo().performClick()
        waitFor("Téléphone de Kévin")
        assertNever("peut être formatée")
        screen.onAllNodes(contains("Ne pas formater")).onLast().performScrollTo()
        shot("raccord-19-cartes-ouvertes")
    }

    @Test
    fun `texte et bouton du depart, pour chaque refus du controle`() {
        val folder = listOf(
            "Le dossier « 2026 » est dans la corbeille de Drive. Choisissez-en un autre.", "« 2026 » n'est pas un dossier. Choisissez le dossier de l'année.",
            "Votre compte n'a pas le droit d'ajouter des fichiers dans « 2026 ».", refused.text, "L'appli n'a pas accès à ce dossier. Choisissez-le à nouveau.",
        )
        for (reason in folder) assertEquals(reason, "Choisir le dossier de l'année", departureFix(reason).button)
        assertEquals("Se reconnecter à Drive", departureFix(expired.text).button)
        assertEquals("Se connecter à Drive", departureFix("Connectez-vous à Drive et choisissez le dossier de l'année.").button)
        // Rien à faire dans l'appli tant que l'administrateur n'a pas agi : le bouton vient ensuite, et le texte le dit.
        val blocked = departureFix("Votre organisation bloque cette appli. Demandez à l'administrateur Google de l'ESAM de l'autoriser.")
        assertTrue(blocked.text, blocked.text.endsWith("Ensuite, appuyez sur « ${blocked.button} »."))
    }

    @Test
    fun `feu vert, la reponse avant la preuve, sans changer un mot`() {
        val advice = CardSafety(complete = true, saved = 3, toSend = 3, sent = 3).advice
        assertEquals("La carte peut être formatée dans l'appareil" to "Deux copies vérifiées, SSD et Drive.", answerOf(advice, Tone.SUCCESS))
        // Sans bilan qui l'autorise, jamais en titre.
        assertEquals("Deux copies vérifiées, SSD et Drive", answerOf(advice, Tone.WARNING).first)
        assertEquals("Ne pas formater" to "Aucun fichier de cette carte n'est sur ce SSD.", answerOf("Ne pas formater : aucun fichier de cette carte n'est sur ce SSD.", Tone.WARNING))
    }

    @Test
    fun `controle impossible, la sauvegarde part et l'ecran le dit`() {
        connectDrive()
        BackupModel.askDrive = { _, _, _ -> throw IllegalStateException("services Google absents") }
        refresh()
        analyse()
        waitFor("3 fichiers à copier")
        screen.onNodeWithText("Sauvegarder et envoyer").performClick()
        val expected = Departure.Checked(SendReadiness(Level.WARNING, SendReadiness.UNVERIFIED))
        screen.waitUntil(20_000) { BackupModel.state.value.departure == expected }
        assertTrue(BackupMemory(context).operation?.send == true)
    }

    @Test
    fun `dossier de Drive d'une annee passee`() {
        DriveSettingsStore.get(context).update { it.copy(email = "essai@example.org", folder = DriveFolder("vieux", "2019", null), olderFolders = emptyList()) }
        refresh()
        waitFor("Les envois vont encore dans le dossier « 2019 »")
        analyse()
        waitFor("L'intervention est de 2026, mais l'envoi irait dans le dossier « 2019 »")
        shot("raccord-13-annee")
    }

    @Test
    fun `historique, intervention et appareil de chaque sauvegarde`() {
        checkNotNull(RunHub.start(context, RunKind.BACKUP, "${target.intervention} / ${target.source}")).finish(RunOutcome.VERIFIED, finished)
        checkNotNull(RunHub.start(context, RunKind.BACKUP, "Sauvegarde de la carte")).finish(RunOutcome.VERIFIED, finished)
        screen.onNodeWithText("Historique").performClick()
        waitFor(target.intervention)
        waitFor("Sauvegarde de la carte · Drone M30T")
        shot("raccord-14-historique")
    }
}
