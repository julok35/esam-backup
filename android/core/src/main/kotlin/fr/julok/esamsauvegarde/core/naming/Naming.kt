package fr.julok.esamsauvegarde.core.naming

import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/*
 * Règles de nommage, identiques à celles de l'appli web (src/core/naming.ts), sur le modèle du
 * Drive existant : `AAAA-MM-JJ Animal(aux) - Lieu`, par exemple
 * `2026-10-18 Dolly et Max - Mont Granier`.
 *
 * Arborescence : ESAM/01 - Secours/<année>/<intervention>/<source>/
 * Index, statuts des cartes et journaux : ESAM/_systeme/
 */

const val ROOT_FOLDER = "ESAM"
const val RESCUE_FOLDER = "01 - Secours"
const val SYSTEM_FOLDER = "_systeme"

/** Longueur maximale d'un nom de dossier d'intervention (exFAT accepte 255, on reste lisible). */
const val MAX_INTERVENTION_NAME_LENGTH = 120
const val MAX_SOURCE_NAME_LENGTH = 60

/** Remplace l'animal ou le lieu manquant quand l'autre a été saisi. */
const val MISSING_PART = "à préciser"
const val TO_RENAME = "à renommer"

/** Une horloge d'appareil non réglée donne souvent 1970, 2000 ou 2015. */
const val MIN_PLAUSIBLE_YEAR = 2016

private const val SEPARATOR = " - "
private const val ISO_DATE_LENGTH = 10
private const val MIN_PART_LENGTH = 20
private const val DAY_MS = 86_400_000L

/** Caractères interdits sur exFAT, gênants sur Drive ou Windows, et caractères de contrôle. */
private val FORBIDDEN_CHARS = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f\\u007f]")

/** Tirets typographiques (U+2010 à U+2015) et signe moins (U+2212), convertis en tiret classique. */
private val DASHES = Regex("[\\u2010-\\u2015\\u2212]")
private val SPACE_RUN = Regex("[$SPACES]+")

/**
 * Nettoie un texte libre pour en faire (une partie de) nom de dossier : accents composés, tirets
 * typographiques convertis, caractères interdits remplacés par une espace, espaces (y compris
 * insécables) réduites à une seule, points, tirets et espaces retirés en bordure.
 */
fun cleanText(input: String): String = input.toNfc()
    .replace(DASHES, "-")
    .replace(FORBIDDEN_CHARS, " ")
    .replace(SPACE_RUN, " ")
    .trim { it.isEdge() }

private fun Char.isEdge() = this == '.' || this == '-' || isWebSpace()

/** Coupe à [max] caractères, sans couper un emoji en deux, puis retire la ponctuation finale. */
fun truncateName(text: String, max: Int): String {
    if (text.codePointLength() <= max) return text
    return text.substring(0, text.offsetByCodePoints(0, max.coerceAtLeast(0))).trimEnd { it.isEdge() }
}

/**
 * Nom normalisé `AAAA-MM-JJ Animal(aux) - Lieu`.
 *
 * - Null si l'animal et le lieu sont vides : utiliser alors [fallbackInterventionName].
 * - Si un seul manque, il est remplacé par « à préciser ».
 * - Un « - » entouré d'espaces dans les animaux ferait un faux séparateur : il devient « , ».
 */
fun normalizeInterventionName(date: LocalDate, animals: String, place: String): String? {
    val iso = isoDate(date)
    var animalsPart = cleanText(animals).replace(SEPARATOR, ", ")
    var placePart = cleanText(place)
    if (animalsPart.isEmpty() && placePart.isEmpty()) return null
    animalsPart = animalsPart.ifEmpty { MISSING_PART }
    placePart = placePart.ifEmpty { MISSING_PART }

    // Trop long : on raccourcit d'abord le lieu, puis les animaux.
    val budget = MAX_INTERVENTION_NAME_LENGTH - iso.length - 1 - SEPARATOR.length
    val animalsLength = animalsPart.codePointLength()
    if (animalsLength + placePart.codePointLength() > budget) {
        placePart = truncateName(placePart, maxOf(MIN_PART_LENGTH, budget - animalsLength))
        animalsPart = truncateName(animalsPart, budget - placePart.codePointLength())
    }
    return "$iso $animalsPart$SEPARATOR$placePart"
}

