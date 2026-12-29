package fr.julok.esamsauvegarde.core.naming

import fr.julok.esamsauvegarde.core.copy.TEMPORARY_SUFFIX
import fr.julok.esamsauvegarde.core.copy.temporaryName
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mêmes cas que tests/core/naming.test.ts de l'appli web. */
class NamingTest {
    private val example = "2026-10-18 Dolly et Max - Mont Granier"
    private val day = LocalDate.of(2026, 10, 18)
    private val zone = ZoneId.of("Europe/Paris")
    private val now = at(2026, 11, 3, 9)

    private fun at(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0) =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun normalize(animals: String, place: String) = normalizeInterventionName(day, animals, place)

    // Nom d'intervention

    @Test
    fun `nom du brief`() {
        assertEquals(example, normalize("Dolly et Max", "Mont Granier"))
    }

    @Test
    fun `espaces reduites et bordures supprimees`() {
        assertEquals(example, normalize("  Dolly   et\u00a0Max ", " Mont\tGranier.  "))
        assertEquals(example, normalize(". Dolly et Max", "- Mont Granier -"))
    }

    @Test
    fun `caracteres interdits sur exFAT et Drive remplaces`() {
        assertEquals("2026-10-18 Dolly Max - Col Granier nord", normalize("Dolly/Max", "Col: \"Granier\" <nord>?|*\\"))
        assertEquals("2026-10-18 Dolly Max - Granier", normalize("Dolly\nMax\u0000", "Granier"))
    }

    @Test
    fun `tirets typographiques convertis`() {
        assertEquals("2026-10-18 Dolly - Saint-Pierre-de-Chartreuse", normalize("Dolly", "Saint\u2013Pierre\u2014de-Chartreuse"))
    }

    @Test
    fun `pas de faux separateur dans les animaux`() {
        assertEquals("2026-10-18 Dolly, Max - Mont Granier", normalize("Dolly \u2014 Max", "Mont Granier"))
    }

    @Test
    fun `accents composes`() {
        assertEquals("2026-10-18 Max - Cha\u00eene", normalize("Max", "Chai\u0302ne"))
    }

    @Test
    fun `parties manquantes`() {
        assertNull(normalize("  ", ""))
        assertEquals("2026-10-18 Dolly - à préciser", normalize("Dolly", " "))
        assertEquals("2026-10-18 à préciser - Mont Granier", normalize("", "Mont Granier"))
    }

    @Test
    fun `longueur bornee`() {
        val name = normalize("Dolly ".repeat(30), "Mont Granier ".repeat(30))!!
        assertTrue(name.codePointLength() <= MAX_INTERVENTION_NAME_LENGTH)
        assertTrue(Regex("^2026-10-18 Dolly.* - Mont Granier").containsMatchIn(name))
        assertFalse(name.last() in " .-")
        val longAnimals = normalize("A".repeat(300), "Granier")!!
        assertTrue(longAnimals.codePointLength() <= MAX_INTERVENTION_NAME_LENGTH)
        assertTrue(longAnimals.endsWith(" - Granier"))
    }

    @Test
    fun `date invalide refusee`() {
        assertThrows(InvalidDateException::class.java) { normalizeInterventionName(parseIsoDate("2026-02-30"), "Dolly", "Granier") }
        assertThrows(InvalidDateException::class.java) { normalizeInterventionName(LocalDate.of(50, 1, 1), "Dolly", "Granier") }
    }

    @Test
    fun `nettoyage et coupe`() {
        assertEquals("a b", cleanText("  a  b  "))
        assertEquals("", cleanText("..."))
        assertEquals("abc", truncateName("abcdef", 3))
        assertEquals("ab", truncateName("ab -cdef", 4))
        assertEquals("court", truncateName("court", 10))
        // Ne coupe pas un emoji en deux.
        assertEquals("ab\uD83D\uDC15", truncateName("ab\uD83D\uDC15cd", 3))
    }

    @Test
    fun `espaces de JavaScript reconnues`() {
        assertEquals("a b c d", cleanText("\ufeffa\u202fb\u3000\u000bc\u2028d\u00a0"))
        // U+001C est un caractère de contrôle, U+0085 un caractère ordinaire : aucun des deux n'est une espace.
        assertEquals("a b", cleanText("a\u001cb"))
        assertEquals("a\u0085b", cleanText("a\u0085b"))
    }

    // Noms de repli

    @Test
    fun `nom de repli`() {
        assertEquals("2026-10-18 Sauvegarde intervention 1 - à renommer", fallbackInterventionName(day, 1))
        assertThrows(IllegalArgumentException::class.java) { fallbackInterventionName(day, 0) }
        assertThrows(InvalidDateException::class.java) { fallbackInterventionName(parseIsoDate("2026-99-18"), 1) }
    }

