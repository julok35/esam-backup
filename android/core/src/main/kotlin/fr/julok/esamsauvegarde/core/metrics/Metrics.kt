package fr.julok.esamsauvegarde.core.metrics

/** Étapes d'un essai, distinguées sur la courbe car leurs vitesses n'ont rien à voir. */
enum class Phase { COPY, VERIFY, HASH, UPLOAD, WAITING }

/** État du téléphone au moment d'une mesure. */
data class DeviceState(
    /** Valeur de PowerManager.getCurrentThermalStatus(), de 0 (normal) à 6 (arrêt), ou null. */
    val thermalStatus: Int? = null,
    /** « Wi-Fi », « Données mobiles », « Autre », ou null si aucun réseau. */
    val network: String? = null,
    val screenOn: Boolean? = null,
    val charging: Boolean? = null,
    /** Niveau de la batterie, en pourcentage. */
    val battery: Int? = null,
)

/** Une mesure, une par seconde au plus. */
data class Sample(
    /** Millisecondes depuis le début de l'essai (horloge monotone). */
    val elapsedMs: Long,
    val phase: Phase,
    /** Octets cumulés dans la phase en cours. */
    val phaseBytes: Long,
    /** Vitesse depuis la mesure précédente, en octets par seconde. */
    val bytesPerSecond: Double,
    val device: DeviceState,
)

/** Reçoit la progression du moteur de copie ou d'envoi. Appelé souvent : doit rendre la main aussitôt. */
fun interface ProgressListener {
    /** [bytesDone] : cumul dans la phase, qui peut reculer après une reprise. */
    fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long)
}
