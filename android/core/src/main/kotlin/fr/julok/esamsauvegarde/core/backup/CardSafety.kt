package fr.julok.esamsauvegarde.core.backup

/** Bilan d'une carte après la sauvegarde, puis après l'envoi. Dit quand la carte peut être formatée. */
data class CardSafety(
    /** Tous les fichiers de la carte sont sur le SSD, vérifiés. */
    val complete: Boolean,
    /** Fichiers de la carte présents et vérifiés sur le SSD. */
    val saved: Int,
    /** Parmi eux, ceux d'autres interventions, qu'aucun envoi vérifié ne couvre. */
    val older: Int = 0,
    /** Fichiers à envoyer dans cette opération. Zéro pour une sauvegarde seule. */
    val toSend: Int = 0,
    /** Arrivés dans Drive avec la même empreinte. */
    val sent: Int = 0,
    val sendFailed: Int = 0,
) {
    /** Copies vérifiées de toute la carte : aucune, une (SSD), ou deux (SSD et Drive). */
    val copies: Int
        get() = when {
            !complete || saved == 0 -> 0
            toSend > 0 && sent == toSend && older == 0 -> 2
            else -> 1
        }

    val advice: String
        get() = when (copies) {
            0 -> "Ne pas formater la carte : la sauvegarde n'est pas complète."
            1 ->
                if (toSend > 0 && sent == toSend) {
                    "Ne pas formater la carte : ${files(older)} d'autres interventions ${if (older > 1) "n'ont" else "n'a"} " +
                        "qu'une copie vérifiée, sur le SSD."
                } else {
                    "Ne pas formater la carte : une seule copie vérifiée, sur le SSD."
                }
            else -> "Deux copies vérifiées, SSD et Drive : la carte peut être formatée dans l'appareil."
        }

    /** Bilan commun, une fois l'envoi terminé. */
    val message: String
        get() = "${files(saved)} ${plural(saved, "sauvegardé et vérifié", "sauvegardés et vérifiés")}, " +
            "$sent ${plural(sent, "envoyé et vérifié", "envoyés et vérifiés")}, " +
            "$sendFailed ${plural(sendFailed, "échec", "échecs")}. $advice"

    private fun files(n: Int) = "$n ${plural(n, "fichier", "fichiers")}"

    private fun plural(n: Int, one: String, many: String) = if (n > 1) many else one
}