    @Test
    fun `numero de repli jamais reutilise dans la journee`() {
        val existing = listOf(
            example,
            "2026-10-18 Sauvegarde intervention 1 - à renommer",
            "2026-10-18 Sauvegarde intervention 3 - à renommer",
            "2026-10-17 Sauvegarde intervention 7 - à renommer",
            "2026.10.18 sauvegarde  intervention 2 - A renommer",
            "n\u2019importe quoi",
        )
        assertEquals(4, nextFallbackNumber(existing, day))
        assertEquals(8, nextFallbackNumber(existing, LocalDate.of(2026, 10, 17)))
        assertEquals(1, nextFallbackNumber(existing, LocalDate.of(2026, 10, 19)))
        assertEquals(1, nextFallbackNumber(emptyList(), day))
        assertEquals(3, nextFallbackNumber(listOf("$day Sauvegarde intervention 99999999999 - à renommer", "$day Sauvegarde intervention 2"), day))
    }

    // Lecture d'un nom

    @Test
    fun `nom conforme lu`() {
        assertEquals(
            ParsedInterventionName(day, "Dolly et Max", "Mont Granier", example, isCanonical = true, isFallback = false),
            parseInterventionName(example),
        )
    }

    @Test
    fun `noms Drive mal saisis toleres`() {
        val names = listOf(
            "2026.10.18 Dolly et Max - Mont Granier",
            "18-10-2026 Dolly et Max - Mont Granier",
            "18.10.2026 Dolly et Max - Mont Granier",
            "18/10/2026 Dolly et Max - Mont Granier",
            "2026-10-18. Dolly et Max - Mont Granier",
            "2026-10-18 - Dolly et Max - Mont Granier",
            "2026-10-18 Dolly et Max-Mont Granier",
            "2026-10-18 Dolly et Max -Mont Granier",
            "2026-10-18   Dolly  et Max  -  Mont Granier ",
            "2026_10_18 Dolly et Max - Mont Granier",
            "20261018 Dolly et Max - Mont Granier",
            "2026-10-18 Dolly et Max \u2013 Mont Granier",
            "2026-10-18 Dolly et Max \u2014 Mont Granier",
        )
        for (name in names) {
            val expected = ParsedInterventionName(day, "Dolly et Max", "Mont Granier", example, isCanonical = false, isFallback = false)
            assertEquals(name, expected, parseInterventionName(name))
        }
    }

    @Test
    fun `tirets internes du lieu gardes`() {
        assertEquals("Saint-Pierre-de-Chartreuse", parseInterventionName("2026-10-18 Dolly - Saint-Pierre-de-Chartreuse")?.place)
        assertEquals("Saint-Pierre", parseInterventionName("2026-10-18 Dolly-Saint-Pierre")?.place)
    }

    @Test
    fun `nom sans lieu accepte`() {
        assertEquals(
            ParsedInterventionName(day, "Dolly", "", "2026-10-18 Dolly", isCanonical = true, isFallback = false),
            parseInterventionName("2026-10-18 Dolly"),
        )
    }

    @Test
    fun `nom de repli reconnu`() {
        val name = "2026-10-18 Sauvegarde intervention 2 - à renommer"
        val parsed = parseInterventionName(name)!!
        assertTrue(parsed.isFallback)
        assertTrue(parsed.isCanonical)
        assertEquals(name, parseInterventionName("2026.10.18 sauvegarde intervention 2 - à renommer")?.normalized)
        assertEquals(name, parseInterventionName("2026-10-18 Sauvegarde intervention 002 - à renommer")?.normalized)
    }

    @Test
    fun `nom sans date lisible ou vide refuse`() {
        val names = listOf(
            "", "Dolly et Max - Mont Granier", "2026-02-30 Dolly - Granier", "32-10-2026 Dolly - Granier",
            "2026-10-18", "2026-10-18 - ", "Photos 2026",
        )
        for (name in names) assertNull(name, parseInterventionName(name))
    }

    // Date de prise de vue

    @Test
    fun `date la plus frequente`() {
        val times = listOf(at(2026, 10, 18, 14), at(2026, 10, 18, 15), at(2026, 10, 17, 23), at(2026, 10, 18, 0, 5))
        assertEquals(day, mostFrequentCaptureDate(times, now, zone))
    }

