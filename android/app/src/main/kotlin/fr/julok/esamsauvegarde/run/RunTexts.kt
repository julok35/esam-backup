package fr.julok.esamsauvegarde.run

import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.formatRate
import fr.julok.esamsauvegarde.core.metrics.percentDone

/*
 * Textes communs à l'écran, aux notifications et à la liste des journaux.
 * Le mot « réussi » n'existe que pour RunOutcome.VERIFIED.
 */

/** Phase qui compte pour comparer deux essais. */
val RunKind.mainPhase: Phase get() = if (this == RunKind.COPY) Phase.COPY else Phase.UPLOAD

val RunKind.label: String get() = if (this == RunKind.COPY) "Essai B : SSD" else "Essai A : Drive"

fun outcomeLabel(outcome: RunOutcome): String = when (outcome) {
    RunOutcome.VERIFIED -> "Essai réussi"
    RunOutcome.MATCH_UNPROVEN -> "Copie identique, preuve incomplète"
    RunOutcome.SENT_UNVERIFIED -> "Transfert terminé, non vérifié"
    RunOutcome.INTERRUPTED -> "Essai interrompu"
    RunOutcome.CANCELLED -> "Essai arrêté"
    RunOutcome.FAILED -> "Échec de l'essai"
}

/** Ce qui manque pour parler de réussite, ou null si l'issue se suffit à elle-même. */
fun outcomeGap(outcome: RunOutcome): String? = when (outcome) {
    RunOutcome.MATCH_UNPROVEN ->
        "Il manque la preuve que la relecture vient bien du SSD, et non de la mémoire du téléphone."
    RunOutcome.SENT_UNVERIFIED ->
        "Il manque la vérification : l'empreinte du fichier arrivé n'a pas été comparée à celle de l'original."
    else -> null
}

/** « 42 %, 2,1 Go sur 5 Go, 85,3 Mo/s ». */
fun progressText(state: RunState): String = listOfNotNull(
    percentDone(state.bytesDone, state.bytesTotal)?.let { "$it %" },
    if (state.bytesTotal > 0) "${formatBytes(state.bytesDone)} sur ${formatBytes(state.bytesTotal)}" else null,
    formatRate(state.currentSpeed),
).joinToString(", ")
