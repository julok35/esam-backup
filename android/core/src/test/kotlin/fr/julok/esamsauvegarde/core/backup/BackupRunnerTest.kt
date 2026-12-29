package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.copy.CopySettings
import fr.julok.esamsauvegarde.core.copy.FakeFolder
import fr.julok.esamsauvegarde.core.copy.TEMPORARY_SUFFIX
import fr.julok.esamsauvegarde.core.copy.ioError
import fr.julok.esamsauvegarde.core.index.INDEX_FILE_NAME
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.index.parseIndex
import fr.julok.esamsauvegarde.core.index.serializeIndex
import fr.julok.esamsauvegarde.core.index.storedPaths
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class BackupRunnerTest {
    @get:Rule
    val timeout: Timeout = Timeout(20, TimeUnit.SECONDS)

    private val block = 8192
    private val card = FakeCard()
    private val ssd = FakeStore()
    private val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone M30T")
    private var clock = 1_792_000_000_000
    private var operation = isoInstant(clock)
    private var cancel = CancelSignal()
    private val progress = mutableListOf<BackupProgress>()
    private var order = CopyOrder()

    /** Fichiers annoncés sur le SSD, un groupe par appel. */
    private val announced = mutableListOf<List<String>>()

    private val video = "DCIM/DJI_001/DJI_20261018140321_0012_W.MP4"
    private val zoom = "DCIM/DJI_001/DJI_20261018140321_0012_Z.MP4"
    private val notes = "DCIM/DJI_001/DJI_20261018140321_0012_W.SRT"

    @Before
    fun fillCard() {
        card.put(video, bytes(block * 6 + 5), 1_792_000_000_000)
        card.put(zoom, bytes(block * 4 + 9), 1_792_000_001_000)
        card.put(notes, bytes(300), 1_792_000_002_000)
    }

    private fun bytes(size: Int, seed: Int = size) = Random(seed).nextBytes(size)
    private fun sha(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    private fun name(path: String) = path.substringAfterLast('/')

    private val saved: Map<String, ByteArray> get() = ssd.folders[target.path]?.files.orEmpty()
    private val index: MediaIndex get() = parseIndex(ssd.system.getValue(INDEX_FILE_NAME))

    private fun prepare() = PreparedBackup.prepare(card, ssd, clock)

    private fun run(prepared: PreparedBackup = prepare()): BackupReport = BackupRunner(
        card, ssd, target, operation, cancel,
        object : BackupListener {
            override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
            override fun log(event: String, data: Map<String, Any?>) = Unit
            override fun onBackup(progress: BackupProgress) {
                this@BackupRunnerTest.progress += progress
            }
            override fun onSaved(entries: List<IndexEntry>) {
                // Annoncé seulement une fois en place sous son nom définitif.
                entries.flatMap(::storedPaths).forEach { assertTrue(it, name(it) in saved) }
                announced += entries.map { it.name }
            }
        },
        now = { clock }, settings = CopySettings(bufferSize = block, bufferCount = 3, freeSpaceMargin = 0), order = order,
    ).run(prepared)

    /** Nouvelle opération, plus tard. */
    private fun later() {
        clock += 3_600_000
        operation = isoInstant(clock)
    }

    private fun assertAllSaved() {
        for ((path, content) in card.files) assertArrayEquals(path, content.bytes, saved[name(path)])
        assertTrue(saved.keys.none { it.endsWith(TEMPORARY_SUFFIX) })
    }

    @Test
    fun `carte entiere copiee, verifiee et notee dans l'index en deux exemplaires`() {
        val before = card.files.mapValues { it.value.bytes.copyOf() }
        val report = run()
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals(3, report.copied.size)
        assertAllSaved()
        assertEquals(3, index.entries.size)
        assertEquals("01 - Secours/2026/2026-10-18 Dolly - Mont Granier/Drone M30T/${name(video)}", index.entries.first().path)
        assertEquals(ssd.system[INDEX_FILE_NAME], ssd.system["index-empreintes.copie.json"])
        assertEquals("Sauvegarde terminée. 3 fichiers copiés et vérifiés, 0 déjà sauvegardé, 0 échec.", report.message)
        before.forEach { (path, content) -> assertArrayEquals(content, card.files.getValue(path).bytes) }
        assertTrue(progress.last().text, progress.last().text.startsWith("100 % - 3 fichiers sur 3"))
        assertTrue(progress.zipWithNext().all { (a, b) -> a.workDone <= b.workDone })
        assertEquals(report.copied.map { it.name }, announced.flatten())
        assertEquals(listOf(CopyStage.COPYING, CopyStage.CHECKING, CopyStage.DONE), progress.filter { it.path == video }.map { it.stage }.distinct())
        assertEquals(card.files.keys, progress.map { it.path }.toSet())
    }

    @Test
    fun `meme carte relancee, rien de nouveau et aucun fichier relu`() {
        run()
        later()
        card.opened.clear()
        val prepared = prepare()
        assertTrue(prepared.plan.nothingNew)
        assertEquals("Drone M30T", prepared.known?.label)
        val report = run(prepared)
        assertEquals("Rien de nouveau : les 3 fichiers de cette carte sont déjà sur le SSD.", report.message)
        assertEquals(emptyList<String>(), card.opened)
        assertEquals(3, report.alreadySaved.size)
    }

    @Test
    fun `fichier efface du SSD, recopie malgre l'index`() {
        run()
        later()
        ssd.folders.getValue(target.path).files.remove(name(zoom))
        val report = run()
        assertEquals(listOf(name(zoom)), report.copied.map { it.name })
        assertAllSaved()
    }

    @Test
    fun `les fichiers choisis passent d'abord, puis tout le reste`() {
        order = CopyOrder(newestFirst = true, sensors = setOf(Sensor.ZOOM))
        val report = run()
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals(listOf(zoom, notes, video), card.opened)
        assertEquals(listOf(name(zoom), name(notes), name(video)).map(::listOf), announced)
        assertAllSaved()
    }

    @Test
    fun `chaque fichier est annonce des sa verification, ceux deja presents en premier`() {
        card.beforeRead = { path, position -> if (path == zoom && position >= block) card.plugged = false }
        run()
        assertEquals(listOf(listOf(name(video))), announced)
        assertEquals(2, progress.last().filesLeft)
        assertEquals(block * 4 + 9 + 300L, progress.last().bytesLeft)

        card.plugged = true
        card.beforeRead = { _, _ -> }
        announced.clear()
        run()
        assertEquals(listOf(name(video), name(zoom), name(notes)).map(::listOf), announced)
        assertEquals(0, progress.last().filesLeft)
        assertEquals(0, progress.last().bytesLeft)
    }

    @Test
    fun `une copie non prouvee ou en echec n'est jamais annoncee`() {
        ssd.configure = { it.deviceBytes = { null } }
        run()
        assertEquals(emptyList<List<String>>(), announced)
        ssd.folders.clear()
        ssd.configure = { it.alterOnDisk = { bytes -> bytes.copyOf().also { copy -> copy[0] = (copy[0] + 1).toByte() } } }
        run()
        assertEquals(emptyList<List<String>>(), announced)
    }

    @Test
    fun `carte debranchee puis rebranchee, reprise sans recopier et bilan complet`() {
        card.beforeRead = { path, position -> if (path == zoom && position >= block) card.plugged = false }
        val first = run()
        assertEquals(BackupStatus.CARD_LOST, first.status)
        assertEquals(listOf(name(video)), first.copied.map { it.name })
        assertEquals(setOf(name(video)), saved.keys)

        card.plugged = true
        card.beforeRead = { _, _ -> }
        card.opened.clear()
        clock += 60_000
        val second = run()
        assertEquals(BackupStatus.COMPLETE, second.status)
        assertEquals(listOf(zoom, notes), card.opened)
        // Le fichier copié avant la coupure compte dans la même opération.
        assertEquals(3, second.copied.size)
        assertEquals(0, second.alreadySaved.size)
        assertAllSaved()
    }

    @Test
    fun `SSD debranche avant l'ecriture de l'index, la copie terminee est reconnue`() {
        ssd.configure = { it.onCommit = { ssd.plugged = false } }
        val first = run()
        assertEquals(BackupStatus.SSD_LOST, first.status)
        assertNull(ssd.system[INDEX_FILE_NAME])

        ssd.plugged = true
        ssd.configure = { it.onCommit = {} }
        val second = run()
        assertEquals(BackupStatus.COMPLETE, second.status)
        assertEquals(3, second.saved.size)
        assertAllSaved()
        assertEquals(3, saved.size)
        assertEquals(3, index.entries.size)
    }

    @Test
    fun `copie incomplete d'une coupure effacee a la reprise, autres fichiers intacts`() {
        val folder = FakeFolder()
        folder.files["${name(video)}$TEMPORARY_SUFFIX"] = bytes(12)
        folder.files["Notes.txt"] = bytes(20)
        ssd.folders[target.path] = folder
        ssd.leftovers += target.path to "${name(video)}$TEMPORARY_SUFFIX"
        assertEquals(BackupStatus.COMPLETE, run().status)
        assertAllSaved()
        assertArrayEquals(bytes(20), saved["Notes.txt"])
    }

    @Test
    fun `meme nom et contenu different, suffixe sans ecraser`() {
        val existing = bytes(300, seed = 99)
        ssd.folders[target.path] = FakeFolder().apply { files[name(notes)] = existing }
        val report = run()
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertArrayEquals(existing, saved[name(notes)])
        assertArrayEquals(card.files.getValue(notes).bytes, saved["DJI_20261018140321_0012_W_2.SRT"])
    }

    @Test
    fun `meme contenu sous un autre nom, pas de seconde copie`() {
        run()
        later()
        card.put("DCIM/Copie.MP4", card.files.getValue(video).bytes, 1_792_100_000_000)
        val report = run()
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals(0, report.copied.size)
        assertEquals(4, report.alreadySaved.size)
        assertFalse("Copie.MP4" in saved)
    }

    @Test
    fun `video decoupee par l'appli web reconnue comme deja sauvegardee`() {
        val content = card.files.getValue(video).bytes
        ssd.folders[target.path] = FakeFolder().apply {
            files["${name(video)}.001"] = content.copyOf(block)
            files["${name(video)}.002"] = content.copyOfRange(block, content.size)
        }
        val entry = IndexEntry(
            sha(content), content.size.toLong(), name(video), 1_792_000_000_000, target.path.joinToString("/") + "/" + name(video),
            target.source, target.intervention, "2026-10-01T14:00:00.000Z", parts = 2,
        )
        ssd.system[INDEX_FILE_NAME] = serializeIndex(MediaIndex(listOf(entry)))
        val report = run()
        assertEquals(2, report.copied.size)
        assertEquals(1, report.alreadySaved.size)
        assertFalse(name(video) in saved)
    }

    @Test
    fun `date absente sur la carte, l'empreinte est controlee`() {
        card.files.values.forEach { it.mtime = null }
        run()
        later()
        card.opened.clear()
        card.files.getValue(notes).bytes = bytes(300, seed = 7)
        val report = run()
        assertEquals(listOf(name(notes)), report.copied.map { it.name })
        assertEquals(setOf(video, zoom, notes), card.opened.toSet())
        assertEquals(4, saved.size)
    }

    @Test
    fun `erreur de lecture passagere, reussie au second passage`() {
        var failures = 1
        card.beforeRead = { path, _ ->
            if (path == video && failures-- > 0) throw ioError(StorageSide.SOURCE)
        }
        assertEquals(BackupStatus.COMPLETE, run().status)
        assertAllSaved()
    }

    @Test
    fun `fichier illisible, sauvegarde incomplete et vol nomme`() {
        card.beforeRead = { path, _ ->
            if (path == zoom) throw ioError(StorageSide.SOURCE)
        }
        val report = run()
        assertEquals(BackupStatus.INCOMPLETE, report.status)
        assertEquals(listOf(name(zoom)), report.failed.map { it.name })
        assertEquals(listOf("Vol 0012 du 18/10/2026 à 14 h 03 : il manque ${name(zoom)}"), report.incompleteFlights)
        assertEquals("Sauvegarde incomplète. Gardez la carte. 2 fichiers copiés et vérifiés, 0 déjà sauvegardé, 1 échec.", report.message)
        assertNull(ssd.system["cartes.json"])
    }

    @Test
    fun `dossier illisible, jamais annonce termine`() {
        card.put("PRIVATE/X.MP4", bytes(50))
        card.unreadableFolders += "PRIVATE"
        val report = run()
        assertEquals(BackupStatus.INCOMPLETE, report.status)
        assertEquals(listOf("PRIVATE"), report.unreadable)
    }

    @Test
    fun `copie alteree sur le SSD, ecartee puis signalee`() {
        ssd.configure = { it.alterOnDisk = { bytes -> bytes.copyOf().also { copy -> copy[0] = (copy[0] + 1).toByte() } } }
        val report = run()
        assertEquals(BackupStatus.INCOMPLETE, report.status)
        assertEquals(3, report.failed.size)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `relecture non prouvee, pas notee dans l'index puis controlee sans recopier`() {
        ssd.configure = { it.deviceBytes = { null } }
        val first = run()
        assertEquals(BackupStatus.INCOMPLETE, first.status)
        assertEquals(3, first.unproven.size)
        assertNull(ssd.system[INDEX_FILE_NAME])
        ssd.configure = {}
        // Relancée sans débrancher : la relecture vient encore de la mémoire, rien n'est prouvé.
        ssd.rereadsDevice = false
        val again = run()
        assertEquals(BackupStatus.INCOMPLETE, again.status)
        assertEquals(3, again.unproven.size)
        assertNull(ssd.system[INDEX_FILE_NAME])
        assertEquals(3, saved.size)

        ssd.rereadsDevice = true
        val second = run()
        assertEquals(BackupStatus.COMPLETE, second.status)
        assertEquals(3, second.alreadySaved.size)
        assertEquals(3, saved.size)
    }

    @Test
    fun `SSD plein, arret avec le reste nomme`() {
        ssd.configure = { it.free = block * 5L }
        val report = run()
        assertEquals(BackupStatus.NO_SPACE, report.status)
        assertEquals(3, report.left.size)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `arret demande, les fichiers termines restent acquis`() {
        card.beforeRead = { path, _ -> if (path == zoom) cancel.cancel() }
        val report = run()
        assertEquals(BackupStatus.CANCELLED, report.status)
        assertEquals(1, report.copied.size)
        assertEquals(listOf(name(zoom), name(notes)), report.left)
        assertEquals(1, index.entries.size)
    }

    @Test
    fun `index abime, second exemplaire utilise, puis texte garde si les deux le sont`() {
        run()
        later()
        ssd.system[INDEX_FILE_NAME] = "{\"version\": 1, \"entr"
        assertTrue(prepare().plan.nothingNew)
        ssd.system["index-empreintes.copie.json"] = ""
        val prepared = prepare()
        assertNotNull(prepared.warning)
        assertTrue(ssd.system.keys.any { "abîmé" in it })
        assertEquals(BackupStatus.COMPLETE, run(prepared).status)
        assertEquals(3, saved.size)
    }

    @Test
    fun `fichiers techniques ignores, fichier vide copie`() {
        card.put("System Volume Information/x", bytes(5))
        card.put("DCIM/._DJI.MP4", bytes(5))
        card.put("DCIM/vide.txt", ByteArray(0))
        val report = run()
        assertEquals(BackupStatus.COMPLETE, report.status)
        assertEquals(4, report.copied.size)
        assertEquals(0, saved.getValue("vide.txt").size)
    }

    @Test
    fun `fiche de carte illisible, jamais remplacee`() {
        ssd.system["cartes.json"] = "autre chose"
        assertEquals(BackupStatus.COMPLETE, run().status)
        assertEquals("autre chose", ssd.system["cartes.json"])
    }

    @Test
    fun `dossier d'arrivee, intervention proche et casse deja presente`() {
        ssd.folders[listOf("01 - Secours", "2026", "2026-12-31 Rex - Allevard", "Drone")] = FakeFolder()
        val finder = TargetFinder(ssd)
        val nearby = finder.nearby(LocalDate.of(2027, 1, 2))
        assertEquals(listOf(ExistingIntervention("2026", "2026-12-31 Rex - Allevard")), nearby)
        assertEquals("Drone", finder.attach(nearby.single(), "drone").source)
        assertEquals("2026-12-31 Rex - Allevard", finder.create(LocalDate.of(2026, 12, 31), "rex", "allevard", "").intervention)
        assertEquals("2026-12-31 Sauvegarde intervention 1 - à renommer", finder.create(LocalDate.of(2026, 12, 31), "", "", "x").intervention)
    }
}
