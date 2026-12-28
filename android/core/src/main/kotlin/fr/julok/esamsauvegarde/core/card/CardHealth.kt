package fr.julok.esamsauvegarde.core.card

data class HealthThresholds(
    /** Nombre de sauvegardes récentes examinées. */
    val window: Int = 3,
    /** Alerte si la vitesse médiane récente est sous cette part de la médiane d'avant. */
    val rateRatio: Double = 0.6,
    /** Sauvegardes plus petites ignorées pour la vitesse : mesure peu fiable. */
    val minBytesForRate: Long = 100_000_000,
    /** Nombre minimal de sauvegardes antérieures pour établir la médiane d'avant. */
    val minHistory: Int = 3,
)

enum class HealthReason(val userMessage: String) {
    READ_ERRORS_RISING(
        "Les erreurs de lecture augmentent à chaque import : copiez vite les médias et remplacez cette carte.",
    ),
    RATE_DROP("La carte est devenue nettement plus lente : elle s'use peut-être. Prévoyez de la remplacer."),
}

data class HealthAssessment(
    val reasons: List<HealthReason>,
    val importCount: Int,
    val totalReadErrors: Int,
    /** Vitesse médiane des sauvegardes antérieures aux récentes, en octets par seconde. */
    val historicalMedianRate: Double?,
    /** Vitesse médiane des sauvegardes récentes, en octets par seconde. */
    val recentMedianRate: Double?,
) {
    val isAlert: Boolean get() = reasons.isNotEmpty()
}

/**
 * Santé d'une carte d'après ses sauvegardes : alerte si les erreurs de lecture augmentent à
 * chacune des dernières (0, 2, 5), ou si la vitesse chute par rapport aux précédentes.
 */
fun assessCardHealth(card: CardRecord, thresholds: HealthThresholds = HealthThresholds()): HealthAssessment {
    val (window, rateRatio, minBytes, minHistory) = thresholds
    val history = card.history
    val recent = history.takeLast(window)
    val recentRates = rates(recent, minBytes)
    val olderRates = rates(history.dropLast(window), minBytes)
    val recentMedian = median(recentRates)
    val historicalMedian = median(olderRates)

    val errorsRising = window >= 2 && recent.size == window && recent.zipWithNext().all { (a, b) -> b.readErrors > a.readErrors }
    val rateDrop = recentMedian != null && historicalMedian != null &&
        olderRates.size >= minHistory &&
        recentRates.size >= minOf(window, 2) &&
        recentMedian < rateRatio * historicalMedian

    return HealthAssessment(
        reasons = listOfNotNull(
            HealthReason.READ_ERRORS_RISING.takeIf { errorsRising },
            HealthReason.RATE_DROP.takeIf { rateDrop },
        ),
        importCount = history.size,
        totalReadErrors = history.sumOf { it.readErrors },
        historicalMedianRate = historicalMedian,
        recentMedianRate = recentMedian,
    )
}

private fun rates(list: List<ImportStats>, minBytes: Long): List<Double> =
    list.filter { it.bytes >= minBytes && it.bytes >= 0 && it.durationMs > 0 }.map { it.bytes * 1000.0 / it.durationMs }

internal fun median(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
}
