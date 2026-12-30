package fr.julok.esamsauvegarde.core.index

import fr.julok.esamsauvegarde.core.naming.nameKey
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.abs

/*
 * Index des empreintes : tout ce qui est stocké sur le SSD, une entrée par fichier copié.
 * Même fichier et même format que l'appli web (src/core/media-index.ts).
 */

const val INDEX_VERSION = 1
const val INDEX_FILE_NAME = "index-empreintes.json"

/** Écart accepté sur la date de modification : exFAT a une résolution de 2 s. */
const val DEFAULT_MTIME_TOLERANCE_MS = 2000L

/** Plus grand entier exact en JavaScript : au-delà, l'appli web ne relirait pas la taille. */
internal const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

data class IndexEntry(
    /** SHA-256 en hexadécimal minuscule (64 caractères). */
    val sha256: String,
    val size: Long,
    /** Nom d'origine sur la source, même si le fichier a été suffixé à la copie. */
    val name: String,
    /** Date de modification d'origine, en millisecondes. */
    val mtime: Long,
    /** Emplacement réel, relatif au dossier ESAM (« 01 - Secours/2026/.../DJI_0001.JPG »). */
    val path: String,
    /** Nom du sous-dossier source (« Drone M30T »). */
    val source: String,
    /** Nom du dossier d'intervention. */
    val intervention: String,
    /** Instant de la copie, ISO 8601. */
    val importedAt: String,
    /** Identifiant de la carte d'origine, si connu. */
    val cardId: String? = null,
    /**
     * Nombre de morceaux d'un fichier découpé par l'appli web, null pour un fichier entier.
     * [sha256] et [size] décrivent toujours le fichier complet. Voir [storedPaths].
     */
    val parts: Int? = null,
    /**
     * Chemin du fichier sur sa carte. Avec [cardId], il dit de quel fichier précis vient cette copie : un nom, une
     * taille et une date se retrouvent sur plusieurs cartes et dans plusieurs dossiers. Null : version plus ancienne.
     */
    val cardPath: String? = null,
)

/** Nom du morceau [n], à partir de 1 : « DJI_0001.MP4.001 ». */
fun partName(name: String, n: Int): String = "$name.${n.toString().padStart(3, '0')}"

/** Fichiers réellement présents sur le SSD pour une entrée : un seul, ou ses morceaux dans l'ordre. */
fun storedPaths(entry: IndexEntry): List<String> =
    entry.parts?.let { count -> List(count) { partName(entry.path, it + 1) } } ?: listOf(entry.path)

/**
 * Index immuable. Les recherches passent par des tables construites à la première demande :
 * [entries] ne doit donc plus changer ensuite.
 */
data class MediaIndex(val entries: List<IndexEntry> = emptyList()) {
    private val entriesBySha by lazy { entries.groupBy { it.sha256 } }
    private val entriesByNameAndSize by lazy { entries.groupBy { it.name to it.size } }

    /** Toutes les entrées de ce contenu, qui peut exister à plusieurs endroits. */
    fun bySha(sha256: String): List<IndexEntry> = entriesBySha[sha256.lowercase(Locale.ROOT)].orEmpty()

    /** Entrées de mêmes nom exact, taille et date de modification, à [toleranceMs] près. */
    fun quickMatches(name: String, size: Long, mtime: Long, toleranceMs: Long = DEFAULT_MTIME_TOLERANCE_MS): List<IndexEntry> =
        byNameAndSize(name, size).filter { sameMtime(it.mtime, mtime, toleranceMs) }

    internal fun byNameAndSize(name: String, size: Long): List<IndexEntry> = entriesByNameAndSize[name to size].orEmpty()
}

/** Faux si cette copie vient d'un autre fichier de la carte. Une entrée d'une version plus ancienne ne le dit pas. */
internal fun IndexEntry.canComeFrom(path: String?, mtime: Long?) = cardPath == null || cardPath == path && this.mtime == mtime

/** En nombres à virgule : une date absurde ne doit pas déborder et passer pour identique. */
internal fun sameMtime(first: Long, second: Long, toleranceMs: Long) = abs(first.toDouble() - second.toDouble()) <= toleranceMs

enum class IndexProblem {
    /** Entrée à ajouter incomplète ou incohérente. */
    INVALID_ENTRY,

    /** Fichier d'index abîmé ou d'une version inconnue. */
    INVALID_INDEX,
}

/** [message] précise le détail pour le journal, [userMessage] est affiché tel quel. */
class IndexException(val problem: IndexProblem, detail: String, cause: Throwable? = null) : Exception(detail, cause) {
    val userMessage: String
        get() = when (problem) {
            IndexProblem.INVALID_ENTRY ->
                "Une information enregistrée est incomplète. Réessayez ; si le problème revient, relancez une vérification complète."
            IndexProblem.INVALID_INDEX ->
                "Le fichier d'index des sauvegardes est abîmé. Les médias du SSD ne sont pas touchés : relancez une vérification " +
                    "complète pour reconstruire l'index."
        }
}

/** Raison du refus d'une entrée, ou null si elle est valide. */
internal fun entryProblem(entry: IndexEntry): String? = when {
    entry.sha256.length != 64 || entry.sha256.any { it !in '0'..'9' && it !in 'a'..'f' } -> "empreinte invalide"
    entry.size !in 0..MAX_SAFE_INTEGER -> "taille invalide"
    entry.name.isEmpty() -> "nom manquant"
    entry.path.isEmpty() -> "emplacement manquant"
    !isIsoInstant(entry.importedAt) -> "date d'import invalide"
    entry.parts != null && entry.parts < 1 -> "nombre de morceaux invalide"
    else -> null
}

/** Date ISO 8601, avec ou sans heure, avec ou sans fuseau. */
private fun isIsoInstant(text: String): Boolean =
    parses { OffsetDateTime.parse(text) } || parses { LocalDateTime.parse(text) } || parses { LocalDate.parse(text) }

private inline fun parses(parse: () -> Any): Boolean = try {
    parse()
    true
} catch (_: DateTimeParseException) {
    false
}

/**
 * Nouvel index avec cette entrée en plus. La même empreinte au même emplacement n'est pas ajoutée
 * deux fois. Lève [IndexException] si l'entrée est invalide.
 */
fun addEntry(index: MediaIndex, entry: IndexEntry): MediaIndex {
    val checked = entry.copy(sha256 = entry.sha256.lowercase(Locale.ROOT))
    entryProblem(checked)?.let { throw IndexException(IndexProblem.INVALID_ENTRY, "entrée : $it") }
    val key = nameKey(checked.path)
    if (index.entries.any { it.sha256 == checked.sha256 && nameKey(it.path) == key }) return index
    return MediaIndex(index.entries + checked)
}

/**
 * Union sans doublon de deux index (même empreinte au même emplacement). En cas de conflit,
 * l'entrée de [a] est gardée.
 */
fun mergeIndexes(a: MediaIndex, b: MediaIndex): MediaIndex =
    MediaIndex((a.entries + b.entries).distinctBy { it.sha256 to nameKey(it.path) })

/**
 * Index sans les emplacements auxquels il donne plusieurs contenus : un seul peut être vrai, et rien ne dit
 * lequel. Le fichier concerné sera relu au lieu d'être cru.
 */
fun withoutConflicts(index: MediaIndex): MediaIndex {
    val conflicts = index.entries.groupBy { nameKey(it.path) }.filterValues { same -> same.distinctBy { it.sha256 }.size > 1 }.keys
    return if (conflicts.isEmpty()) index else MediaIndex(index.entries.filterNot { nameKey(it.path) in conflicts })
}