/** `AAAA-MM-JJ Sauvegarde intervention N - à renommer`. */
fun fallbackInterventionName(date: LocalDate, n: Int): String {
    val iso = isoDate(date)
    require(n >= 1) { "Numéro invalide : $n" }
    return fallbackName(iso, n.toString())
}

private fun fallbackName(iso: String, number: String) = "$iso Sauvegarde intervention $number$SEPARATOR$TO_RENAME"

private val FALLBACK_PATTERN = Regex("sauvegarde intervention ([0-9]+)")

/** Chiffres du numéro si [animals] vient d'un nom de repli, sinon null. */
private fun fallbackDigits(animals: String): String? =
    FALLBACK_PATTERN.matchEntire(animals.lowercaseAscii())?.groupValues?.get(1)

/**
 * Prochain N pour un nom de repli de la journée : le plus grand existant plus 1. Un numéro n'est
 * jamais réutilisé, même s'il reste un trou. Tolère les noms légèrement déformés.
 */
fun nextFallbackNumber(existingNames: Iterable<String>, date: LocalDate): Int {
    isoDate(date)
    return nextNumber(existingNames) { name -> parseInterventionName(name)?.takeIf { it.date == date }?.let { fallbackDigits(it.animals) } }
}

/** Plus grand numéro trouvé plus 1. Un numéro de dix chiffres ou plus ne vient pas de l'appli : ignoré. */
private inline fun nextNumber(names: Iterable<String>, digitsOf: (String) -> String?): Int {
    var max = 0
    for (name in names) {
        val number = digitsOf(name)?.trimStart('0')?.takeIf { it.length < 10 }?.toIntOrNull() ?: continue
        max = maxOf(max, number)
    }
    return max + 1
}

data class ParsedInterventionName(
    val date: LocalDate,
    val animals: String,
    /** Vide si le nom ne contient pas de lieu identifiable. */
    val place: String,
    /** Nom normalisé proposé, identique au nom lu s'il était déjà conforme. */
    val normalized: String,
    /** Vrai si le nom lu est exactement le nom normalisé. */
    val isCanonical: Boolean,
    /** Vrai pour un nom de repli « Sauvegarde intervention N - à renommer ». */
    val isFallback: Boolean,
)

/** 2026-10-18, 2026.10.18, 2026_10_18, 20261018. */
private val YEAR_FIRST = Regex("^([0-9]{4})[-._ ]?([0-9]{2})[-._ ]?([0-9]{2})(?![0-9])")

/** 18-10-2026, 18.10.2026, 18/10/2026 : ordre français. */
private val DAY_FIRST = Regex("^([0-9]{1,2})[-._/]([0-9]{1,2})[-._/]([0-9]{4})(?![0-9])")

/** Après la date : point éventuel, puis espaces, tirets ou soulignés. */
private val AFTER_DATE = Regex("^\\.?[${SPACES}_-]*")

/** Séparateurs entre animaux et lieu, du plus sûr au moins sûr. */
private val SPLITTERS = listOf(Regex("[$SPACES]-[$SPACES]"), Regex("[$SPACES]-|-[$SPACES]"), Regex("-"))

private fun readLeadingDate(text: String): Pair<LocalDate, String>? {
    YEAR_FIRST.find(text)?.let { match ->
        val (year, month, day) = match.destructured
        dateOf(year.toInt(), month.toInt(), day.toInt())?.let { return it to text.substring(match.value.length) }
    }
    DAY_FIRST.find(text)?.let { match ->
        val (day, month, year) = match.destructured
        dateOf(year.toInt(), month.toInt(), day.toInt())?.let { return it to text.substring(match.value.length) }
    }
    return null
}

