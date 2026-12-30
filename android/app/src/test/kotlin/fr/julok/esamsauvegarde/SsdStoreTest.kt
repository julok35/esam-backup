package fr.julok.esamsauvegarde

import android.content.Context
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.Leftover
import fr.julok.esamsauvegarde.backup.SdCard
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.core.backup.BackupListener
import fr.julok.esamsauvegarde.core.backup.BackupReport
import fr.julok.esamsauvegarde.core.backup.BackupRunner
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardScan
import fr.julok.esamsauvegarde.core.backup.IndexStore
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.backup.isoInstant
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.queue.FolderMode
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.send.SsdTree
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Accès à la carte et au SSD à travers les dossiers d'Android, sans la copie elle-même. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [ShadowFileCalls::class])
class SsdStoreTest {
    @get:Rule(order = 0)
    val temporary = TemporaryFolder()

    @get:Rule(order = 1)
    val fresh = FreshApp()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var disk: File
    private lateinit var ssd: SsdStore
    private val folder = listOf("01 - Secours", "2026", "2026-10-18 Dolly - Mont Granier", "Drone")

    @Before
    fun plug() {
        FakeDocuments.install()
        disk = temporary.newFolder("ssd")
        File(disk, "Autres photos").mkdir()
        File(disk, "Autres photos/a.txt").writeText("intact")
        FakeDocuments.volumes["SSD1-0001"] = disk
        ssd = SsdStore(context, FakeDocuments.tree("SSD1-0001"))
    }

    private fun esam(vararg path: String) = File(disk, (listOf("ESAM") + path).joinToString("/"))

    @Test
    fun `dossiers crees, index ecrit deux fois et relu`() {
        assertEquals(emptyList<Any>(), ssd.list(folder))
        assertNull(ssd.readSystem("index-empreintes.json"))
        ssd.folder(folder)
        assertTrue(esam(*folder.toTypedArray()).isDirectory)
        val index = MediaIndex(
            listOf(IndexEntry("a".repeat(64), 3, "x.MP4", 1, folder.joinToString("/") + "/x.MP4", "Drone", folder[2], "2026-10-18T10:00:00.000Z")),
        )
        IndexStore(ssd).save(MediaIndex())
        IndexStore(ssd).save(index)
        assertEquals(index, IndexStore(ssd).load(0).index)
        assertEquals(setOf("index-empreintes.json", "index-empreintes.copie.json"), esam("_systeme").list()?.toSet())
        assertEquals("intact", File(disk, "Autres photos/a.txt").readText())

        // L'envoi manuel retrouve l'empreinte sans relire le fichier.
        esam(*folder.toTypedArray(), "x.MP4").writeText("abc")
        val tree = SsdTree(context.contentResolver, FakeDocuments.tree("SSD1-0001"))
        val chosen = tree.children(tree.rootId).filter { it.name == "ESAM" }
        val plan = SendPlan.build(chosen, FolderMode.KEEP_FOLDER, tree, known = ssd.knownFiles())
        assertEquals("a".repeat(64), plan.files.single { it.name == "x.MP4" }.sha256)
    }

    @Test
    fun `copie incomplete notee, effacee seule`() {
        val created = ssd.folder(folder).createFile("DJI.MP4")
        val partial = esam(*folder.toTypedArray(), created.temporaryName)
        assertTrue(partial.exists())
        val stranger = esam(*folder.toTypedArray(), "Autre.MP4.esam-partiel").apply { writeText("pas à moi") }
        // Une deuxième copie du même fichier ne touche pas au reste de la première.
        assertEquals("DJI.MP4.2.esam-partiel", ssd.folder(folder).createFile("DJI.MP4").temporaryName)
        assertEquals(2, BackupMemory(context).leftovers.size)

        SsdStore(context, FakeDocuments.tree("SSD1-0001")).cleanLeftovers()
        assertFalse(partial.exists())
        assertTrue(stranger.exists())
        assertEquals(emptyList<Leftover>(), BackupMemory(context).leftovers)
    }

    @Test
    fun `nom deja pris refuse, casse ignoree`() {
        esam(*folder.toTypedArray()).mkdirs()
        esam(*folder.toTypedArray(), "dji.mp4").writeText("existant")
        val error = assertThrows(StorageException::class.java) { ssd.folder(folder).createFile("DJI.MP4") }
        assertEquals(StorageProblem.NAME_TAKEN, error.problem)
        assertEquals(listOf("dji.mp4"), esam(*folder.toTypedArray()).list()?.toList())
    }

