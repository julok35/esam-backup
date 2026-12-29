package fr.julok.esamsauvegarde.core.index

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mêmes cas que tests/core/media-index.test.ts de l'appli web. */
class MediaIndexTest {
    private val index = indexOf(entry(), entry(sha256 = SHA_B, name = "DJI_0002.MP4", size = 5_000_000, path = "x/DJI_0002.MP4"))

    @Test
    fun `ajout sans modifier l'index recu`() {
        val empty = MediaIndex()
        val next = addEntry(empty, entry())
        assertEquals(0, empty.entries.size)
        assertEquals(1, next.entries.size)
    }

    @Test
    fun `meme empreinte au meme endroit ajoutee une seule fois`() {
        val once = addEntry(MediaIndex(), entry())
        assertSame(once, addEntry(once, entry()))
        assertSame(once, addEntry(once, entry(sha256 = SHA_A.uppercase())))
        assertSame(once, addEntry(once, entry(path = entry().path.uppercase())))
        assertEquals(2, addEntry(once, entry(path = "ailleurs/DJI_0001.JPG")).entries.size)
    }

    @Test
    fun `entree invalide refusee`() {
        val invalid = listOf(
            entry(sha256 = "xyz"), entry(size = -1), entry(size = MAX_SAFE_INTEGER + 1), entry(name = ""), entry(path = ""),
            entry(importedAt = "hier"), entry(parts = 0),
        )
        for (bad in invalid) {
            val error = assertThrows(IndexException::class.java) { addEntry(MediaIndex(), bad) }
            assertEquals(IndexProblem.INVALID_ENTRY, error.problem)
        }
    }

    @Test
    fun `recherche par empreinte sans tenir compte de la casse`() {
        val index = indexOf(entry(), entry(path = "copie/DJI_0001.JPG"), entry(sha256 = SHA_B, name = "DJI_0002.JPG", path = "x/DJI_0002.JPG"))
        assertEquals(2, index.bySha(SHA_A.uppercase()).size)
        assertEquals(emptyList<IndexEntry>(), index.bySha(SHA_C))
    }

    @Test
    fun `recherche rapide a 2 s pres sur la date`() {
        val index = indexOf(entry())
        assertEquals(1, index.quickMatches("DJI_0001.JPG", 1_000, T0 + 2_000).size)
        assertEquals(1, index.quickMatches("DJI_0001.JPG", 1_000, T0 - 1_999).size)
        assertEquals(0, index.quickMatches("DJI_0001.JPG", 1_000, T0 + 2_001).size)
        assertEquals(1, index.quickMatches("DJI_0001.JPG", 1_000, T0 + 5_000, 10_000).size)
        assertEquals(0, index.quickMatches("DJI_0001.JPG", 1_001, T0).size)
        assertEquals(0, index.quickMatches("dji_0001.jpg", 1_000, T0).size)
        assertEquals(0, index.quickMatches("DJI_0001.JPG", 1_000, Long.MIN_VALUE).size)
    }

    @Test
    fun `fichier entier ou en morceaux`() {
        assertEquals("DJI_0001.MP4.001", partName("DJI_0001.MP4", 1))
        assertEquals("DJI_0001.MP4.1000", partName("DJI_0001.MP4", 1000))
        assertEquals(listOf("x/a.mp4"), storedPaths(entry(path = "x/a.mp4")))
        assertEquals(listOf("x/a.mp4.001", "x/a.mp4.002"), storedPaths(entry(path = "x/a.mp4", parts = 2)))
    }

    @Test
    fun `fusion sans doublon avec priorite au premier`() {
        val a = indexOf(entry(), entry(sha256 = SHA_B, name = "b.jpg", path = "x/b.jpg"))
        val b = indexOf(entry(importedAt = "2026-10-19T10:00:00.000Z"), entry(sha256 = SHA_C, name = "c.jpg", path = "x/c.jpg"))
        val merged = mergeIndexes(a, b)
        assertEquals(listOf(SHA_A, SHA_B, SHA_C), merged.entries.map { it.sha256 })
        assertEquals("2026-10-18T16:00:00.000Z", merged.entries.first().importedAt)
        assertEquals(merged, mergeIndexes(merged, b))
        assertEquals(merged, mergeIndexes(merged, merged))
        assertEquals(a, mergeIndexes(a, a))
        assertEquals(MediaIndex(), mergeIndexes(MediaIndex(), MediaIndex()))
    }

    // Plan de sauvegarde

    @Test
    fun `copie ou ecarte ou calcule l'empreinte`() {
        val plan = planImport(
            index,
            listOf(
                candidate(),
                candidate(name = "DJI_0002.MP4", size = 5_000_000, mtime = T0 + 60_000, relativePath = "DCIM/DJI_0002.MP4"),
                candidate(name = "DJI_0003.JPG", size = 2_000, relativePath = "DCIM/DJI_0003.JPG"),
                candidate(name = "DJI_0001.JPG", size = 999, relativePath = "DCIM/autre/DJI_0001.JPG"),
            ),
        )
        assertEquals(
            listOf(
                Triple("DCIM/DJI_001/DJI_0001.JPG", PlanDecision.SKIP_QUICK, PlanReason.QUICK_MATCH),
                Triple("DCIM/DJI_0002.MP4", PlanDecision.HASH_THEN_DECIDE, PlanReason.SAME_NAME_SIZE),
                Triple("DCIM/DJI_0003.JPG", PlanDecision.COPY, PlanReason.NEW),
                Triple("DCIM/autre/DJI_0001.JPG", PlanDecision.COPY, PlanReason.NEW),
            ),
            plan.files.map { Triple(it.candidate.relativePath, it.decision, it.reason) },
        )
        assertTrue(plan.files.first().match!!.path.contains("Drone M30T/DJI_0001.JPG"))
        assertEquals(PlanSummary(DecisionTotals(2, 2_999), DecisionTotals(1, 1_000), DecisionTotals(1, 5_000_000)), plan.summary)
        assertEquals(DecisionTotals(4, 5_003_999), plan.summary.total)
        assertEquals(5_002_999L, plan.summary.bytesToRead)
        assertFalse(plan.nothingNew)
    }

