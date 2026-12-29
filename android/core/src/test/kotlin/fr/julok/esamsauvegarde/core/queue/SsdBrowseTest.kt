package fr.julok.esamsauvegarde.core.queue

import org.junit.Assert.assertEquals
import org.junit.Test

class SsdBrowseTest {
    private fun folder(id: String, name: String) = LocalEntry(id, name, isFolder = true)

    private fun tree(vararg folders: Pair<String, List<LocalEntry>>) = LocalFolders { folders.toMap()[it].orEmpty() }

    @Test
    fun `ouvre l'annee la plus recente`() {
        val ssd = tree(
            "r" to listOf(folder("x", "Autre"), folder("e", "ESAM")),
            "e" to listOf(folder("s", "_systeme"), folder("i", "01 - Secours")),
            "i" to listOf(folder("5", "2025"), folder("6", "2026"), folder("z", "vieux")),
        )
        assertEquals(listOf("ESAM", "01 - Secours", "2026"), interventionsPath("r", ssd).map { it.name })
    }

    @Test
    fun `la racine peut etre le dossier ESAM`() {
        val ssd = tree("r" to listOf(folder("i", "01 - Secours")), "i" to listOf(folder("6", "2026")))
        assertEquals(listOf("01 - Secours", "2026"), interventionsPath("r", ssd).map { it.name })
    }

    @Test
    fun `SSD pas encore range`() {
        assertEquals(emptyList<LocalEntry>(), interventionsPath("r", tree("r" to listOf(folder("d", "DCIM")))))
        val empty = tree("r" to listOf(folder("e", "ESAM")), "e" to listOf(folder("i", "01 - Secours")))
        assertEquals(listOf("ESAM", "01 - Secours"), interventionsPath("r", empty).map { it.name })
    }

    @Test
    fun `interventions recentes d'abord, puis dossiers, puis fichiers`() {
        val entries = listOf(
            LocalEntry("f", "a.MP4", isFolder = false), folder("d", "Divers"), folder("1", "2026-01-03 Rex - Chamrousse"),
            folder("2", "2026-10-18 Dolly et Max - Mont Granier"), LocalEntry("h", ".cache", isFolder = false),
        )
        assertEquals(listOf("2", "1", "d", "f"), browseOrder(entries).map { it.id })
    }
}
