package fr.julok.esamsauvegarde.run

import android.app.Notification
import android.content.Context

/** Notifications des essais. Appeler [ensureChannels] avant toute autre méthode. */
object RunNotifications {
    const val COPY_ID = 1
    const val UPLOAD_ID = 2
    const val FINISHED_ID = 3

    fun ensureChannels(context: Context): Unit = TODO("Écrit par le lot mesures et journal")

    /** Notification silencieuse et permanente d'un essai en cours. [state] null : préparation. */
    fun ongoing(context: Context, title: String, state: RunState?): Notification =
        TODO("Écrit par le lot mesures et journal")

    /** Notification sonore de fin, ou d'action indispensable. */
    fun finished(context: Context, state: RunState): Unit = TODO("Écrit par le lot mesures et journal")
}
