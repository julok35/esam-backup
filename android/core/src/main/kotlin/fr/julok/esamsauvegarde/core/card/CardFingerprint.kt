package fr.julok.esamsauvegarde.core.card

import fr.julok.esamsauvegarde.core.naming.appendJsonString
import fr.julok.esamsauvegarde.core.naming.toNfc
import fr.julok.esamsauvegarde.core.naming.trimWeb
import java.util.Locale
import kotlin.math.ceil

/*
 * Reconnaissance des cartes sans rien écrire dessus, identique à l'appli web (src/core/card.ts).
 *
 * L'identifiant résume le nom du volume et les fichiers les plus anciens (nom, taille, date à la
 * seconde). Il est stable et rapide, mais ce n'est pas un contrôle d'intégrité : les médias, eux,
 * sont vérifiés en SHA-256.
 */

data class CardFile(
    val name: String,
    val size: Long,
    /** Date de modification, en millisecondes. */
    val mtime: Long,
)

data class CardFingerprint(
    /** « carte-<16 caractères hexadécimaux> ». */
    val id: String,
    val volumeName: String,
    val oldestFiles: List<CardFile>,
)

const val DEFAULT_OLDEST_COUNT = 10
private const val FINGERPRINT_VERSION = 1
private const val DEFAULT_MIN_COMMON = 7
private const val MIN_COMMON_RATIO = 0.7

/** Les [n] fichiers les plus anciens, triés par date, puis nom, puis taille. */
fun selectOldestFiles(files: List<CardFile>, n: Int = DEFAULT_OLDEST_COUNT): List<CardFile> =
    files.sortedWith(compareBy({ it.mtime }, { it.name }, { it.size })).take(n.coerceAtLeast(0))

/** FNV-1a 64 bits du texte en UTF-8, en 16 caractères hexadécimaux. */
internal fun fnv1a64(text: String): String {
    var hash = 0xcbf29ce484222325uL
    for (byte in text.encodeToByteArray()) hash = (hash xor byte.toUByte().toULong()) * 0x100000001b3uL
    return hash.toString(16).padStart(16, '0')
}

private fun normalizeVolumeName(name: String) = name.toNfc().trimWeb()

private fun seconds(mtime: Long) = Math.floorDiv(mtime, 1000L)

/** Texte résumé par l'identifiant. Doit rester identique à celui de l'appli web, au caractère près. */
internal fun canonicalFingerprintText(volumeName: String, oldestFiles: List<CardFile>): String = buildString {
    append("{\"v\":").append(FINGERPRINT_VERSION).append(",\"volume\":").appendJsonString(normalizeVolumeName(volumeName))
    append(",\"files\":[")
    selectOldestFiles(oldestFiles, oldestFiles.size).forEachIndexed { i, file ->
        if (i > 0) append(',')
        append('[').appendJsonString(file.name).append(',').append(file.size).append(',').append(seconds(file.mtime)).append(']')
    }
    append("]}")
}

/** Empreinte d'une carte. [files] peut être la liste complète : seuls les [count] plus anciens comptent. */
fun cardFingerprint(volumeName: String, files: List<CardFile>, count: Int = DEFAULT_OLDEST_COUNT): CardFingerprint {
    val oldestFiles = selectOldestFiles(files, count)
    return CardFingerprint(
        id = "carte-" + fnv1a64(canonicalFingerprintText(volumeName, oldestFiles)),
        volumeName = normalizeVolumeName(volumeName),
        oldestFiles = oldestFiles,
    )
}

/** Tout ce qui porte l'empreinte d'une carte déjà vue. */
interface KnownCard {
    val fingerprint: CardFingerprint
}

enum class CardMatchKind { EXACT, TOLERANT }

data class CardMatch<out T : KnownCard>(
    val card: T,
    val kind: CardMatchKind,
    /** 1 pour une correspondance exacte, sinon la part des anciens fichiers retrouvés. */
    val score: Double,
    val commonFiles: Int,
)

/**
 * Retrouve une carte connue. D'abord la même empreinte, sinon le même nom de volume (casse
 * ignorée) et au moins [minCommon] anciens fichiers identiques : une carte dont on a supprimé
 * quelques fichiers reste reconnue. Pour une carte connue de moins de 10 fichiers, 70 % suffisent.
 * Une carte vide ne correspond à aucune.
 */
fun <T : KnownCard> matchCard(knownCards: List<T>, candidate: CardFingerprint, minCommon: Int = DEFAULT_MIN_COMMON): CardMatch<T>? {
    if (candidate.oldestFiles.isEmpty()) return null
    knownCards.find { it.fingerprint.id == candidate.id }
        ?.let { return CardMatch(it, CardMatchKind.EXACT, 1.0, candidate.oldestFiles.size) }

    val volume = candidate.volumeName.lowercase(Locale.ROOT)
    val candidateKeys = candidate.oldestFiles.mapTo(HashSet(), ::fileKey)
    return knownCards.mapNotNull { card ->
        val known = card.fingerprint
        if (known.volumeName.lowercase(Locale.ROOT) != volume || known.oldestFiles.isEmpty()) return@mapNotNull null
        val common = known.oldestFiles.count { fileKey(it) in candidateKeys }
        val required = minOf(minCommon, ceil(MIN_COMMON_RATIO * known.oldestFiles.size).toInt()).coerceAtLeast(1)
        if (common < required) return@mapNotNull null
        val score = common.toDouble() / maxOf(known.oldestFiles.size, candidate.oldestFiles.size)
        CardMatch(card, CardMatchKind.TOLERANT, score, common)
    }.maxByOrNull { it.score }
}

private fun fileKey(file: CardFile) = Triple(file.name, file.size, seconds(file.mtime))
