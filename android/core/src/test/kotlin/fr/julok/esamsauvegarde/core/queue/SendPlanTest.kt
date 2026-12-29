package fr.julok.esamsauvegarde.core.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SendPlanTest {
    private val tree = mutableMapOf<String, List<LocalEntry>>()
    private fun folder(name: String, vararg children: LocalEntry): LocalEntry {
        tree["d:$name"] = children.toList()
        return LocalEntry("d:$name", name, isFolder = true)
    }

    private fun file(name: String, size: Long = 10) = LocalEntry("f:$name", name, false, size, 1_000, "video/mp4")
    private fun plan(vararg chosen: LocalEntry, mode: FolderMode = FolderMode.KEEP_FOLDER) =
        SendPlan.build(chosen.toList(), mode, { tree.getValue(it) })

    @Test
    fun `dossier complet avec ses sous-dossiers`() {
        val rescue = folder(
            "2026-10-18 Dolly", folder("Drone M30T", file("B.MP4", 5), file("A.MP4", 7)), folder("Kévin", file("C.JPG", 3)),
        )
        val plan = plan(rescue)
        assertEquals("2026-10-18 Dolly", plan.title)
        assertEquals(15L, plan.bytes)
        assertEquals(
            listOf("2026-10-18 Dolly/Drone M30T/A.MP4", "2026-10-18 Dolly/Drone M30T/B.MP4", "2026-10-18 Dolly/Kévin/C.JPG"),
            plan.files.map { (it.path + it.name).joinToString("/") },
        )
    }

    @Test
    fun `contenu seul sans le dossier choisi`() {
        val plan = plan(folder("Dolly", folder("Drone", file("A.MP4"))), mode = FolderMode.CONTENTS_ONLY)
        assertEquals(listOf(listOf("Drone")), plan.files.map { it.path })
    }

    @Test
    fun `fichiers techniques, copies incompletes et dossiers vides ecartes`() {
        val plan = plan(
            folder(
                "Dolly", folder("Vide"), folder(".Trashes", file("X.MP4")), file("._A.MP4"), file("Thumbs.db"),
                file("A.MP4.esam-partiel"), file("B.MP4"),
            ),
        )
        assertEquals(listOf("B.MP4"), plan.files.map { it.name })
        assertEquals(listOf("A.MP4.esam-partiel"), plan.incomplete)
        assertEquals(1, plan.emptyFolders)
    }

    @Test
    fun `video decoupee reunie en un seul fichier`() {
        val plan = plan(folder("Dolly", file("A.MP4.002", 256), file("A.MP4.003", 12), file("A.MP4.001", 256)))
        val video = plan.files.single()
        assertEquals("A.MP4", video.name)
        assertEquals(524L, video.size)
        assertEquals(listOf("f:A.MP4.001", "f:A.MP4.002", "f:A.MP4.003"), video.parts.map { it.uri })
    }

    @Test
    fun `morceau manquant signale et jamais envoye`() {
        val plan = plan(folder("Dolly", file("A.MP4.001", 256), file("A.MP4.003", 12), file("B.MP4")))
        assertEquals(listOf("B.MP4"), plan.files.map { it.name })
        assertEquals(listOf("A.MP4"), plan.broken)
    }

    @Test
    fun `dernier morceau manquant reconnu grace a l'index`() {
        val dolly = folder("Dolly", file("A.MP4.001", 256), file("A.MP4.002", 256))
        val build = { parts: Int ->
            SendPlan.build(listOf(dolly), FolderMode.KEEP_FOLDER, { tree.getValue(it) }, known = { KnownFile("abc", parts) })
        }
        assertEquals(listOf("A.MP4"), build(3).broken)
        assertEquals("abc", build(2).files.single().sha256)
    }

    @Test
    fun `un numero sans extension avant lui n'est pas un morceau`() {
        val groups = SplitFiles.group(listOf(file("rapport.001"), file("A.MP4"), file("A.MP4.001")))
        assertEquals(listOf("A.MP4", "A.MP4.001", "rapport.001"), groups.map { it.name })
        assertTrue(groups.all { it.isComplete })
    }

    @Test
    fun `fichiers decoches retires du plan`() {
        val plan = plan(file("A.MP4"), file("B.MP4"))
        assertEquals("2 fichiers", plan.title)
        assertEquals(listOf("B.MP4"), plan.without(setOf("f:A.MP4")).files.map { it.name })
        assertNull(plan.files.first().sha256)
        assertFalse(plan.toString().isEmpty())
    }
}
