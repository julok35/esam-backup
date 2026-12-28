package fr.julok.esamsauvegarde.core.index

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexJsonTest {
    private val entryJson = "{\"sha256\":\"$SHA_A\",\"size\":1000,\"name\":\"DJI_0001.JPG\",\"mtime\":$T0,\"path\":\"x/DJI_0001.JPG\"," +
        "\"source\":\"Drone M30T\",\"intervention\":\"$INTERVENTION\",\"importedAt\":\"2026-10-18T16:00:00.000Z\"}"

    private fun file(vararg entries: String) = "{\"version\": 1, \"entries\": [${entries.joinToString(",")}]}"

    /** Fichier d'une seule entrée, avec un champ remplacé. */
    private fun changed(old: String, new: String): String {
        assertTrue(old, old in entryJson)
        return file(entryJson.replace(old, new))
    }

    @Test
    fun `aller-retour sans perte avec une entree par ligne`() {
        val index = indexOf(
            entry(cardId = "carte-0123456789abcdef"),
            entry(sha256 = SHA_B, path = "x/Kévin/IMG_1.HEIC", source = "Kévin", name = "IMG_1.HEIC"),
        )
        val text = serializeIndex(index)
        assertEquals(5, text.split('\n').size)
        assertEquals(index, parseIndex(text))
        assertEquals(MediaIndex(), parseIndex(serializeIndex(MediaIndex())))
        assertEquals(index, parseIndex("\uFEFF$text"))
    }

    /** Texte produit par `serializeIndex` de l'appli web pour ces entrées (Node 22). */
    @Test
    fun `fichier identique a celui de l'appli web`() {
        val index = MediaIndex(
            listOf(
                IndexEntry(
                    sha256 = SHA_A,
                    size = 12_345_678_901,
                    name = "Vid\u00e9o \"e\u0301t\u00e9\"\\1.MP4",
                    mtime = 1_792_325_000_000,
                    path = "01 - Secours/2026/2026-10-18 Dolly et Max - Ch\u00e2telard/K\u00e9vin/Vid\u00e9o.MP4",
                    source = "K\u00e9vin",
                    intervention = "2026-10-18 Dolly et Max - Ch\u00e2telard",
                    importedAt = "2026-10-18T16:00:00.000Z",
                    cardId = "carte-0123456789abcdef",
                    parts = 49,
                ),
                IndexEntry(
                    sha256 = SHA_B,
                    size = 0,
                    name = "\uD83D\uDC15\t\b\u000c\n\r\u0001\u001f\u007f\u2028\uD83D.jpg",
                    mtime = -1500,
                    path = "x/a/b's.jpg",
                    source = "",
                    intervention = "",
                    importedAt = "2026-10-18T16:00:00Z",
                ),
            ),
        )
        val golden = "{\"version\": 1, \"entries\": [\n" +
            "  {\"sha256\":\"$SHA_A\",\"size\":12345678901,\"name\":\"Vid\u00e9o \\\"e\u0301t\u00e9\\\"\\\\1.MP4\",\"mtime\":1792325000000," +
            "\"path\":\"01 - Secours/2026/2026-10-18 Dolly et Max - Ch\u00e2telard/K\u00e9vin/Vid\u00e9o.MP4\",\"source\":\"K\u00e9vin\"," +
            "\"intervention\":\"2026-10-18 Dolly et Max - Ch\u00e2telard\",\"importedAt\":\"2026-10-18T16:00:00.000Z\"," +
            "\"cardId\":\"carte-0123456789abcdef\",\"parts\":49},\n" +
            "  {\"sha256\":\"$SHA_B\",\"size\":0,\"name\":\"\uD83D\uDC15\\t\\b\\f\\n\\r\\u0001\\u001f\u007f\u2028\\ud83d.jpg\",\"mtime\":-1500," +
            "\"path\":\"x/a/b's.jpg\",\"source\":\"\",\"intervention\":\"\",\"importedAt\":\"2026-10-18T16:00:00Z\"}\n" +
            "]}\n"
        assertEquals(golden, serializeIndex(index))
        assertEquals(index, parseIndex(golden))
        assertEquals("{\"version\": 1, \"entries\": [\n]}\n", serializeIndex(MediaIndex()))
    }

    @Test
    fun `index abime refuse avec un message en francais`() {
        val texts = mapOf(
            "vide" to "",
            "tronqué" to serializeIndex(indexOf(entry())).take(80),
            "tableau" to "[]",
            "nul" to "null",
            "version inconnue" to "{\"version\": 2, \"entries\": []}",
            "version en texte" to "{\"version\": \"1\", \"entries\": []}",
            "sans entrées" to "{\"version\": 1}",
            "entrée nulle" to file("null"),
            "empreinte courte" to changed(SHA_A, "abc"),
            "taille texte" to changed(":1000,", ":\"1000\","),
            "taille décimale" to changed(":1000,", ":1.5,"),
            "taille négative" to changed(":1000,", ":-1,"),
            "taille trop grande" to changed(":1000,", ":9007199254740992,"),
            "mtime absent" to changed("\"mtime\":$T0,", ""),
            "mtime infini" to changed("$T0", "1e999"),
            "chemin vide" to changed("x/DJI_0001.JPG", ""),
            "date d'import" to changed("2026-10-18T16:00:00.000Z", "hier"),
            "carte non texte" to changed("\"size\"", "\"cardId\":12,\"size\""),
            "carte nulle" to changed("\"size\"", "\"cardId\":null,\"size\""),
            "aucun morceau" to changed("\"size\"", "\"parts\":0,\"size\""),
            "morceaux nuls" to changed("\"size\"", "\"parts\":null,\"size\""),
            "texte sans guillemets" to changed("\"Drone M30T\"", "Drone"),
            "octets nuls dans un texte" to changed("Drone M30T", "Drone\u0000\u0000\u0000\u0000\u0000"),
            "octets nuls à la fin" to file(entryJson) + "\u0000\u0000",
            "nombre mal écrit" to changed(":1000,", ":01000,"),
            "suite après la fin" to file(entryJson) + "}",
        )
        for ((label, text) in texts) {
            val error = assertThrows(label, IndexException::class.java) { parseIndex(text) }
            assertEquals(label, IndexProblem.INVALID_INDEX, error.problem)
            assertTrue(label, Regex("abîmé.*vérification complète").containsMatchIn(error.userMessage))
        }
    }

    @Test
    fun `entree en cause precisee dans le detail`() {
        val error = assertThrows(IndexException::class.java) { parseIndex(file(entryJson, entryJson.replace(SHA_A, "zz"))) }
        assertEquals("entrée 2 : empreinte invalide", error.message)
    }

    @Test
    fun `variantes acceptees comme dans l'appli web`() {
        assertEquals(SHA_A, parseIndex(changed(SHA_A, SHA_A.uppercase())).entries.first().sha256)
        assertEquals(1000L, parseIndex(changed(":1000,", ":1e3,")).entries.first().size)
        assertEquals(1000L, parseIndex(changed(":1000,", ":1000.0,")).entries.first().size)
        assertEquals(T0, parseIndex(changed("$T0", "$T0.75")).entries.first().mtime)
        assertEquals("a/\u00e9", parseIndex(changed("Drone M30T", "a\\/\\u00E9")).entries.first().source)
        // Un champ inconnu est ignoré.
        assertEquals(parseIndex(file(entryJson)), parseIndex(changed("\"size\"", "\"autre\":[true,null],\"size\"")))
        for (date in listOf("2026-10-18", "2026-10-18T16:00:00", "2026-10-18T18:00:00+02:00")) {
            assertEquals(date, parseIndex(changed("2026-10-18T16:00:00.000Z", date)).entries.first().importedAt)
        }
    }
}
