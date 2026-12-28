package fr.julok.esamsauvegarde

import android.content.Context
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.Leftover
import fr.julok.esamsauvegarde.backup.SdCard
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.core.backup.CardScan
import fr.julok.esamsauvegarde.core.backup.IndexStore
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.queue.FolderMode
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.send.SsdTree
import java.io.File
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
@Config(sdk = [34])
class SsdStoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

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
}