    @Test
    fun `date la plus recente en cas d'egalite`() {
        val times = listOf(at(2026, 10, 17, 10), at(2026, 10, 18, 10))
        assertEquals(day, mostFrequentCaptureDate(times, now, zone))
        assertEquals(day, mostFrequentCaptureDate(times.reversed(), now, zone))
    }

    @Test
    fun `date du jour par defaut`() {
        assertEquals(LocalDate.of(2026, 11, 3), mostFrequentCaptureDate(emptyList(), now, zone))
        assertEquals(LocalDate.of(2026, 11, 3), mostFrequentCaptureDate(listOf(null, null), now, zone))
    }

    @Test
    fun `horloges dereglees ignorees`() {
        val times = listOf(at(1970, 1, 1), at(2000, 1, 1), at(2000, 1, 1), at(2030, 1, 1), at(2026, 10, 18), Long.MIN_VALUE, Long.MAX_VALUE)
        assertEquals(day, mostFrequentCaptureDate(times, now, zone))
    }

    // Dossiers proches

    private val names = listOf(
        "2026-10-14 Rex - Chamrousse",
        "2026-10-15 Médor - Belledonne",
        "2026.10.16 Kiwi - Vercors",
        "2026-10-18 Sauvegarde intervention 1 - à renommer",
        example,
        "2026-10-19 Futur - Ailleurs",
        "Divers",
    )

    @Test
    fun `dossiers du jour et des trois jours precedents`() {
        assertEquals(
            listOf(
                example to 0,
                "2026-10-18 Sauvegarde intervention 1 - à renommer" to 0,
                "2026.10.16 Kiwi - Vercors" to 2,
                "2026-10-15 Médor - Belledonne" to 3,
            ),
            findNearbyInterventions(names, day).map { it.name to it.daysBefore },
        )
    }

    @Test
    fun `dossiers proches avec un autre ecart ou un autre mois`() {
        assertEquals(2, findNearbyInterventions(names, day, 0).size)
        assertEquals(listOf(2), findNearbyInterventions(listOf("2026-09-30 Rex - Col"), LocalDate.of(2026, 10, 2)).map { it.daysBefore })
    }

    // Sous-dossier source et arborescence

    @Test
    fun `sous-dossier source`() {
        assertEquals("Drone M30T", sourceFolderName("Drone M30T", 1))
        assertEquals("Kévin", sourceFolderName("  Kévin  ", 1))
        assertEquals("Kévin GoPro", sourceFolderName("Kévin/GoPro", 1))
        assertEquals(MAX_SOURCE_NAME_LENGTH, sourceFolderName("x".repeat(200), 1).length)
        assertEquals("Import1 - à renommer", sourceFolderName("", 1))
        assertEquals("Import3 - à renommer", sourceFolderName(" ?? ", 3))
        assertThrows(IllegalArgumentException::class.java) { sourceFolderName("", 0) }
    }

    @Test
    fun `numero d'import suivant`() {
        assertEquals(5, nextImportNumber(listOf("Drone M30T", "Import1 - à renommer", "Import4 - à renommer", "Kévin")))
        assertEquals(1, nextImportNumber(emptyList()))
        assertEquals(8, nextImportNumber(listOf("IMPORT 07", "import9bis", "Import12_a")))
    }

    @Test
    fun `chemins sur le SSD`() {
        assertEquals(listOf("ESAM", "01 - Secours", "_systeme"), listOf(ROOT_FOLDER, RESCUE_FOLDER, SYSTEM_FOLDER))
        assertEquals("2026", yearFolder(day))
        assertEquals("2027", yearFolder(localDateOf(at(2027, 1, 1, 0, 30), zone)))
        assertEquals(listOf("ESAM", "01 - Secours", "2026", example, "Drone M30T"), interventionPath("2026", example, "Drone M30T"))
        assertEquals(4, interventionPath("2026", example).size)
        assertThrows(IllegalArgumentException::class.java) { interventionPath("2026", "a/b") }
        assertThrows(IllegalArgumentException::class.java) { interventionPath("2026", "..") }
        assertThrows(IllegalArgumentException::class.java) { interventionPath("2026", example, "") }
        assertEquals(listOf("ESAM", "_systeme"), systemPath())
        assertEquals(listOf("ESAM", "_systeme", "index.json"), systemPath("index.json"))
    }

    // Collisions de noms

    @Test
    fun `nom libre garde`() {
        assertEquals("photo.jpg", resolveFileNameCollision("photo.jpg", emptyList()))
        assertEquals("photo.jpg", resolveFileNameCollision("photo.jpg", listOf("autre.jpg")))
    }

