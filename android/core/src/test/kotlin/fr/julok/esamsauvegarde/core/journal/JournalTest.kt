package fr.julok.esamsauvegarde.core.journal

import fr.julok.esamsauvegarde.core.metrics.DeviceState
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.PhaseStats
import fr.julok.esamsauvegarde.core.metrics.Sample
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.StringWriter
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JournalTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val elapsed = AtomicLong()
    private val time = OffsetDateTime.parse("2026-12-27T14:30:00+01:00")
    private val file by lazy { File(folder.root, "journaux/essai.jsonl") }

    private fun writer() = JournalWriter(file, elapsed::get, { time })

    private fun lines(): List<JournalLine> = buildList { JournalReader.forEachLine(file, ::add) }

    private fun sample(ms: Long, bytes: Long, speed: Double, phase: Phase = Phase.UPLOAD) =
        Sample(ms, phase, bytes, speed, DeviceState(1, "Wi-Fi", screenOn = false, charging = true, battery = 64))

    private fun JournalWriter.sample(sample: Sample) {
        elapsed.set(sample.elapsedMs)
        log(JournalEvents.SAMPLE, sampleData(sample, 0.8f))
    }

    @Test
    fun `une ligne par evenement, types conserves`() {
        writer().use {
            it.log("a", mapOf("n" to 3L, "ok" to true, "rien" to null, "nan" to Double.NaN, "texte" to "deux\nlignes"))
            it.log("b")
        }
        val raw = file.readLines()
        assertEquals(2, raw.size)
        assertEquals(
            """{"t":"2026-12-27T14:30:00.000+01:00","ms":0,"event":"a",""" +
                """"data":{"n":3,"ok":true,"rien":null,"nan":null,"texte":"deux\nlignes"}}""",
            raw[0],
        )
    }

    @Test
    fun `les secrets ne sont jamais ecrits, meme imbriques`() {
        writer().use {
            it.log(
                "erreur",
                mapOf(
                    "message" to "401 pour a@exemple.fr avec Bearer xyz.secret",
                    "folderId" to "court-secret",
                    "detail" to mapOf("cause" to listOf(IOException("content://secret/1"))),
                ),
            )
        }
        val text = file.readText()
        assertFalse(text, text.contains("secret"))
        assertFalse(text, text.contains("exemple"))
        assertEquals(1, lines().size)
    }

    @Test
    fun `lisible sans fermeture, derniere ligne coupee ignoree, puis reprise propre`() {
        writer().use {
            it.log(JournalEvents.START, mapOf("kind" to "UPLOAD", "title" to "Essai"))
            it.sample(sample(1000, 50, 50.0))
        }
        FileOutputStream(file, true).use { it.write("""{"t":"2026-12-27T14:30:02""".toByteArray()) }
        assertEquals(2, lines().size)
        assertNull("sans fin, l'essai n'est pas terminé", JournalReader.summarize(file).outcome)

        writer().use { it.log(JournalEvents.RESUME) }
        assertEquals(listOf("start", "sample", "resume"), lines().map { it.event })
    }

    @Test
    fun `chaque ligne est ecrite sans attendre la fermeture`() {
        val journal = writer()
        journal.log("a")
        val deadline = System.nanoTime() + 5_000_000_000
        while (file.length() == 0L && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals(1, lines().size)
        journal.close()
    }

    @Test
    fun `une erreur d'ecriture ne remonte pas, et les lignes perdues sont signalees`() {
        var broken = true
        val journal = JournalWriter(file, elapsed::get, { time }, open = {
            val real = FileOutputStream(it, true)
            object : OutputStream() {
                override fun write(b: Int) = real.write(b)
                override fun write(b: ByteArray) {
                    if (broken) {
                        broken = false
                        real.write(b, 0, 10)
                        throw IOException("plus de place")
                    }
                    real.write(b)
                }
                override fun close() = real.close()
            }
        })
        journal.log("perdue")
        journal.log("gardee")
        journal.close()
        journal.log("apres fermeture")
        journal.close()
        assertEquals(listOf("journal_lines_lost", "gardee"), lines().map { it.event })
    }

    @Test
    fun `dossier impossible a creer`() {
        val blocker = folder.newFile("bloque")
        JournalWriter(File(blocker, "essai.jsonl"), elapsed::get).use { it.log("a") }
    }

    @Test
    fun `plusieurs fils n'emmelent pas les lignes`() {
        writer().use { journal ->
            List(4) { thread { repeat(500) { journal.log("e", mapOf("i" to it)) } } }.forEach { it.join() }
        }
        assertEquals(2000, lines().size)
        assertEquals(2000, file.readLines().size)
    }

    @Test
    fun `bilan d'un essai termine, puis repris`() {
        val stats = PhaseStats(Phase.UPLOAD, 200, 200, 4000, 60.0)
        writer().use {
            it.log(JournalEvents.START, mapOf("kind" to "UPLOAD", "title" to "Essai"))
            it.sample(sample(1000, 50, 50.0))
            it.log(JournalEvents.END, mapOf("outcome" to "INTERRUPTED", "message" to "Coupure", "phases" to listOf(phaseStatsData(stats))))
        }
        val ended = JournalReader.summarize(file)
        assertEquals("INTERRUPTED", ended.outcome)
        assertEquals("Coupure", ended.message)
        assertEquals(listOf(stats), ended.phases)

        elapsed.set(100_000)
        writer().use {
            it.log(JournalEvents.RESUME)
            it.sample(sample(101_000, 260, 60.0))
        }
        val samples = ArrayList<Sample>()
        val resumed = JournalReader.summarize(file, samples::add)
        assertNull("un essai repris n'est plus terminé", resumed.outcome)
        assertEquals("Essai", resumed.title)
        assertEquals(PhaseStats(Phase.UPLOAD, 260, 260, 5000, 60.0), resumed.phases.single())
        assertEquals(listOf(1000L, 101_000L), samples.map { it.elapsedMs })
    }

    @Test
    fun `la mesure relue est identique`() {
        val original = sample(1000, 50, 50.0)
        writer().use { it.sample(original) }
        assertEquals(original, JournalReader.sampleOf(lines().single()))
    }

    @Test
    fun `resume CSV pour un tableur francais`() {
        writer().use {
            it.log(JournalEvents.START)
            it.sample(sample(1500, 1_234_500_000, 85_300_000.0, Phase.COPY))
            it.log("autre")
            elapsed.set(2500)
            it.log(JournalEvents.SAMPLE, sampleData(Sample(2500, Phase.WAITING, 0, 0.0, DeviceState())))
        }
        FileOutputStream(file, true).use { it.write("{\"t\"".toByteArray()) }
        val csv = StringWriter().also { JournalReader.exportCsv(file, it) }.toString()
        assertEquals(
            "\uFEFFDate et heure;Temps (s);Phase;Volume (Mo);Vitesse (Mo/s);État thermique;Réseau;Écran;Alimentation;Batterie (%)\r\n" +
                "2026-12-27 14:30:00;1,5;Copie;1234,5;85,30;Chauffe légère;Wi-Fi;Éteint;En charge;64\r\n" +
                "2026-12-27 14:30:00;2,5;Attente;0,0;0,00;Inconnu;Aucun;Inconnu;Inconnu;Inconnu\r\n",
            csv,
        )
        val json = StringWriter().also { JournalReader.exportJsonLines(file, it) }.toString()
        assertEquals(4, json.trimEnd().lines().size)
        assertTrue(json.endsWith("}\n"))
    }
}
