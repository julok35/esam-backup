package fr.julok.esamsauvegarde.core.card

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mêmes cas que tests/core/card.test.ts de l'appli web. */
class CardFingerprintTest {
    private data class Labelled(override val fingerprint: CardFingerprint, val label: String = "") : KnownCard

    private val list = cardFiles(40)
    private val known = listOf(
        Labelled(cardFingerprint("DJI M30T", list), "drone"),
        Labelled(cardFingerprint("GOPRO", cardFiles(40, "GOPR")), "gopro"),
    )

    @Test
    fun `valeurs de reference FNV-1a`() {
        assertEquals("cbf29ce484222325", fnv1a64(""))
        assertEquals("af63dc4c8601ec8c", fnv1a64("a"))
        assertEquals("85944171f73967e8", fnv1a64("foobar"))
        // Calculées par l'appli web : caractères de 2, 3 et 4 octets en UTF-8.
        assertEquals("0ac21707b7181e01", fnv1a64("\u00e9"))
        assertEquals("5646581b8855166b", fnv1a64("\u20ac"))
        assertEquals("fee4ec3874ecbfef", fnv1a64("\uD83D\uDC15"))
        assertEquals("aa0ed8f4fbbd476f", fnv1a64("K\u00e9vin"))
    }

    /** Identifiants calculés par `cardFingerprint` de l'appli web (Node 22). */
    @Test
    fun `identifiants identiques a ceux de l'appli web`() {
        assertEquals("carte-473a788ebc3a507e", cardFingerprint("DJI M30T", cardFiles(30)).id)
        assertEquals("carte-e29b3d2a855ca679", cardFingerprint("", emptyList()).id)
        val special = listOf(
            CardFile("Vid\u00e9o e\u0301t\u00e9.MP4", 12_345_678_901, 1_792_324_999_999),
            CardFile("\uD83D\uDC15 \"Rex\"\\1\t\u0001\u007f\u2028/.jpg", 0, -1),
            CardFile("\uD83Dx\uDC15\b\u000c\n\r", 1, 315_532_800_000),
        )
        val fingerprint = cardFingerprint(" Cl\u00e9 de Ke\u0301vin \u00a0\ufeff", special)
        assertEquals("carte-f7528814825602a8", fingerprint.id)
        assertEquals("Cl\u00e9 de K\u00e9vin", fingerprint.volumeName)
    }

    /** L'emoji passe avant U+FFEE : comparaison par unités UTF-16, comme en JavaScript. */
    @Test
    fun `ordre des noms identique a celui de l'appli web`() {
        val sameDate = listOf("\uffee.jpg" to 1L, "\uD83D\uDC15.jpg" to 1L, "a.jpg" to 9L, "a.jpg" to 10L, "B.jpg" to 9L)
            .map { (name, size) -> CardFile(name, size, 5) }
        assertEquals(
            "{\"v\":1,\"volume\":\"X\",\"files\":" +
                "[[\"B.jpg\",9,0],[\"a.jpg\",9,0],[\"a.jpg\",10,0],[\"\uD83D\uDC15.jpg\",1,0],[\"\uffee.jpg\",1,0]]}",
            canonicalFingerprintText("X", sameDate),
        )
        assertEquals("carte-b9b19b875c05b937", cardFingerprint("X", sameDate).id)
    }

    @Test
    fun `texte canonique`() {
        assertEquals("{\"v\":1,\"volume\":\"X\",\"files\":[[\"a\",1,2]]}", canonicalFingerprintText("X", listOf(CardFile("a", 1, 2_500))))
    }

    @Test
    fun `fichiers les plus anciens`() {
        val files = listOf(CardFile("b.jpg", 1, 5), CardFile("a.jpg", 1, 5), CardFile("z.jpg", 1, 1), CardFile("a.jpg", 0, 5))
        assertEquals(listOf("z.jpg:1", "a.jpg:0", "a.jpg:1"), selectOldestFiles(files, 3).map { "${it.name}:${it.size}" })
        assertEquals(emptyList<CardFile>(), selectOldestFiles(files, 0))
        assertEquals(10, selectOldestFiles(cardFiles(25)).size)
    }