    @Test
    fun `suffixe avant l'extension`() {
        assertEquals("photo_2.jpg", resolveFileNameCollision("photo.jpg", listOf("photo.jpg")))
        assertEquals("photo_3.jpg", resolveFileNameCollision("photo.jpg", listOf("photo.jpg", "photo_2.jpg")))
        assertEquals("DJI_0001_2.MP4", resolveFileNameCollision("DJI_0001.MP4", listOf("DJI_0001.MP4")))
    }

    @Test
    fun `collision sans tenir compte de la casse ni de la forme des accents`() {
        assertEquals("PHOTO_3.JPG", resolveFileNameCollision("PHOTO.JPG", listOf("photo.jpg", "Photo_2.JPG")))
        assertEquals("\u00e9t\u00e9_2.jpg", resolveFileNameCollision("\u00e9t\u00e9.jpg", listOf("E\u0301te\u0301.JPG")))
    }

    @Test
    fun `extensions doubles ou absentes et fichiers caches`() {
        fun suffixed(name: String, existing: String = name) = resolveFileNameCollision(name, listOf(existing))
        assertEquals("archive_2.TAR.GZ", suffixed("archive.TAR.GZ", "archive.tar.gz"))
        assertEquals("README_2", suffixed("README"))
        assertEquals(".nomedia_2", suffixed(".nomedia"))
        assertEquals("photo.2026_2.jpg", suffixed("photo.2026.jpg"))
        assertEquals("photo_2_2.jpg", suffixed("photo_2.jpg"))
        assertEquals(FileNameParts("a.", ""), splitExtension("a."))
        assertEquals(FileNameParts(".tar", ".gz"), splitExtension(".tar.gz"))
    }

    @Test
    fun `jamais un nom existant ni deux fois le meme`() {
        // Générateur pseudo-aléatoire déterministe : le test est reproductible.
        var seed = 42.0
        fun random(n: Int): Int {
            seed = (seed * 1_103_515_245 + 12_345) % 2_147_483_648
            return (seed % n).toInt()
        }
        val bases = listOf("photo", "PHOTO", "DJI_0001", "photo_2", "clip", "a")
        val extensions = listOf(".jpg", ".JPG", ".mp4", "", ".tar.gz")
        fun randomName() = bases[random(bases.size)] + extensions[random(extensions.size)]
        repeat(50) {
            val taken = mutableListOf<String>()
            while (taken.size < random(20)) taken += randomName()
            repeat(40) {
                val result = resolveFileNameCollision(randomName(), taken)
                assertFalse(result.lowercase(Locale.ROOT) in taken.map { it.lowercase(Locale.ROOT) })
                taken += result
            }
        }
    }

    @Test
    fun `nom tres long, suffixe et extension toujours entiers`() {
        val long = "\u00e9".repeat(125) + ".MP4"
        assertEquals(254, long.encodeToByteArray().size)
        val second = resolveFileNameCollision(long, listOf(long))
        assertTrue(second, second.endsWith("\u00e9_2.MP4") && second.encodeToByteArray().size <= MAX_NAME_BYTES)
        assertTrue(resolveFileNameCollision(long, listOf(long, second)).endsWith("_3.MP4"))
        for (attempt in 1..2) {
            val temporary = temporaryName(long, attempt)
            assertTrue(temporary, temporary.endsWith(TEMPORARY_SUFFIX) && temporary.encodeToByteArray().size <= MAX_NAME_BYTES)
        }
        assertEquals("a.MP4.esam-partiel", temporaryName("a.MP4", 1))
        assertEquals("a.MP4.2.esam-partiel", temporaryName("a.MP4", 2))
        // Un emoji n'est jamais coupé en deux.
        assertEquals("\ud83d\udc15".repeat(62) + "_2.JPG", fitName("\ud83d\udc15".repeat(70), "_2.JPG"))
    }

    @Test
    fun `caracteres interdits par exFAT dans l'animal ou la commune`() {
        val date = LocalDate.of(2026, 10, 18)
        for (c in "/\\:*?\"<>|") {
            assertEquals("2026-10-18 Dolly Max - Mont Granier", normalizeInterventionName(date, "Dolly${c}Max", "Mont${c}Granier"))
        }
        assertEquals("2026-10-18 Dolly - Vif", normalizeInterventionName(date, " .Dolly. ", "Vif. . "))
        assertEquals(null, normalizeInterventionName(date, "???", "..."))
        assertEquals("Drone", sourceFolderName("Drone. ", 1))
        assertEquals("Import1 - \u00e0 renommer", sourceFolderName("...", 1))
        assertEquals("Import1 - \u00e0 renommer", sourceFolderName("..", 1))
    }
}
