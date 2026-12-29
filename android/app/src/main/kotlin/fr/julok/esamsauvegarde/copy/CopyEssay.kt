package fr.julok.esamsauvegarde.copy

import android.content.Context

/** Commandes de l'essai de copie pour le reste de l'appli. */
object CopyEssay {
    /** Demande l'arrêt de la copie ou du contrôle en cours. Sans effet si rien n'est en cours. */
    @Suppress("UNUSED_PARAMETER") // Contexte prévu au contrat, comme pour l'envoi.
    fun cancel(context: Context) = CopyService.cancelCurrent()
}