private fun splitAnimalsPlace(rest: String): Pair<String, String> {
    val separator = SPLITTERS.firstNotNullOfOrNull { it.find(rest) } ?: return rest to ""
    return rest.substring(0, separator.range.first) to rest.substring(separator.range.last + 1)
}

/**
 * Lit un nom de dossier d'intervention, même créé à la main sur le Drive et hors convention.
 * Null si aucune date n'est lisible en tête du nom ou s'il n'y a rien après.
 */
fun parseInterventionName(name: String): ParsedInterventionName? {
    val text = name.toNfc().replace(DASHES, "-").trimWeb()
    val (date, afterDate) = readLeadingDate(text) ?: return null
    val rest = afterDate.replaceFirst(AFTER_DATE, "")
    if (cleanText(rest).isEmpty()) return null
    val split = splitAnimalsPlace(rest)
    val animals = cleanText(split.first)
    val place = cleanText(split.second)
    val fallbackDigits = if (place.lowercase(Locale.ROOT) == TO_RENAME) fallbackDigits(animals) else null
    val iso = isoDate(date)
    val normalized = when {
        animals.isEmpty() || place.isEmpty() ->
            "$iso ${truncateName(animals.ifEmpty { place }, MAX_INTERVENTION_NAME_LENGTH - ISO_DATE_LENGTH - 1)}"
        fallbackDigits != null -> fallbackName(iso, fallbackDigits.trimStart('0').ifEmpty { "1" })
        else -> normalizeInterventionName(date, animals, place) ?: "$iso $animals"
    }
    return ParsedInterventionName(date, animals, place, normalized, normalized == name, fallbackDigits != null)
}

/**
 * Date locale la plus fréquente parmi les dates de prise de vue, en millisecondes. Ignore les
 * dates absentes, antérieures à [MIN_PLAUSIBLE_YEAR] ou postérieures à [nowMs] de plus d'un jour
 * (horloge déréglée). Égalité : la plus récente. Aucune date exploitable : la date du jour.
 */
fun mostFrequentCaptureDate(captureTimes: Iterable<Long?>, nowMs: Long, zone: ZoneId): LocalDate {
    val counts = HashMap<LocalDate, Int>()
    for (time in captureTimes) {
        if (time == null || time > nowMs + DAY_MS) continue
        val date = localDateOf(time, zone)
        if (date.year >= MIN_PLAUSIBLE_YEAR) counts.merge(date, 1, Int::plus)
    }
    val best = counts.entries.maxWithOrNull(compareBy({ it.value }, { it.key }))
    return best?.key ?: localDateOf(nowMs, zone)
}

data class NearbyIntervention(
    val name: String,
    /** 0 pour la même date, 1 pour la veille, etc. */
    val daysBefore: Int,
    val parsed: ParsedInterventionName,
)

/**
 * Dossiers existants de la même date ou des [daysBack] jours précédents, du plus proche au plus
 * lointain, puis par nom. Les noms illisibles sont ignorés.
 */
fun findNearbyInterventions(existingNames: Iterable<String>, date: LocalDate, daysBack: Int = 3): List<NearbyIntervention> {
    isoDate(date)
    return existingNames.mapNotNull { name ->
        val parsed = parseInterventionName(name) ?: return@mapNotNull null
        val days = daysBetween(parsed.date, date)
        if (days in 0..daysBack) NearbyIntervention(name, days.toInt(), parsed) else null
    }.sortedWith(compareBy({ it.daysBefore }, { it.name }))
}

/** Sous-dossier source : saisie normalisée (« Drone M30T », « Kévin ») ou `ImportN - à renommer`. */
fun sourceFolderName(input: String, importNumber: Int): String {
    val cleaned = truncateName(cleanText(input), MAX_SOURCE_NAME_LENGTH)
    if (cleaned.isNotEmpty()) return cleaned
    require(importNumber >= 1) { "Numéro invalide : $importNumber" }
    return "Import$importNumber$SEPARATOR$TO_RENAME"
}

