// « Sauvegarde terminée », « Rien de nouveau » et « deux copies » : jamais annoncés à tort.
package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardAction
import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.card.transitionCard
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.copy.CopySettings
import fr.julok.esamsauvegarde.core.copy.ioError
import fr.julok.esamsauvegarde.core.index.INDEX_FILE_NAME
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.index.parseIndex
import fr.julok.esamsauvegarde.core.index.serializeIndex
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class BackupHonestyTest {
    @get:Rule
    val timeout: Timeout = Timeout(20, TimeUnit.SECONDS)

    private val block = 4096
    private val shot = 1_792_000_000_000
    private val card = FakeCard()
    private val ssd = SteppedStore()
    private val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone")
    private val folder = target.path.joinToString("/")
    private var clock = 1_792_100_000_000
    private var operation = isoInstant(clock)
    private var cancel = CancelSignal()

    private fun bytes(size: Int, seed: Int = size) = Random(seed).nextBytes(size)
    private fun prepare() = PreparedBackup.prepare(card, ssd, clock)

    private fun run(
        prepared: PreparedBackup = prepare(), store: BackupStore = ssd, to: BackupTarget = target, interruptions: Map<String, Int> = emptyMap(),
    ): BackupReport {
        clock += 1_000
        return BackupRunner(
            card, store, to, operation, cancel,
            object : BackupListener {
                override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
                override fun log(event: String, data: Map<String, Any?>) = Unit
            },
            now = { clock }, settings = CopySettings(bufferSize = block, bufferCount = 2, freeSpaceMargin = 0), interruptions = interruptions,
        ).run(prepared)
    }

    private fun later() {
        clock += 3_600_000
        operation = isoInstant(clock)
    }

    private fun media(vararg names: String) = names.forEachIndexed { i, name -> card.put("DCIM/$name", bytes(5_000 + i), shot + i * 10_000L) }

    @Test
    fun `fichier efface du SSD entre l'analyse et le demarrage, recopie`() {
        media("a.MP4", "b.MP4")
        run()
        later()
        val analysed = prepare()
        ssd.files.remove("$folder/a.MP4")
        val report = run(analysed)
        assertEquals(listOf("a.MP4"), report.copied.map { it.name })
        assertArrayEquals(bytes(5_000), ssd.files["$folder/a.MP4"])
    }

    @Test
    fun `autre SSD branche apres l'analyse, jamais Rien de nouveau`() {
        media("a.MP4", "b.MP4")
        run()
        later()
        val analysed = prepare()
        val other = SteppedStore()
        val report = run(analysed, other)
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals(2, report.copied.size)
        assertArrayEquals(bytes(5_000), other.files["$folder/a.MP4"])
        assertEquals(2, parseIndex(other.files.getValue("_systeme/$INDEX_FILE_NAME").decodeToString()).entries.size)
    }

    @Test
    fun `fichier deja sauvegarde qui disparait pendant la copie, bilan retombe`() {
        media("a.MP4")
        run()
        later()
        media("a.MP4", "b.MP4")
        ssd.before = { step, path -> if (step == "nommer" && "b.MP4" in path) ssd.files.remove("$folder/a.MP4") }
        val report = run()
        assertEquals(BackupStatus.INCOMPLETE, report.status)
        assertEquals(listOf("a.MP4"), report.failed.map { it.name })
        assertEquals(listOf("b.MP4"), report.saved.map { it.name })
    }

    @Test
    fun `controle final impossible, jamais termine`() {
        media("a.MP4")
        var committed = false
        ssd.before = { step, _ ->
            if (step == "nommer") committed = true
            if (committed && step == "lister") throw ioError(StorageSide.DESTINATION)
        }
        assertEquals(BackupStatus.INCOMPLETE, run().status)
    }

    @Test
    fun `arret pendant la lecture de la carte, jamais Rien de nouveau`() {
        media("a.MP4")
        run()
        later()
        card.put("PRIVATE/CLIP/z.MP4", bytes(900), shot)
        var listed = 0
        val partial = PreparedBackup.prepare(card, ssd, clock) { listed++ >= 2 }
        assertEquals(1, partial.scan.files.size)
        assertNotEquals(BackupStatus.COMPLETE, run(partial).status)
        cancel.cancel()
        assertEquals(BackupStatus.CANCELLED, run(partial).status)
    }

    @Test
    fun `deux fichiers de memes nom, taille et date, un seul sauvegarde`() {
        card.put("DCIM/100MEDIA/DJI_0001.DNG", bytes(6_000, 1), shot)
        run()
        later()
        card.put("DCIM/101MEDIA/DJI_0001.DNG", bytes(6_000, 2), shot + 1_000)
        val report = run()
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertArrayEquals(bytes(6_000, 2), ssd.files["$folder/DJI_0001_2.DNG"])
        // Ensuite, chacun retrouve sa propre copie : rien n'est relu.
        later()
        assertTrue(prepare().plan.nothingNew)
    }

    @Test
    fun `deux fichiers de memes nom, taille et date, seul le second sauvegarde, le premier est copie`() {
        // Numérotation repartie de zéro et horloge de l'appareil jamais réglée : tout se ressemble, sauf le contenu.
        card.put("DCIM/100MEDIA/DJI_0001.DNG", bytes(6_000, 1), shot)
        card.put("DCIM/101MEDIA/DJI_0001.DNG", bytes(6_000, 2), shot)
        card.beforeRead = { path, _ -> if ("100MEDIA" in path) throw ioError(StorageSide.SOURCE) }
        val first = run()
        assertEquals(BackupStatus.INCOMPLETE, first.status)
        assertEquals(listOf("DCIM/100MEDIA/DJI_0001.DNG"), first.failed.map { it.path })
        // Contact nettoyé, reprise : le premier fichier ne doit pas passer pour la copie du second.
        card.beforeRead = { _, _ -> }
        val report = run()
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertTrue("le premier fichier manque sur le SSD", ssd.files.values.any { it.contentEquals(bytes(6_000, 1)) })
        assertTrue(ssd.files.values.any { it.contentEquals(bytes(6_000, 2)) })
        later()
        assertTrue(prepare().plan.nothingNew)
    }

    @Test
    fun `carte archivee, nouveaux fichiers copies ailleurs puis arret, plus jamais archivee`() {
        media("a.MP4")
        run()
        val book = CardBook(ssd)
        book.save(transitionCard(book.load()!!.single(), CardAction.MarkArchived(isoInstant(clock), confirmed = true)))
        later()
        media("a.MP4", "b.MP4", "c.MP4")
        card.beforeRead = { path, _ -> if (path == "DCIM/c.MP4") cancel.cancel() }
        assertEquals(BackupStatus.CANCELLED, run().status)
        // Sinon, une sauvegarde suivante dans une autre intervention annoncerait deux copies de « b.MP4 ».
        assertEquals(CardStatus.SAVED, prepare().known?.status)
        assertTrue(prepare().known!!.pendingNewContent)

        card.beforeRead = { _, _ -> }
        cancel = CancelSignal()
        later()
        assertEquals(BackupStatus.COMPLETE, run(to = target.copy(intervention = "2026-10-19 Rex - Vif")).status)
        assertEquals(CardStatus.SAVED, prepare().known?.status)
    }

    @Test
    fun `coupure pendant l'ecriture du bon exemplaire de l'index, l'autre le remplace deja`() {
        val store = IndexStore(ssd)
        media("a.MP4")
        run()
        val good = parseIndex(ssd.files.getValue("_systeme/$INDEX_FILE_NAME").decodeToString())
        // Le second exemplaire a été coupé la fois d'avant : le premier est le seul bon.
        ssd.files["_systeme/index-empreintes.copie.json"] = "{\"vers".encodeToByteArray()
        assertEquals(good, store.load(clock).index)
        ssd.before = { step, _ -> if (step == "système vidé") ssd.killed = true }
        assertTrue(runCatching { IndexStore(ssd).save(good) }.isFailure)
        ssd.killed = false
        ssd.before = { _, _ -> }
        val loaded = IndexStore(ssd).load(clock)
        assertEquals(null, loaded.warning)
        assertEquals(good, loaded.index)
    }

    @Test
    fun `deux exemplaires differents, aucune copie connue n'est oubliee`() {
        media("a.MP4", "b.MP4")
        run()
        val full = parseIndex(ssd.files.getValue("_systeme/$INDEX_FILE_NAME").decodeToString())
        ssd.files["_systeme/$INDEX_FILE_NAME"] = serializeIndex(MediaIndex(full.entries.take(1))).encodeToByteArray()
        assertEquals(full.entries.toSet(), IndexStore(ssd).load(clock).index.entries.toSet())
        assertEquals(full.entries.toSet(), IndexStore(ssd).peek().entries.toSet())
        // Même emplacement, empreintes différentes : on ne sait pas laquelle est vraie, le fichier sera relu.
        val wrong = full.entries.first().copy(sha256 = "0".repeat(64))
        ssd.files["_systeme/$INDEX_FILE_NAME"] = serializeIndex(MediaIndex(listOf(wrong))).encodeToByteArray()
        assertEquals(listOf("b.MP4"), IndexStore(ssd).load(clock).index.entries.map { it.name })
    }

    @Test
    fun `index perdu, aucune copie en double meme sous un nom suffixe`() {
        ssd.files["$folder/a.MP4"] = bytes(12)
        media("a.MP4")
        run()
        assertTrue("$folder/a_2.MP4" in ssd.files)
        ssd.files.keys.removeAll { it.startsWith("_systeme") }
        later()
        val report = run()
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals(1, report.alreadySaved.size)
        assertEquals(setOf("$folder/a.MP4", "$folder/a_2.MP4"), ssd.files.keys.filter { it.startsWith("01") }.toSet())
    }

    @Test
    fun `fichier tronque sur le SSD, recopie a cote sans l'ecraser`() {
        media("a.MP4")
        run()
        later()
        ssd.files["$folder/a.MP4"] = bytes(5_000).copyOf(100)
        val report = run()
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertArrayEquals(bytes(5_000).copyOf(100), ssd.files["$folder/a.MP4"])
        assertArrayEquals(bytes(5_000), ssd.files["$folder/a_2.MP4"])
    }

    @Test
    fun `fichier vide sans date, copie une seule fois`() {
        card.put("DCIM/vide.txt", ByteArray(0), null)
        repeat(3) {
            assertEquals(BackupStatus.COMPLETE, run().status)
            later()
        }
        assertEquals(listOf("$folder/vide.txt"), ssd.files.keys.filter { it.startsWith("01") })
    }

    @Test
    fun `fichier du SSD illisible sous le meme nom, l'original est copie a cote`() {
        media("a.MP4")
        ssd.files["$folder/a.MP4"] = bytes(5_000, 9)
        ssd.before = { step, path -> if (step == "relire" && path == "$folder/a.MP4") throw ioError(StorageSide.DESTINATION) }
        assertEquals(BackupStatus.COMPLETE, run().status)
        assertArrayEquals(bytes(5_000), ssd.files["$folder/a_2.MP4"])
    }

    @Test
    fun `reste impossible a effacer, la sauvegarde se fait quand meme`() {
        media("a.MP4")
        ssd.noted += "$folder/vieux.MP4.esam-partiel"
        ssd.files["$folder/vieux.MP4.esam-partiel"] = bytes(9)
        ssd.before = { step, _ -> if (step == "effacer un reste") throw ioError(StorageSide.DESTINATION) }
        assertEquals(BackupStatus.COMPLETE, run().status)
        assertArrayEquals(bytes(5_000), ssd.files["$folder/a.MP4"])
    }

    @Test
    fun `ancien dossier du SSD illisible, la sauvegarde se fait quand meme`() {
        media("a.MP4")
        run()
        later()
        ssd.before = { step, path -> if (step == "lister" && path == folder) throw ioError(StorageSide.DESTINATION) }
        val elsewhere = target.copy(intervention = "2026-10-19 Rex - Vif")
        val report = run(to = elsewhere)
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals(1, report.copied.size)
    }

    @Test
    fun `ancien dossier du SSD illisible un instant, ses copies ne sont pas oubliees`() {
        media("a.MP4", "b.MP4")
        run()
        later()
        ssd.before = { step, path -> if (step == "lister" && path == folder) throw ioError(StorageSide.DESTINATION) }
        // Une autre carte, avec un fichier de la même taille.
        val first = card.files.toMap()
        card.files.clear()
        card.put("DCIM/z.MP4", bytes(5_000, 77), shot + 90_000)
        val elsewhere = target.copy(intervention = "2026-10-19 Rex - Vif")
        assertEquals(BackupStatus.COMPLETE, run(to = elsewhere).status)
        // Le dossier se lit de nouveau : la première carte est toujours sauvegardée, rien n'est à recopier.
        ssd.before = { _, _ -> }
        later()
        card.files.clear()
        card.files.putAll(first)
        assertTrue(prepare().plan.nothingNew)
        assertEquals(3, IndexStore(ssd).peek().entries.size)
    }

    @Test
    fun `dossier du SSD illisible, ses fichiers ne comptent pas comme sauvegardes`() {
        media("a.MP4", "b.MP4")
        run()
        later()
        ssd.before = { step, path -> if (step == "lister" && path == folder) throw ioError(StorageSide.DESTINATION) }
        assertEquals(CardState.INCOMPLETE, PreparedBackup.inspect(card, ssd, clock).balance.state)
        assertFalse(prepare().plan.nothingNew)
    }

    @Test
    fun `nom definitif donne mais non confirme, copie reconnue au second passage`() {
        media("a.MP4")
        var failures = 1
        ssd.before = { step, _ -> if (step == "après nommer" && failures-- > 0) throw ioError(StorageSide.DESTINATION) }
        val report = run()
        assertEquals(report.failed.joinToString { it.reason }, BackupStatus.COMPLETE, report.status)
        assertEquals(1, ssd.files.keys.count { it.startsWith("01") })
    }

    @Test
    fun `taille qui change sur la carte, rien d'enregistre sous le nom definitif`() {
        media("a.MP4", "b.MP4")
        val prepared = prepare()
        card.files.getValue("DCIM/a.MP4").bytes = bytes(9_000)
        val report = run(prepared)
        assertEquals(BackupStatus.INCOMPLETE, report.status)
        assertEquals(listOf("a.MP4"), report.failed.map { it.name })
        assertEquals(setOf("$folder/b.MP4"), ssd.files.keys.filter { it.startsWith("01") }.toSet())
    }

    @Test
    fun `fichier sans taille lisible, vol incomplet nomme`() {
        media("a.MP4")
        val broken = object : CardSource by card {
            override fun children(folderId: String) = card.children(folderId) +
                if (folderId == "DCIM") listOf(entry("DCIM/DJI_20261018140321_0012_T.MP4", -1)) else emptyList()
        }
        clock += 1
        val report = BackupRunner(
            broken, ssd, target, operation, cancel,
            object : BackupListener {
                override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
                override fun log(event: String, data: Map<String, Any?>) = Unit
            },
            now = { clock }, settings = CopySettings(bufferSize = block, bufferCount = 2, freeSpaceMargin = 0),
        ).run(PreparedBackup.prepare(broken, ssd, clock))
        assertEquals(BackupStatus.INCOMPLETE, report.status)
        assertEquals(listOf("Vol 0012 du 18/10/2026 à 14 h 03 : il manque DJI_20261018140321_0012_T.MP4"), report.incompleteFlights)
    }

    private fun entry(path: String, size: Long) =
        fr.julok.esamsauvegarde.core.queue.LocalEntry(path, path.substringAfterLast('/'), false, size, shot)

    @Test
    fun `carte entierement vide, jamais deux copies`() {
        assertEquals(0, CardSafety(complete = true, saved = 0, toSend = 0, sent = 0).copies)
        for (complete in listOf(true, false)) for (saved in 0..2) for (older in 0..2) for (toSend in 0..2) for (sent in 0..toSend) {
            val safety = CardSafety(complete, saved, older, toSend, sent)
            val proven = complete && saved > 0 && toSend > 0 && sent == toSend && older == 0
            assertEquals("$safety", proven, safety.copies == 2)
            assertEquals("$safety", !proven, "Ne pas formater" in safety.advice)
        }
    }

    @Test
    fun `aucune place, rien sous un nom definitif et arret signale`() {
        media("a.MP4", "b.MP4")
        ssd.before = { step, path -> if (step == "écrire" && "b.MP4" in path) throw ioError(StorageSide.DESTINATION, StorageProblem.NO_SPACE) }
        val report = run()
        assertEquals(BackupStatus.NO_SPACE, report.status)
        assertEquals(listOf("b.MP4"), report.left)
        assertEquals(setOf("$folder/a.MP4"), ssd.files.keys.filter { it.startsWith("01") }.toSet())
    }

    @Test
    fun `fichier qui fait decrocher la carte a chaque essai, les autres sont copies quand meme`() {
        media("a.MP4", "b.MP4", "c.MP4")
        card.beforeRead = { path, position -> if (path == "DCIM/a.MP4" && position > 0) card.plugged = false }
        val interruptions = HashMap<String, Int>()
        val reports = generateSequence {
            card.plugged = true
            run(interruptions = interruptions).also { report -> report.interruptedOn?.let { interruptions.merge(it, 1, Int::plus) } }
        }.take(4).toList()
        assertEquals(List(3) { BackupStatus.CARD_LOST } + BackupStatus.INCOMPLETE, reports.map { it.status })
        assertEquals("DCIM/a.MP4", reports.first().interruptedOn)
        // Dès la deuxième tentative, il passe en dernier.
        assertEquals(listOf("b.MP4", "c.MP4"), reports[1].saved.map { it.name })
        assertEquals(listOf("a.MP4"), reports.last().failed.map { it.name })
        assertEquals(null, reports.last().interruptedOn)
        assertEquals(setOf("$folder/b.MP4", "$folder/c.MP4"), ssd.files.keys.filter { it.startsWith("01") }.toSet())
    }

    @Test
    fun `analyse trop ancienne, carte a relire`() {
        media("a.MP4")
        val prepared = prepare()
        assertTrue(prepared.isFresh(clock + 60_000))
        assertEquals(false, prepared.isFresh(clock + 600_000))
        assertEquals("heure du téléphone reculée", false, prepared.isFresh(clock - 1))
    }
}