    @Test
    fun `carte deja sauvegardee sans relecture`() {
        val plan = planImport(index, listOf(candidate(mtime = T0 + 1_000), candidate(name = "DJI_0002.MP4", size = 5_000_000)))
        assertEquals(2, plan.summary.skipQuick.count)
        assertEquals(0L, plan.summary.bytesToRead)
        assertTrue(plan.nothingNew)
    }

    @Test
    fun `verification complete`() {
        val plan = planImport(index, listOf(candidate(), candidate(name = "neuf.jpg")), fullVerification = true)
        assertTrue(plan.files.all { it.decision == PlanDecision.HASH_THEN_DECIDE && it.reason == PlanReason.FULL_VERIFICATION })
        assertEquals(2_000L, plan.summary.bytesToRead)
    }

    @Test
    fun `ecart de date reglable`() {
        val late = listOf(candidate(mtime = T0 + 3_000))
        assertEquals(PlanDecision.HASH_THEN_DECIDE, planImport(index, late).files.first().decision)
        assertEquals(PlanDecision.SKIP_QUICK, planImport(index, late, mtimeToleranceMs = 5_000).files.first().decision)
    }

    @Test
    fun `carte vide et index vide`() {
        assertTrue(planImport(index, emptyList()).nothingNew)
        assertEquals(PlanDecision.COPY, planImport(MediaIndex(), listOf(candidate())).files.first().decision)
    }

    @Test
    fun `rapide sur un gros index`() {
        val big = MediaIndex(
            List(20_000) { entry(sha256 = it.toString(16).padStart(64, '0'), name = "F$it.JPG", path = "x/F$it.JPG", mtime = T0 + it) },
        )
        val candidates = List(5_000) { candidate(name = "F${it * 4}.JPG", mtime = T0 + it * 4, relativePath = "F$it") }
        val start = System.nanoTime()
        val plan = planImport(big, candidates)
        assertTrue(System.nanoTime() - start < 1_000_000_000)
        assertTrue(plan.nothingNew)
    }

    // Décision après l'empreinte

    @Test
    fun `contenu deja sauvegarde`() {
        val index = indexOf(entry())
        assertEquals(
            HashDecision.Duplicate(entry(), listOf(entry())),
            decideAfterHash(index, "renomme.jpg", SHA_A.uppercase(), emptyList()),
        )
    }

    @Test
    fun `nouveau contenu sous un nom libre`() {
        val index = indexOf(entry())
        assertEquals(
            HashDecision.CopyAs("DJI_0001_3.JPG"),
            decideAfterHash(index, "DJI_0001.JPG", SHA_B, listOf("DJI_0001.JPG", "DJI_0001_2.JPG")),
        )
        assertEquals(HashDecision.Copy("DJI_0009.JPG"), decideAfterHash(index, "DJI_0009.JPG", SHA_C, listOf("DJI_0001.JPG")))
    }

    // Contrôle de fin

    private val expected = listOf(SizedFile("a.jpg", 10), SizedFile("b.mp4", 20))

    @Test
    fun `copie conforme`() {
        val report = verifyConsistency(expected, expected.reversed())
        assertEquals(ConsistencyReport(2, 2, 30, 30, emptyList(), emptyList(), emptyList()), report)
        assertTrue(report.ok)
    }

    @Test
    fun `ecarts listes`() {
        val report = verifyConsistency(expected, listOf(SizedFile("a.jpg", 9), SizedFile("c.srt", 1)))
        assertFalse(report.ok)
        assertEquals(listOf("b.mp4"), report.missing)
        assertEquals(listOf("c.srt"), report.unexpected)
        assertEquals(listOf(SizeMismatch("a.jpg", 10, 9)), report.sizeMismatches)
    }

    @Test
    fun `fichier en double dans la copie`() {
        val report = verifyConsistency(expected, expected + SizedFile("a.jpg", 10))
        assertFalse(report.ok)
        assertEquals(3, report.actualCount)
    }
}

internal val SHA_A = "a".repeat(64)
internal val SHA_B = "b".repeat(64)
internal val SHA_C = "c".repeat(64)
internal const val INTERVENTION = "2026-10-18 Dolly et Max - Mont Granier"
internal val T0 = Instant.parse("2026-10-18T12:03:20Z").toEpochMilli()

internal fun entry(
    sha256: String = SHA_A,
    size: Long = 1_000,
    name: String = "DJI_0001.JPG",
    mtime: Long = T0,
    path: String = "01 - Secours/2026/$INTERVENTION/Drone M30T/DJI_0001.JPG",
    source: String = "Drone M30T",
    importedAt: String = "2026-10-18T16:00:00.000Z",
    cardId: String? = null,
    parts: Int? = null,
) = IndexEntry(sha256, size, name, mtime, path, source, INTERVENTION, importedAt, cardId, parts)

internal fun candidate(
    name: String = "DJI_0001.JPG",
    size: Long = 1_000,
    mtime: Long = T0,
    relativePath: String = "DCIM/DJI_001/DJI_0001.JPG",
) = ImportCandidate(name, size, mtime, relativePath)

internal fun indexOf(vararg entries: IndexEntry): MediaIndex = entries.fold(MediaIndex(), ::addEntry)