    @Test
    fun `identifiant stable quel que soit l'ordre`() {
        val a = cardFingerprint("DJI M30T", list)
        assertTrue(Regex("carte-[0-9a-f]{16}").matches(a.id))
        assertEquals(a.id, cardFingerprint(" DJI M30T ", list.reversed()).id)
        assertEquals(10, a.oldestFiles.size)
    }

    @Test
    fun `identifiant change par le volume ou un fichier ancien`() {
        val base = cardFingerprint("DJI M30T", list)
        assertNotEquals(base.id, cardFingerprint("SANDISK", list).id)
        val altered = listOf(list.first().let { it.copy(size = it.size + 1) }) + list.drop(1)
        assertNotEquals(base.id, cardFingerprint("DJI M30T", altered).id)
        assertEquals(base.id, cardFingerprint("DJI M30T", list + CardFile("NOUVEAU.JPG", 1, CARD_T0 + 999_999_999)).id)
    }

    @Test
    fun `millisecondes ignorees`() {
        val files = cardFiles(3)
        assertEquals(cardFingerprint("X", files).id, cardFingerprint("X", files.map { it.copy(mtime = it.mtime + 400) }).id)
    }

    // Carte connue

    @Test
    fun `correspondance exacte`() {
        val match = matchCard(known, cardFingerprint("DJI M30T", list.reversed()))
        assertEquals(CardMatch(known[0], CardMatchKind.EXACT, 1.0, 10), match)
    }

    @Test
    fun `carte reconnue sans trois anciens fichiers`() {
        val match = matchCard(known, cardFingerprint("dji m30t", list.drop(3)))!!
        assertEquals(CardMatchKind.TOLERANT, match.kind)
        assertEquals(7, match.commonFiles)
        assertEquals(0.7, match.score, 0.001)
        assertEquals("drone", match.card.label)
    }

    @Test
    fun `carte non reconnue sans quatre anciens fichiers`() {
        val candidate = cardFingerprint("DJI M30T", list.drop(4))
        assertNull(matchCard(known, candidate))
        assertEquals(6, matchCard(known, candidate, minCommon = 6)?.commonFiles)
    }

    @Test
    fun `autre volume avec les memes fichiers non reconnu`() {
        assertNull(matchCard(known, cardFingerprint("AUTRE", list.drop(1))))
    }

    @Test
    fun `petite carte reconnue a 70 pour cent`() {
        val small = listOf(Labelled(cardFingerprint("TEL", cardFiles(5))))
        assertEquals(CardMatchKind.TOLERANT, matchCard(small, cardFingerprint("TEL", cardFiles(5).drop(1)))?.kind)
        assertNull(matchCard(small, cardFingerprint("TEL", cardFiles(5).drop(2))))
    }

    @Test
    fun `carte vide ou aucune carte connue`() {
        assertNull(matchCard(known, cardFingerprint("DJI M30T", emptyList())))
        assertNull(matchCard(emptyList<Labelled>(), cardFingerprint("DJI M30T", list)))
    }

    @Test
    fun `meilleur score garde`() {
        val twins = listOf(
            Labelled(cardFingerprint("X", list.subList(2, 12)), "moins bien"),
            Labelled(cardFingerprint("X", list.subList(1, 11)), "meilleur"),
        )
        assertEquals("meilleur", matchCard(twins, cardFingerprint("X", list))?.card?.label)
    }
}

internal val CARD_T0 = Instant.parse("2026-10-18T12:00:00Z").toEpochMilli()

internal fun cardFiles(count: Int, prefix: String = "DJI_"): List<CardFile> =
    List(count) { CardFile("$prefix${(it + 1).toString().padStart(4, '0')}.JPG", 4_000_000L + it, CARD_T0 + it * 60_000L) }