    @Test
    fun `SSD retire, jamais pris pour un SSD vide`() {
        assertTrue(ssd.isReachable())
        FakeDocuments.unplugged += "SSD1-0001"
        assertFalse(ssd.isReachable())
        assertEquals(StorageProblem.DISCONNECTED, assertThrows(StorageException::class.java) { ssd.list(folder) }.problem)
        assertThrows(StorageException::class.java) { ssd.readSystem("index-empreintes.json") }
    }

    @Test
    fun `fichier tout juste copie retrouve a la meme adresse que par son dossier`() {
        val file = ssd.folder(folder).createFile("DJI.MP4")
        file.commit()
        fun entry(name: String, parts: Int? = null) = IndexEntry(
            "a".repeat(64), 0, name, 1, folder.joinToString("/") + "/" + name, "Drone", folder[2], "2026-10-18T10:00:00.000Z", parts = parts,
        )
        esam(*folder.toTypedArray(), "web.MP4.001").writeText("a")
        esam(*folder.toTypedArray(), "web.MP4.002").writeText("b")
        val direct = ssd.stored(listOf(entry("DJI.MP4"))).single()
        val others = SsdStore(context, FakeDocuments.tree("SSD1-0001")).stored(
            listOf(entry("DJI.MP4"), entry("web.MP4", parts = 2), entry("web.MP4", parts = 3), entry("absent.MP4")),
        )
        assertEquals("DJI.MP4", direct?.single()?.name)
        assertEquals(listOf(direct?.map { it.id }, listOf("web.MP4.001", "web.MP4.002")), listOf(others[0]?.map { it.id }, others[1]?.map { it.name }))
        assertNull(others[2])
        assertNull(others[3])
    }

    @Test
    fun `carte parcourue en entier, retrait signale`() {
        val sd = temporary.newFolder("carte")
        File(sd, "DCIM/DJI_001").mkdirs()
        File(sd, "DCIM/DJI_001/a.MP4").writeText("video")
        File(sd, "DCIM/b.SRT").writeText("x")
        FakeDocuments.volumes["1234-ABCD"] = sd
        val card = SdCard(context, FakeDocuments.tree("1234-ABCD"))
        val scan = CardScan.of(card)
        assertEquals(setOf("DCIM/DJI_001/a.MP4", "DCIM/b.SRT"), scan.files.map { it.candidate.relativePath }.toSet())
        assertEquals(6, scan.bytes)
        FakeDocuments.unplugged += "1234-ABCD"
        assertFalse(card.isReachable())
        assertThrows(StorageException::class.java) { CardScan.of(card) }
    }

    @Test
    fun `sauvegarde complete, de la carte au SSD`() {
        val sd = temporary.newFolder("carte")
        val contents = mapOf("DJI_0001_W.MP4" to 3_000_000, "DJI_0001_T.MP4" to 1_234_567, "DJI_0002_V.JPG" to 1)
        File(sd, "DCIM/DJI_001").mkdirs()
        contents.forEach { (name, size) -> File(sd, "DCIM/DJI_001/$name").writeBytes(Random(size).nextBytes(size)) }
        val before = sd.walk().map { Triple(it.path, it.length(), it.lastModified()) }.toList()
        FakeDocuments.volumes["1234-ABCD"] = sd
        val card = SdCard(context, FakeDocuments.tree("1234-ABCD"))
        val target = BackupTarget("2026", folder[2], "Drone")

        val listener = object : BackupListener {
            override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
            override fun log(event: String, data: Map<String, Any?>) = Unit
        }

        fun backup(): BackupReport {
            val prepared = PreparedBackup.prepare(card, ssd, System.currentTimeMillis())
            return BackupRunner(card, ssd, target, isoInstant(System.currentTimeMillis()), CancelSignal(), listener).run(prepared)
        }
        val first = backup()
        assertEquals(first.message, emptyList<String>(), first.failed.map { "${it.name} : ${it.reason}" })
        assertEquals(3, first.copied.size + first.unproven.size)
        val copied = esam(*folder.toTypedArray())
        assertEquals(contents.keys, copied.list()?.toSet())
        for (name in contents.keys) {
            assertArrayEquals(name, File(sd, "DCIM/DJI_001/$name").readBytes(), File(copied, name).readBytes())
        }
        assertEquals("carte intacte", before, sd.walk().map { Triple(it.path, it.length(), it.lastModified()) }.toList())
        assertEquals(emptyList<Leftover>(), BackupMemory(context).leftovers)

        // Relancée : aucun doublon, et toujours pas « vérifié » sans preuve que le SSD a été relu.
        val second = backup()
        assertEquals(second.message, 3, second.unproven.size)
        assertEquals(contents.keys, copied.list()?.toSet())
    }
}
