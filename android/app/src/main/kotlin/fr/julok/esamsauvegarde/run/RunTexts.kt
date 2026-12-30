package fr.julok.esamsauvegarde.run

import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.formatRate
import fr.julok.esamsauvegarde.core.metrics.formatRemaining
import fr.julok.esamsauvegarde.core.metrics.percentDone

/*
 * Textes communs à l'écran, aux notifications et à la liste des journaux.
 * Le mot « réussi » n'existe que pour RunOutcome.VERIFIED.
 */

/** Phase qui compte pour comparer deux essais. */
val RunKind.mainPhase: Phase get() = if (this == RunKind.COPY || this == RunKind.BACKUP) Phase.COPY else Phase.UPLOAD

val RunKind.label: String
    get() = when (this) {
        RunKind.COPY -> "Essai B : SSD"
        RunKind.UPLOAD -> "Essai A : Drive"
        RunKind.QUEUE -> "Envoi vers Drive"
        RunKind.BACKUP -> "Sauvegarde de la carte"
    }

/** Essai du lot 1, par opposition à l'usage normal de l'appli. */
val RunKind.isEssay: Boolean get() = this == RunKind.COPY || this == RunKind.UPLOAD

/** [kind] : la copie d'une carte sur le SSD n'est que la première des deux copies. Elle ne se présente donc jamais comme une réussite entière. */
fun outcomeLabel(outcome: RunOutcome, kind: RunKind? = null): String = when (outcome) {
    RunOutcome.VERIFIED -> if (kind == RunKind.BACKUP) "Copiée sur le SSD et vérifiée" else "Réussi et vérifié"
    RunOutcome.MATCH_UNPROVEN -> "Copie identique, preuve incomplète"
    RunOutcome.SENT_UNVERIFIED -> "Transfert terminé, non vérifié"
    RunOutcome.PARTIAL -> "Terminé avec des échecs"
    RunOutcome.INTERRUPTED -> "Interrompu"
    RunOutcome.CANCELLED -> "Arrêté"
    RunOutcome.FAILED -> "Échec"
}

/** Ce qui manque pour parler de réussite, ou null si l'issue se suffit à elle-même. */
fun outcomeGap(outcome: RunOutcome): String? = when (outcome) {
    RunOutcome.MATCH_UNPROVEN ->
        "Il manque la preuve que la relecture vient bien du SSD, et non de la mémoire du téléphone."
    RunOutcome.SENT_UNVERIFIED ->
        "Il manque la vérification : l'empreinte du fichier arrivé n'a pas été comparée à celle de l'original."
    else -> null
}

/**
 * Temps restant de toute l'opération. Un seul calcul pour l'écran, l'en-tête de la file et la notification
 * ([remaining], vitesse des dernières minutes) : deux durées différentes côte à côte ne se croient plus.
 */
val RunState.timeLeft: Long?
    get() = remaining

/** « 42 %, 2,1 Go sur 5 Go, 85,3 Mo/s ». Le temps restant vient en premier : une notification repliée coupe la fin. */
fun progressText(state: RunState): String = state.overall?.let {
    val left = state.timeLeft?.let { ms -> "Reste ${formatRemaining(ms)} - " }.orEmpty()
    "$left${it.text}, ${formatRate(state.currentSpeed)}"
} ?: listOfNotNull(
    percentDone(state.bytesDone, state.bytesTotal)?.let { "$it %" },
    if (state.bytesTotal > 0) "${formatBytes(state.bytesDone)} sur ${formatBytes(state.bytesTotal)}" else null,
    formatRate(state.currentSpeed),
).joinToString(", ")

/**
 * Phrase écrite à la fin d'un travail, relue plus tard ou sur l'écran verrouillé. Elle ne dit rien de la carte branchée
 * à ce moment-là : seul le bilan de l'onglet Carte, carte relue, peut autoriser à formater.
 */
fun withoutFormatPermission(text: String): String = text.replace(
    FORMAT_PERMISSION, "Deux copies vérifiées ce jour-là, SSD et Drive. Rebranchez la carte avant de la formater : elle a pu resservir.",
)

/** Titre de la notification de fin, souvent lu seul, téléphone verrouillé. [message] : phrase du moteur, seule à savoir si Drive a tout confirmé. */
internal fun finishedTitle(outcome: RunOutcome, kind: RunKind, message: String): String = when {
    outcome != RunOutcome.VERIFIED || kind != RunKind.BACKUP -> outcomeLabel(outcome, kind)
    FORMAT_PERMISSION in message -> "Deux copies vérifiées. Ouvrez l'appli avant de formater."
    else -> "Copie sur le SSD terminée. Ne pas formater."
}

private val FORMAT_PERMISSION = Regex("Deux copies vérifiées, SSD et Drive : la carte peut être formatée[^.\\n]*\\.?")
