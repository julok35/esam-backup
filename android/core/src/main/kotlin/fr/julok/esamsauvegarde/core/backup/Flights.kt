package fr.julok.esamsauvegarde.core.backup

/**
 * Vols DJI : un vol donne une vidéo par caméra, chacune avec son fichier annexe
 * (« DJI_20261018140321_0012_W.MP4 » : W grand angle, Z zoom, T thermique, S écran).
 */
object Flights {
    private val DJI_NAME = Regex("DJI_(\\d{4})(\\d{2})(\\d{2})(\\d{2})(\\d{2})\\d{2}_(\\d{4})_.+", RegexOption.IGNORE_CASE)

    /** Nomme chaque vol dont une partie des fichiers manque à l'arrivée. */
    fun incomplete(missing: Collection<String>): List<String> =
        missing.mapNotNull { name -> DJI_NAME.matchEntire(name)?.let { it to name } }
            .groupBy({ (match, _) ->
                val (year, month, day, hour, minute, number) = match.destructured
                "Vol $number du $day/$month/$year à $hour h $minute"
            }, { it.second })
            .map { (flight, names) -> "$flight : il manque ${names.sorted().joinToString(", ")}" }
}