private val IMPORT_PATTERN = Regex("^import[$SPACES]*([0-9]+)(?![0-9a-z_])")

/** Prochain N pour `ImportN - à renommer` dans un dossier d'intervention. */
fun nextImportNumber(existingSourceNames: Iterable<String>): Int =
    nextNumber(existingSourceNames) { IMPORT_PATTERN.find(cleanText(it).lowercaseAscii())?.groupValues?.get(1) }

/** Dossier d'année : « 2026 » pour le 18 octobre 2026. */
fun yearFolder(date: LocalDate): String = isoDate(date).take(4)

/** Segments `ESAM/01 - Secours/<année>/<intervention>[/<source>]`. */
fun interventionPath(year: String, intervention: String, source: String? = null): List<String> {
    val segments = listOfNotNull(ROOT_FOLDER, RESCUE_FOLDER, year, intervention, source)
    for (segment in segments) {
        require(segment.isNotEmpty() && segment != "." && segment != ".." && segment.none { it == '/' || it == '\\' }) {
            "Segment de chemin invalide : « $segment »"
        }
    }
    return segments
}

/** Segments `ESAM/_systeme[/<nom>]`. */
fun systemPath(name: String? = null): List<String> = listOfNotNull(ROOT_FOLDER, SYSTEM_FOLDER, name)

data class FileNameParts(val base: String, /** Point compris, vide sans extension. */ val extension: String)

/** Extensions doubles traitées comme un tout : « archive.tar.gz » devient « archive_2.tar.gz ». */
private val DOUBLE_EXTENSIONS = listOf(".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst")

/** « DJI_0001.MP4 » donne « DJI_0001 » et « .MP4 ». */
fun splitExtension(name: String): FileNameParts {
    val lower = name.lowercase(Locale.ROOT)
    val double = DOUBLE_EXTENSIONS.find { lower.endsWith(it) && lower.length > it.length }
    if (double != null) return FileNameParts(name.dropLast(double.length), name.takeLast(double.length))
    val dot = name.lastIndexOf('.')
    // Pas d'extension pour « .fichier_cache » (point en tête) ni « nom. » (point final).
    if (dot <= 0 || dot == name.lastIndex) return FileNameParts(name, "")
    return FileNameParts(name.substring(0, dot), name.substring(dot))
}

/** Clé de comparaison de noms : exFAT ne distingue ni la casse ni les formes Unicode. */
fun nameKey(name: String): String = name.toNfc().lowercase(Locale.ROOT)

/**
 * Nom libre dans le dossier cible : « photo.jpg » s'il l'est, sinon « photo_2.jpg », puis
 * « photo_3.jpg ». Ne redonne jamais un nom existant, casse ignorée.
 */
fun resolveFileNameCollision(name: String, existingNames: Iterable<String>): String {
    val taken = existingNames.mapTo(HashSet(), ::nameKey)
    if (nameKey(name) !in taken) return name
    val (base, extension) = splitExtension(name)
    return generateSequence(2) { it + 1 }.map { fitName(base, "_$it$extension") }.first { nameKey(it) !in taken }
}

/** Longueur maximale d'un nom pour Android, en octets UTF-8. Au-delà, il le raccourcit sans le dire. */
const val MAX_NAME_BYTES = 255

/** [base] suivi de [ending], qui reste entier : seul [base] est raccourci si l'ensemble est trop long. */
fun fitName(base: String, ending: String): String {
    var kept = base
    while (kept.isNotEmpty() && (kept + ending).encodeToByteArray().size > MAX_NAME_BYTES) {
        kept = kept.substring(0, kept.offsetByCodePoints(kept.length, -1))
    }
    return kept + ending
}
