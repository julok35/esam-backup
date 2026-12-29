package fr.julok.esamsauvegarde.core.presence

import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LevelsTest {
    @Test
    fun `carte ouverte dossier par dossier`() {
        val card = listOf("DCIM/DJI_001/b.MP4", "DCIM/DJI_001/a.MP4", "DCIM/c.JPG", "DCIM2/d.JPG", "e.txt")
            .map { ImportCandidate(it.substringAfterLast('/'), 1, 2, it) }
        val root = cardLevel(card, "")
        assertEquals(listOf("DCIM", "DCIM2"), root.folders.map { it.name })
        assertEquals(listOf("e.txt"), root.files.map { it.name })
        val dcim = cardLevel(card, root.folders.first().key)
        assertEquals(listOf("DJI_001"), dcim.folders.map { it.name })
        assertEquals(listOf("DCIM/c.JPG"), dcim.files.map { it.path })
        assertEquals(listOf("a.MP4", "b.MP4"), cardLevel(card, dcim.folders.single().key).files.map { it.name })
    }

    @Test
    fun `chemin depuis le dossier ESAM`() {
        assertEquals("01 - Secours/2026", pathInEsam(listOf("Esam", "01 - Secours", "2026"), rootIsEsam = false))
        assertEquals("", pathInEsam(listOf("ESAM"), rootIsEsam = false))
        assertEquals("01 - Secours", pathInEsam(listOf("01 - Secours"), rootIsEsam = true))
        assertNull(pathInEsam(emptyList(), rootIsEsam = false))
        assertNull(pathInEsam(listOf("Autres photos"), rootIsEsam = false))
    }

    @Test
    fun `SSD sans les fichiers techniques, video decoupee en une ligne`() {
        val entries = listOf(
            LocalEntry("1", "_systeme", true), LocalEntry("2", "01 - Secours", true), LocalEntry("3", ".Trash", true),
            LocalEntry("4", "v.MP4.001", false, 6, 10), LocalEntry("5", "v.MP4.002", false, 4, 12),
        )
        val level = ssdLevel(entries, "")
        assertEquals(listOf("01 - Secours"), level.folders.map { it.name })
        assertEquals(SeenFile(Place.SSD, "4", "v.MP4", 10, 12, "v.MP4.001", parts = 2), level.files.single())
        assertEquals("a/b/v.MP4.001", ssdLevel(entries, "a/b").files.single().path)
        assertNull(ssdLevel(entries, null).files.single().path)
        assertEquals(2, ssdLevel(entries, null).folders.size)
    }

    @Test
    fun `Drive range par dossier, sans les documents Google`() {
        fun item(id: String, parent: String, type: String = "video/mp4", size: Long? = 5) =
            DriveItem(id, id, type, null, null, size, "a".repeat(64), false, listOf(parent))
        val items = listOf(
            item("jour2", "annee", DriveClient.FOLDER_TYPE, null), item("a", "jour2"), item("b", "annee"),
            item("note", "annee", "application/vnd.google-apps.document", null),
        )
        val root = driveLevel(items, "annee")
        assertEquals(listOf("jour2"), root.folders.map { it.name })
        assertEquals(listOf("b"), root.files.map { it.name })
        assertEquals(listOf("a"), driveLevel(items, "jour2").files.map { it.name })
    }
}
