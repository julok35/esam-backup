// Bilan par carte : « deux copies » et « peut être formatée » seulement si chaque fichier le prouve.
package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.copy.CopySettings
import fr.julok.esamsauvegarde.core.metrics.Phase
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardBalanceTest {
    private val ssd = SteppedStore()
    private val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone")
    private var clock = 1_792_100_000_000

    private fun card(vararg names: String) = FakeCard().apply { add(*names) }

    private fun FakeCard.add(vararg names: String) =
        names.forEach { put("DCIM/$it", Random(it.hashCode()).nextBytes(500 + it.hashCode().mod(400)), 1_792_000_000_000) }

    private fun run(card: FakeCard, cancel: CancelSignal = CancelSignal()): BackupReport {
        clock += 3_600_000
        val listener = object : BackupListener {
            override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
            override fun log(event: String, data: Map<String, Any?>) = Unit
        }
        val settings = CopySettings(bufferSize = 4096, bufferCount = 2, freeSpaceMargin = 0)
        return BackupRunner(card, ssd, target, isoInstant(clock), cancel, listener, now = { clock }, settings = settings)
            .run(PreparedBackup.prepare(card, ssd, clock))
    }

    private fun balance(card: FakeCard) = PreparedBackup.inspect(card, ssd, clock).balance
    private fun record() = CardBook(ssd).load()!!.single()
    private fun send(report: BackupReport) = CardBook(ssd).confirmOnDrive(record().id, report.saved.mapTo(HashSet()) { it.sha256 }, isoInstant(clock))

    @Test
    fun `de jamais sauvegardee a deux copies, puis nouveau fichier`() {
        val card = card("a.MP4", "b.MP4", "c.MP4", "d.MP4")
        assertEquals(CardState.EMPTY, balance(FakeCard()).state)
        assertEquals(CardState.NEVER_SAVED, balance(card).state)
        val report = run(card)
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals(CardState.ONE_COPY to 4, balance(card).let { it.state to it.notOnDrive })

        // Un seul fichier manque à Drive : pas deux copies.
        CardBook(ssd).confirmOnDrive(record().id, report.saved.drop(1).mapTo(HashSet()) { it.sha256 }, isoInstant(clock))
        assertEquals(1, balance(card).copies)
        assertEquals(CardStatus.SAVED, record().status)
        send(report)
        assertTrue(balance(card).canFormat)
        assertEquals(CardStatus.ARCHIVED, record().status)

        // Carte débranchée : deux copies, mais jamais « peut être formatée ».
        val away = CardBalance.all(ssd).single()
        assertEquals(2, away.copies)
        assertFalse(away.canFormat)

        card.add("e.MP4")
        assertEquals(CardState.INCOMPLETE to 1, balance(card).let { it.state to it.missing })
        run(card)
        assertEquals(CardState.ONE_COPY to 1, balance(card).let { it.state to it.notOnDrive })
        assertEquals(1, CardBalance.all(ssd).single().copies)
    }

    @Test
    fun `fichier disparu du SSD, le bilan retombe meme carte absente`() {
        val card = card("a.MP4", "b.MP4")
        send(run(card))
        assertTrue(balance(card).canFormat)
        ssd.files.remove("${target.path.joinToString("/")}/a.MP4")
        assertEquals(CardState.INCOMPLETE, balance(card).state)
        assertEquals(CardState.INCOMPLETE to 1, CardBalance.all(ssd).single().let { it.state to it.missing })
    }

    @Test
    fun `sauvegarde arretee, l'envoi precedent qui se termine n'archive pas la carte`() {
        val card = card("a.MP4", "b.MP4", "c.MP4", "d.MP4")
        val first = run(card)
        card.add("e.MP4", "f.MP4")
        val cancel = CancelSignal()
        card.beforeRead = { path, _ -> if (path == "DCIM/f.MP4") cancel.cancel() }
        assertEquals(BackupStatus.CANCELLED, run(card, cancel).status)
        card.beforeRead = { _, _ -> }
        send(first)
        assertEquals(CardStatus.SAVED, record().status)
        assertEquals(CardState.INCOMPLETE, CardBalance.all(ssd).single().state)
        assertFalse(balance(card).canFormat)
        // Ce que Drive a confirmé pendant ce temps n'est pas perdu par la sauvegarde suivante.
        run(card)
        assertEquals(2, balance(card).notOnDrive)
    }

    @Test
    fun `fiches coupees pendant l'ecriture, le second exemplaire sert`() {
        val card = card("a.MP4", "b.MP4")
        send(run(card))
        val good = CardBook(ssd).load()
        ssd.files["_systeme/cartes.json"] = "{\"vers".encodeToByteArray()
        assertEquals(good, CardBook(ssd).load())
        assertTrue(balance(card).canFormat)
        // Coupure à la prochaine écriture : c'est l'exemplaire abîmé qui était en cours, le bon reste.
        ssd.before = { step, _ -> if (step == "système vidé") ssd.killed = true }
        assertTrue(runCatching { CardBook(ssd).save(good!!.single()) }.isFailure)
        ssd.killed = false
        ssd.before = { _, _ -> }
        assertEquals(good, CardBook(ssd).load())
        // Fiches d'une version plus récente : jamais remplacées par l'ancien exemplaire.
        ssd.files["_systeme/cartes.json"] = "{\"version\":2,\"cards\":[]}".encodeToByteArray()
        assertEquals(null, CardBook(ssd).load())
    }

    @Test
    fun `fiches abimees en deux exemplaires, jamais deux copies et c'est signale`() {
        val card = card("a.MP4", "b.MP4")
        send(run(card))
        assertEquals(null, PreparedBackup.prepare(card, ssd, clock).warning)
        for (name in listOf("cartes.json", "cartes.copie.json")) ssd.files["_systeme/$name"] = "{\"vers".encodeToByteArray()
        assertFalse("sans fiche lisible, rien n'est promis", balance(card).canFormat)
        val warning = PreparedBackup.prepare(card, ssd, clock).warning.orEmpty()
        assertTrue(warning, "fiches des cartes" in warning)
        val again = run(card)
        assertTrue(again.warnings.toString(), again.warnings.any { "fiches des cartes" in it })
        assertFalse(balance(card).canFormat)
    }

    @Test
    fun `toute premiere fiche coupee avant son second exemplaire, elle est refaite`() {
        val card = card("a.MP4")
        ssd.before = { step, path -> if (step == "système vidé" && path == "cartes.json") ssd.killed = true }
        assertTrue(runCatching { run(card) }.isFailure)
        ssd.killed = false
        ssd.before = { _, _ -> }
        send(run(card))
        assertTrue(balance(card).canFormat)
    }

    @Test
    fun `fiche d'une version plus ancienne, rien n'est promis`() {
        val card = card("a.MP4", "b.MP4")
        send(run(card))
        val text = ssd.files.getValue("_systeme/cartes.json").decodeToString()
        val old = text.replace(Regex(",\"contents\":\\[[^]]*]"), "").replace(Regex(",\"onDrive\":\\[[^]]*]"), "")
        assertTrue(old != text)
        for (name in listOf("cartes.json", "cartes.copie.json")) ssd.files["_systeme/$name"] = old.encodeToByteArray()
        assertEquals(1, balance(card).copies)
        assertEquals(0, CardBalance.all(ssd).single().copies)
        // « Archivée » valait deux copies de tout : la sauvegarde suivante reprend cette preuve.
        assertEquals(BackupStatus.COMPLETE, run(card).status)
        assertTrue(balance(card).canFormat)
    }

    @Test
    fun `consulter la carte n'ecrit rien sur le SSD`() {
        run(card("a.MP4"))
        ssd.files["_systeme/index-empreintes.json"] = "abîmé".encodeToByteArray()
        val before = ssd.files.mapValues { it.value.toList() }
        balance(card("a.MP4"))
        CardBalance.all(ssd)
        assertEquals(before, ssd.files.mapValues { it.value.toList() })
    }
}
