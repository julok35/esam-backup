package fr.julok.esamsauvegarde.core.metrics

import java.math.BigDecimal
import java.math.RoundingMode

/*
 * Mise en forme en français, identique à celle de l'appli web (src/core/format.ts).
 * Unités décimales : 1 Go = 1 000 000 000 octets, comme sur l'étiquette des cartes.
 * Indépendant de la langue du téléphone.
 */

private val UNITS = listOf("Ko", "Mo", "Go", "To")

/** Virgule décimale, sans « ,0 » final : 1.25 avec 1 décimale donne « 1,3 ». */
fun formatDecimal(value: Double, decimals: Int): String {
    val fixed = BigDecimal(value).setScale(decimals, RoundingMode.HALF_UP).toPlainString()
    val trimmed = if (decimals > 0) fixed.trimEnd('0').trimEnd('.') else fixed
    return trimmed.replace('.', ',')
}

/** « 0 octet », « 999 octets », « 1,2 Go », « 512 Go ». */
fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "-"
    if (bytes < 1000) return "$bytes ${if (bytes > 1) "octets" else "octet"}"
    var value = bytes / 1000.0
    var index = 0
    while (value >= 1000 && index < UNITS.lastIndex) {
        value /= 1000
        index++
    }
    return "${formatDecimal(value, if (value < 100) 1 else 0)} ${UNITS[index]}"
}

/**
 * Espaces insécables là où le français l'exige : autour des guillemets, avant « : », « ? » et « % »,
 * et entre un nombre et son unité. Une ligne d'écran ne commence plus par un signe isolé.
 */
fun unbreakable(text: String): String = text
    .replace("« ", "«\u00A0")
    .replace(BEFORE_SIGN, "\u00A0$1")
    .replace(BEFORE_UNIT, "$1\u00A0$2")

private val BEFORE_SIGN = Regex(" ([»:;?!%])(?= |[.,)]|$)")
private val BEFORE_UNIT = Regex("(\\d) ([KMGT]o|octets?|s|min|h)\\b")

/** « 45 s », « 3 min 05 s », « 1 h 02 min ». */
fun formatDuration(ms: Long): String {
    if (ms < 0) return "-"
    val total = ms / 1000 + if (ms % 1000 >= 500) 1 else 0
    val hours = total / 3600
    val minutes = total % 3600 / 60
    val seconds = total % 60
    return when {
        hours > 0 -> "$hours h ${minutes.toString().padStart(2, '0')} min"
        minutes > 0 -> "$minutes min ${seconds.toString().padStart(2, '0')} s"
        else -> "$seconds s"
    }
}

/** « 85,3 Mo/s », ou « - » si la vitesse n'est pas connue. */
fun formatRate(bytesPerSecond: Double?): String {
    if (bytesPerSecond == null || !bytesPerSecond.isFinite() || bytesPerSecond < 0) return "-"
    val mo = bytesPerSecond / 1_000_000
    return "${formatDecimal(mo, if (mo < 100) 1 else 0)} Mo/s"
}

/** Pourcentage arrondi vers le bas : 100 seulement quand tout est passé. Null si le total est inconnu. */
fun percentDone(done: Long, total: Long): Int? {
    if (total <= 0) return null
    return (done.coerceIn(0, total).toDouble() / total * 100).toInt().let { if (done < total) it.coerceAtMost(99) else 100 }
}

/** Temps restant selon la vitesse récente, ou null si elle ne permet pas de le dire. */
fun remainingMs(done: Long, total: Long, bytesPerSecond: Double): Long? {
    if (total <= 0 || done > total || !bytesPerSecond.isFinite() || bytesPerSecond <= 0) return null
    return ((total - done) / bytesPerSecond * 1000).toLong()
}

/** « moins d'une minute », « 12 min », « 1 h 05 » : sans les secondes, qui changeraient sans cesse à l'écran. */
fun formatRemaining(ms: Long): String {
    val minutes = (ms.coerceAtLeast(0) + 30_000) / 60_000
    return when {
        minutes < 1 -> "moins d'une minute"
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')}"
    }
}

/**
 * Vitesse de toute l'opération : octets utiles des phases [counted], sur le temps actif de toutes les
 * phases. Sert au temps restant, qui sauterait à chaque passage de la copie à la relecture.
 */
fun overallSpeed(phases: List<PhaseStats>, counted: Set<Phase>): Double {
    val active = phases.filter { it.phase != Phase.WAITING }.sumOf { it.activeMs }
    val bytes = phases.filter { it.phase in counted }.sumOf { it.netBytes }
    return if (active > 0) bytes * 1000.0 / active else 0.0
}

fun phaseLabel(phase: Phase): String = when (phase) {
    Phase.COPY -> "Copie"
    Phase.VERIFY -> "Relecture de contrôle"
    Phase.HASH -> "Calcul d'empreinte"
    Phase.UPLOAD -> "Envoi"
    Phase.WAITING -> "Attente"
}

/** État thermique donné par Android (0 à 6), en mots. */
fun thermalLabel(status: Int?): String = when (status) {
    null -> "Inconnu"
    0 -> "Normal"
    1 -> "Chauffe légère"
    2 -> "Chauffe modérée"
    3 -> "Chauffe forte"
    4 -> "Chauffe critique"
    5 -> "Surchauffe"
    6 -> "Arrêt imminent"
    else -> "Inconnu"
}
