// Défauts trouvés par les essais aléatoires (InvariantsTest), réduits chacun à l'histoire la plus courte.
package fr.julok.esamsauvegarde.core.invariants

import fr.julok.esamsauvegarde.core.backup.BackupListener
import fr.julok.esamsauvegarde.core.backup.BackupReport
import fr.julok.esamsauvegarde.core.backup.BackupRunner
import fr.julok.esamsauvegarde.core.backup.BackupStatus
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardBook
import fr.julok.esamsauvegarde.core.backup.CardState
import fr.julok.esamsauvegarde.core.backup.FakeCard
import fr.julok.esamsauvegarde.core.backup.Killed
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.backup.SteppedStore
import fr.julok.esamsauvegarde.core.backup.isoInstant
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.copy.CopySettings
import fr.julok.esamsauvegarde.core.metrics.Phase
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InvariantCasesTest {
    private val ssd = SteppedStore()
    private val shot = 1_792_000_000_000
    private var clock = 1_792_100_000_000
    private val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone M30T")
    private val folder = target.path.joinToString("/")

    private fun bytes(size: Int, seed: Int) = Random(seed).nextBytes(size)
    private fun prepare(card: FakeCard) = PreparedBackup.prepare(card, ssd, clock)
    private fun balance(card: FakeCard) = PreparedBackup.inspect(card, ssd, clock).balance
    private fun isSaved(bytes: ByteArray) = ssd.files.any { (path, content) -> path.startsWith("01") && content.contentEquals(bytes) }

    private fun run(card: FakeCard): BackupReport {
        clock += 3_600_000
        val listener = object : BackupListener {
            override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
            override fun log(event: String, data: Map<String, Any?>) = Unit
        }
        val settings = CopySettings(bufferSize = 4096, bufferCount = 2, freeSpaceMargin = 0)
        return BackupRunner(card, ssd, target, isoInstant(clock), CancelSignal(), listener, now = { clock }, settings = settings).run(prepare(card))
    }

    /** L'appli est tuée à la première opération [operation] sur un chemin qui contient [path]. */
    private fun runKilledAt(card: FakeCard, operation: String, path: String) {
        ssd.before = { op, at -> if (op == operation && path in at) ssd.killed = true }
        assertTrue(runCatching { run(card) }.exceptionOrNull() is Killed)
        ssd.killed = false
        ssd.before = { _, _ -> }
    }

    @Test
    fun `fichier d'une autre carte, memes nom et taille, date a une seconde pres, il est copie`() {
        run(FakeCard("CARTE-1").apply { put("DCIM/DJI_0001.DNG", bytes(6_000, 1), shot) })
        val second = FakeCard("CARTE-2").apply { put("DCIM/DJI_0001.DNG", bytes(6_000, 2), shot + 1_000) }
        assertEquals(CardState.NEVER_SAVED, balance(second).state)
        assertEquals(BackupStatus.COMPLETE, run(second).status)
        assertTrue("annoncé terminé sans être sur le SSD", isSaved(bytes(6_000, 2)))
    }

    @Test
    fun `fichier remplace sur la carte a une seconde pres, le nouveau est copie`() {
        val card = FakeCard().apply { put("DCIM/DJI_0001.DNG", bytes(6_000, 1), shot) }
        run(card)
        card.put("DCIM/DJI_0001.DNG", bytes(6_000, 2), shot + 1_000)
        assertEquals(1, balance(card).missing)
        assertEquals(BackupStatus.COMPLETE, run(card).status)
        assertTrue("annoncé terminé sans être sur le SSD", isSaved(bytes(6_000, 2)))
    }

    @Test
    fun `meme nom, meme taille et meme date dans un autre dossier, il est copie`() {
        // Horloge jamais réglée et numérotation repartie de zéro, après effacement du premier.
        val card = FakeCard().apply { put("DCIM/100MEDIA/DJI_0001.DNG", bytes(6_000, 1), shot) }
        run(card)
        card.files.clear()
        card.put("DCIM/101MEDIA/DJI_0001.DNG", bytes(6_000, 2), shot)
        assertEquals(1, balance(card).missing)
        assertEquals(BackupStatus.COMPLETE, run(card).status)
        assertTrue("annoncé terminé sans être sur le SSD", isSaved(bytes(6_000, 2)))
    }

    @Test
    fun `nom libere sur le SSD puis coupure avant l'index, le disparu ne passe pas pour sauvegarde`() {
        val first = FakeCard("CARTE-1").apply { put("DCIM/DJI_0001.DNG", bytes(6_000, 1), shot) }
        run(first)
        ssd.files.remove("$folder/DJI_0001.DNG")
        // Une autre carte apporte un fichier de même nom et de même taille, et l'appli meurt avant de noter l'index.
        val second = FakeCard("CARTE-2").apply { put("DCIM/DJI_0001.DNG", bytes(6_000, 2), shot + 60_000) }
        runKilledAt(second, "système", "index-empreintes")
        assertTrue(isSaved(bytes(6_000, 2)))

        assertEquals("ce fichier n'est plus nulle part sur le SSD", 1, balance(first).missing)
        assertEquals(BackupStatus.COMPLETE, run(first).status)
        assertTrue(isSaved(bytes(6_000, 1)))
        assertEquals(BackupStatus.COMPLETE, run(second).status)
        assertEquals("rien en double", 2, ssd.files.keys.count { it.startsWith("01") })
    }

    @Test
    fun `toute premiere fiche coupee a moitie, les cartes ne restent pas illisibles pour toujours`() {
        val card = FakeCard().apply { put("DCIM/a.MP4", bytes(500, 1), shot) }
        runKilledAt(card, "système à moitié", "cartes.json")
        assertFalse(CardBook(ssd).isUnreadable())
        val report = run(card)
        assertEquals(emptyList<String>(), report.warnings)
        val id = CardBook(ssd).load()!!.single().id
        assertTrue(CardBook(ssd).confirmOnDrive(id, report.saved.mapTo(HashSet()) { it.sha256 }, isoInstant(clock)))
        assertTrue(balance(card).canFormat)
    }

    @Test
    fun `index d'une version plus ancienne, tout est relu une fois et rien n'est recopie`() {
        val card = FakeCard().apply { for (i in 1..3) put("DCIM/a$i.MP4", bytes(500, i), shot + i) }
        run(card)
        for (path in ssd.files.keys.filter { "index-empreintes" in it }) {
            ssd.files[path] = ssd.files.getValue(path).decodeToString().replace(Regex(",\"cardPath\":\"[^\"]*\""), "").encodeToByteArray()
        }
        assertFalse(prepare(card).plan.nothingNew)
        card.opened.clear()
        val report = run(card)
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals(3, card.opened.size)
        assertTrue(report.copied.isEmpty())
        // Ensuite, plus rien n'est relu.
        card.opened.clear()
        assertTrue(prepare(card).plan.nothingNew)
        assertEquals(BackupStatus.COMPLETE, run(card).status)
        assertEquals(emptyList<String>(), card.opened)
    }

    /**
     * Limite connue et acceptée, écrite ici pour ne pas l'oublier : même carte, même chemin, même taille et même date à
     * la milliseconde, mais un autre contenu. Seule la relecture de toute la carte à chaque branchement le verrait.
     */
    @Test
    fun `limite connue, contenu change sans que ni le chemin, ni la taille, ni la date ne bougent`() {
        val card = FakeCard().apply { put("DCIM/DJI_0001.DNG", bytes(6_000, 1), shot) }
        run(card)
        card.put("DCIM/DJI_0001.DNG", bytes(6_000, 2), shot)
        assertTrue(prepare(card).plan.nothingNew)
    }
}
