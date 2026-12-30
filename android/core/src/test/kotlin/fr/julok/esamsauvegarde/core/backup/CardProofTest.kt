// Relecture croisée : la fiche d'une carte ne doit jamais promettre plus que ce qui est prouvé, ni moins.
package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.copy.CopySettings
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.index.PlanDecision
import fr.julok.esamsauvegarde.core.index.planImport
import fr.julok.esamsauvegarde.core.metrics.Phase
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardProofTest {
    private val shot = 1_792_000_000_000
    private val ssd = SteppedStore()
    private val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone")
    private var clock = 1_792_100_000_000

    private fun bytes(size: Int, seed: Int = size) = Random(seed).nextBytes(size)
    private fun prepare(card: FakeCard) = PreparedBackup.prepare(card, ssd, clock)
    private fun balance(card: FakeCard) = PreparedBackup.inspect(card, ssd, clock).balance

    private fun run(card: FakeCard, cancel: CancelSignal = CancelSignal()): BackupReport {
        clock += 3_600_000
        val listener = object : BackupListener {
            override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
            override fun log(event: String, data: Map<String, Any?>) = Unit
        }
        val settings = CopySettings(bufferSize = 4096, bufferCount = 2, freeSpaceMargin = 0)
        return BackupRunner(card, ssd, target, isoInstant(clock), cancel, listener, now = { clock }, settings = settings).run(prepare(card))
    }

    private fun record(card: FakeCard) = CardBook(ssd).load()!!.single { it.id == prepare(card).known!!.id }

    private fun send(card: FakeCard, report: BackupReport) =
        assertTrue(CardBook(ssd).confirmOnDrive(record(card).id, report.saved.mapTo(HashSet()) { it.sha256 }, isoInstant(clock)))

    /** Remet les fiches au format d'avant les empreintes par carte. */
    private fun forgetHashes() {
        for (name in listOf("cartes.json", "cartes.copie.json")) {
            val path = "${SteppedStore.SYSTEM}/$name"
            val old = ssd.files.getValue(path).decodeToString().replace(Regex(",\"(contents|onDrive)\":\\[[^]]*]"), "")
            ssd.files[path] = old.encodeToByteArray()
        }
    }

    @Test
    fun `carte archivee qui recoit un fichier connu du SSD mais jamais envoye, plus jamais deux copies`() {
        val first = FakeCard("CARTE-1").apply { for (i in 1..4) put("DCIM/a$i.MP4", bytes(500 + i), shot) }
        send(first, run(first))
        assertEquals(CardStatus.ARCHIVED, prepare(first).known?.status)
        // Le même vol sur une autre carte, sauvegardé sans envoi, puis recopié sur la première.
        val second = FakeCard("CARTE-2").apply { put("DCIM/b.MP4", bytes(900), shot) }
        run(second)
        first.put("DCIM/b.MP4", bytes(900), shot)

        // L'écran d'analyse lit ce statut pour dire « deux copies vérifiées, SSD et Drive ».
        assertFalse(balance(first).canFormat)
        assertEquals(CardStatus.SAVED, prepare(first).known?.status)
        val again = run(first)
        assertEquals(BackupStatus.COMPLETE, again.status)
        assertTrue("reconnu par son contenu, pas recopié", again.copied.isEmpty())
        assertTrue(prepare(first).plan.nothingNew)
        assertFalse(balance(first).canFormat)
        assertEquals(CardStatus.SAVED, record(first).status)
    }

    @Test
    fun `carte archivee avec un dossier illisible, plus annoncee en deux copies`() {
        val card = FakeCard().apply { for (i in 1..4) put("DCIM/a$i.MP4", bytes(500 + i), shot) }
        send(card, run(card))
        card.put("PRIVATE/z.MP4", bytes(70), shot)
        card.unreadableFolders += "PRIVATE"
        assertTrue(prepare(card).plan.nothingNew)
        assertEquals(CardStatus.SAVED, prepare(card).known?.status)
    }

    @Test
    fun `fiche ancienne archivee, un fichier copie depuis n'est pas credite d'une copie dans Drive`() {
        val card = FakeCard().apply { for (i in 1..4) put("DCIM/a$i.MP4", bytes(500 + i), shot) }
        send(card, run(card))
        val archived = CardBook(ssd).load()!!.single()
        // L'ancienne version : nouveaux fichiers copiés, sauvegarde arrêtée, fiche restée « archivée ».
        card.put("DCIM/b.MP4", bytes(900), shot)
        card.put("DCIM/c.MP4", bytes(901), shot)
        val cancel = CancelSignal()
        card.beforeRead = { path, _ -> if (path == "DCIM/c.MP4") cancel.cancel() }
        assertEquals(listOf("b.MP4"), run(card, cancel).copied.map { it.name })
        card.beforeRead = { _, _ -> }
        card.files.remove("DCIM/c.MP4")
        CardBook(ssd).save(archived)
        forgetHashes()

        val report = run(card)
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals(4, report.onDrive?.size)
        assertEquals(1, balance(card).notOnDrive)
        assertFalse(balance(card).canFormat)
    }

    @Test
    fun `meme contenu deux fois sur la carte, le bilan arrive quand meme a deux copies`() {
        val card = FakeCard().apply {
            // Cartes AVCHD : BDMV/BACKUP répète des fichiers. Et une copie faite dans l'appareil, sous un autre nom.
            put("BDMV/INDEX.BDM", bytes(300), shot)
            put("BDMV/BACKUP/INDEX.BDM", bytes(300), shot)
            put("DCIM/a.MP4", bytes(700), shot)
            put("DCIM/copie de a.MP4", bytes(700), shot + 60_000)
        }
        val report = run(card)
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals("rien en double sur le SSD", 2, ssd.files.keys.count { it.startsWith("01") })
        assertEquals(CardState.ONE_COPY, balance(card).state)
        send(card, report)
        assertTrue(balance(card).toString(), balance(card).canFormat)
        assertTrue(prepare(card).plan.nothingNew)

        // La preuve ne vaut que pour ce fichier précis, et tant que sa copie est là.
        card.put("DCIM/copie de a.MP4", bytes(700, 8), shot + 120_000)
        assertEquals(1, balance(card).missing)
        card.put("DCIM/copie de a.MP4", bytes(700), shot + 60_000)
        assertTrue(balance(card).canFormat)
        ssd.files.remove("${target.path.joinToString("/")}/a.MP4")
        assertEquals(2, balance(card).missing)
    }

    @Test
    fun `meme contenu a deux endroits du SSD, ne justifie qu'un seul fichier de la carte`() {
        fun entry(path: String) = IndexEntry("a".repeat(64), 10, "X.DNG", shot, path, "x", "y", isoInstant(shot))
        val index = MediaIndex(listOf(entry("01/un/X.DNG"), entry("01/deux/X.DNG")))
        val plan = planImport(index, listOf(ImportCandidate("X.DNG", 10, shot, "100/X.DNG"), ImportCandidate("X.DNG", 10, shot + 1_000, "101/X.DNG")))
        // Lequel des deux est ce contenu ? Rien ne le dit : les deux sont relus.
        assertEquals(listOf(PlanDecision.HASH_THEN_DECIDE, PlanDecision.HASH_THEN_DECIDE), plan.files.map { it.decision })
    }

    private fun decisions(known: List<Pair<String, Long>>, files: List<Long>): List<PlanDecision> {
        val entries = known.map { (sha, at) -> IndexEntry(sha.repeat(64), 10, "X.DNG", shot + at, "01/$sha/X.DNG", "x", "y", isoInstant(shot)) }
        return planImport(MediaIndex(entries), files.mapIndexed { i, at -> ImportCandidate("X.DNG", 10, shot + at, "10$i/X.DNG") }).files.map { it.decision }
    }

    @Test
    fun `fichiers qui se ressemblent de proche en proche, aucun n'est ecarte au hasard`() {
        // Trois fichiers pour deux contenus connus : le premier ne ressemble pas au dernier, mais au deuxième.
        val plan = decisions(listOf("a" to 1_500L, "b" to 3_600L), listOf(0L, 2_000L, 3_600L))
        assertEquals(List(3) { PlanDecision.HASH_THEN_DECIDE }, plan)
    }

    @Test
    fun `deux fichiers pour un seul contenu possible, un troisieme mieux pourvu ne les innocente pas`() {
        val plan = decisions(listOf("a" to 0L, "b" to 3_000L, "c" to 3_100L), listOf(-1_000L, -500L, 1_500L))
        assertEquals(List(3) { PlanDecision.HASH_THEN_DECIDE }, plan)
    }

    @Test
    fun `fichiers qui se ressemblent, tous deja sauvegardes, rien n'est relu`() {
        val plan = decisions(listOf("a" to 0L, "b" to 1_500L, "c" to 3_000L), listOf(0L, 1_500L, 3_000L))
        assertEquals(List(3) { PlanDecision.SKIP_QUICK }, plan)
    }
}
