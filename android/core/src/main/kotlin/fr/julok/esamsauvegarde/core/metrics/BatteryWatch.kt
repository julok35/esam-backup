/* Alerte de batterie faible pendant un travail : une fois par palier, jamais en boucle. */
package fr.julok.esamsauvegarde.core.metrics

private val LEVELS = listOf(20, 10)

/** Vrai si le téléphone se vide et risque d'arrêter le travail en cours. Un état inconnu n'alerte pas. */
fun isBatteryLow(percent: Int?, charging: Boolean?): Boolean =
    percent != null && percent in 0..LEVELS.first() && charging == false

fun batteryWarning(percent: Int): String =
    "Batterie à $percent %, et le téléphone ne se recharge pas. Branchez une alimentation sur le hub : " +
        "le SSD et la carte s'arrêtent avec le téléphone."

class BatteryWatch {
    /** Plus bas palier déjà annoncé. */
    private var announced = Int.MAX_VALUE

    /** Phrase à annoncer avec un son, ou null. À appeler à chaque mesure. */
    fun check(percent: Int?, charging: Boolean?): String? {
        // Alimentation revenue : une nouvelle panne devra se signaler de nouveau.
        if (charging == true) announced = Int.MAX_VALUE
        if (percent == null || !isBatteryLow(percent, charging)) return null
        val level = LEVELS.last { percent <= it }
        if (level >= announced) return null
        announced = level
        return batteryWarning(percent)
    }
}
