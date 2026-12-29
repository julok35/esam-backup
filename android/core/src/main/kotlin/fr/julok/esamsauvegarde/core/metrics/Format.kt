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
