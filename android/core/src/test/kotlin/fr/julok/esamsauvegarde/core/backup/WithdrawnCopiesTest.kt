/* Copies mises à la corbeille de Drive : aucune fiche de carte, dans aucun exemplaire, ne doit plus les compter. */
package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardFingerprint
import fr.julok.esamsauvegarde.core.card.CardRecord
import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.copy.CopySettings
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.metrics.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WithdrawnCopiesTest {
    private var lost = emptySet<String>()
    private val store = FakeStore()
    private val ssd = object : BackupStore by store {
        override val withdrawn get() = lost
    }
    private val book = CardBook(ssd)
    private val names = listOf("cartes.json", "cartes.copie.json")

    private fun card(id: String, onDrive: Set<String>?, status: CardStatus = CardStatus.ARCHIVED, contents: Set<String>? = onDrive) = CardRecord(
        id, CardFingerprint(id, "SD", emptyList()), id, status, "2026-10-18T10:00:00.000Z", lastImportAt = "2026-10-18T10:00:00.000Z",
        contents = contents, onDrive = onDrive,
    )

    private fun cards() = CardBook(store).load()!!.associateBy { it.id }

    @Test
    fun `une copie retiree interdit de nouveau de formater`() {
        val safe = CardSafety(complete = true, saved = 84, toSend = 84, sent = 84)
        assertEquals(2, safe.copies)
        val after = safe.withdrawn(sent = true, older = false)
        assertEquals(1 to 83, after.copies to after.sent)
        assertTrue(after.advice.startsWith("Ne pas formater"))
        assertEquals(0, safe.copy(sent = 0).withdrawn(sent = true, older = false).sent)
        assertEquals(safe, safe.withdrawn(sent = false, older = false))
    }

    /** Avant : comptés d'après le téléphone seul. Maintenant, la fiche dit lesquels étaient sûrs, et chacun perdu s'ajoute. */
    @Test
    fun `les anciens fichiers retires comptent comme une seule copie`() {
        val safe = CardSafety(complete = true, saved = 3, toSend = 1, sent = 1)
        assertEquals(1 to 1, safe.withdrawn(sent = false, older = true).let { it.copies to it.older })
        assertEquals("jamais plus que la carte", 3, safe.copy(older = 3).withdrawn(sent = false, older = true).older)
    }

    @Test
    fun `retire de toutes les cartes et des deux exemplaires, les autres copies restent`() {
        for (card in listOf(card("un", setOf("a", "b")), card("deux", setOf("b", "c")), card("trois", setOf("c")))) book.save(card)
        lost = setOf("b")
        // Avant même l'écriture, et quel que soit l'exemplaire lu.
        assertEquals(setOf("a"), book.load()!!.first { it.id == "un" }.onDrive)
        assertTrue(book.withdraw(lost))
        for (name in names) assertFalse(name, store.system.getValue(name).substringAfter("onDrive").substringBefore("]").contains("\"b\""))
        assertEquals(mapOf("un" to setOf("a"), "deux" to setOf("c"), "trois" to setOf("c")), cards().mapValues { it.value.onDrive })
        assertEquals(mapOf("un" to CardStatus.SAVED, "deux" to CardStatus.SAVED, "trois" to CardStatus.ARCHIVED), cards().mapValues { it.value.status })
        // Une fiche lue avant, ou un envoi confirmé avant, ne ramène pas la copie.
        book.save(card("un", setOf("a", "b")))
        assertTrue(book.confirmOnDrive("un", setOf("b"), "2026-10-19T10:00:00.000Z"))
        assertEquals(setOf("a") to CardStatus.SAVED, cards().getValue("un").let { it.onDrive to it.status })
        lost = emptySet()
        assertTrue(book.confirmOnDrive("un", setOf("b"), "2026-10-19T10:00:00.000Z"))
        assertEquals(CardStatus.ARCHIVED, cards().getValue("un").status)
    }

    /** Reconnu par son chemin, ou relu parce qu'il a changé de dossier : dans les deux cas, une seule copie. */
    @Test
    fun `carte rebranchee apres la corbeille, une copie jusqu'au nouvel envoi verifie`() {
        for (reread in listOf(false, true)) {
            lost = emptySet()
            val stepped = SteppedStore()
            val disk = object : BackupStore by stepped {
                override val withdrawn get() = lost
            }
            val shot = 1_792_000_000_000
            var clock = 1_792_100_000_000
            val card = FakeCard().apply { for (i in 1..4) put("DCIM/a$i.MP4", ByteArray(500 + i) { it.toByte() }, shot) }
            val listener = object : BackupListener {
                override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
                override fun log(event: String, data: Map<String, Any?>) = Unit
            }
            fun run(): BackupReport {
                clock += 3_600_000
                val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone")
                val settings = CopySettings(bufferSize = 4096, bufferCount = 2, freeSpaceMargin = 0)
                return BackupRunner(card, disk, target, isoInstant(clock), CancelSignal(), listener, now = { clock }, settings = settings)
                    .run(PreparedBackup.prepare(card, disk, clock))
            }
            fun balance() = PreparedBackup.inspect(card, disk, clock).balance
            fun confirm(hashes: Set<String>) = CardBook(disk).load()!!.single().let { assertTrue(CardBook(disk).confirmOnDrive(it.id, hashes, isoInstant(clock))) }

            val first = run()
            confirm(first.saved.mapTo(HashSet()) { it.sha256 })
            assertTrue(balance().canFormat)

            val gone = first.saved.single { it.name == "a4.MP4" }.sha256
            lost = setOf(gone)
            assertTrue(CardBook(disk).withdraw(lost))
            if (reread) card.put("DCIM/COPIE/a4.MP4", ByteArray(504) { it.toByte() }, shot).also { card.files.remove("DCIM/a4.MP4") }
            assertFalse(balance().canFormat)
            val again = run()
            assertEquals(BackupStatus.COMPLETE to 0, again.status to again.copied.size)
            assertFalse("relu : $reread", gone in again.onDrive.orEmpty())
            assertEquals("relu : $reread", CardState.ONE_COPY to 1, balance().let { it.state to it.notOnDrive })
            assertFalse(balance().canFormat)
            // Un envoi confirmé avant la corbeille n'y change rien ; le nouvel envoi vérifié, si.
            confirm(setOf(gone))
            assertFalse(balance().canFormat)
            lost = emptySet()
            assertFalse(balance().canFormat)
            confirm(setOf(gone))
            assertTrue("relu : $reread", balance().canFormat)
        }
    }

    @Test
    fun `toute premiere fiche coupee a l'ecriture, rien a corriger`() {
        store.system[names[0]] = """{"version":1,"cards":[{"id":"u"""
        assertTrue(book.withdraw(setOf("b")))
        assertEquals(emptyList<CardRecord>(), book.load())
    }

    @Test
    fun `second exemplaire reste ancien, il est corrige aussi`() {
        book.save(card("un", setOf("a", "b")))
        val old = store.system.getValue(names[1])
        assertTrue(book.withdraw(setOf("b")))
        store.system[names[1]] = old
        assertTrue(book.withdraw(setOf("b")))
        assertEquals(store.system[names[0]], store.system[names[1]])
    }

    @Test
    fun `fiches illisibles ou d'une version plus recente, refus sans rien ecrire`() {
        assertTrue("aucune fiche, rien à corriger", book.withdraw(setOf("b")))
        for (text in listOf("abîmé", """{"version":2,"cards":[]}""")) {
            for (name in names) store.system[name] = text
            assertFalse(book.withdraw(setOf("b")))
            assertEquals(listOf(text, text), names.map(store.system::get))
        }
    }

    @Test
    fun `fiche ancienne archivee sans liste d'envois, elle ne vaut plus preuve`() {
        fun entry(sha: String, cardId: String) = IndexEntry(sha, 1, "$sha.MP4", 0, "x/$sha.MP4", "s", "i", "2026-10-18T09:00:00.000Z", cardId)
        val (kept, gone) = "a".repeat(64) to "b".repeat(64)
        IndexStore(ssd).save(MediaIndex(listOf(entry(kept, "un"), entry(gone, "deux"))))
        for (id in listOf("un", "deux", "inconnue")) book.save(card(id, null))
        assertTrue(book.withdraw(setOf(gone)))
        assertEquals(
            mapOf("un" to CardStatus.ARCHIVED, "deux" to CardStatus.SAVED, "inconnue" to CardStatus.SAVED), cards().mapValues { it.value.status },
        )
    }
}
