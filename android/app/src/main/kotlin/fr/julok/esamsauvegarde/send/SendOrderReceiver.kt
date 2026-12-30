// Boutons de la notification d'envoi, sans ouvrir l'appli. Rien ici ne touche à la carte ni au SSD.
package fr.julok.esamsauvegarde.send

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Transmet l'ordre à [SendModel], qui regarde où en est vraiment l'envoi avant d'agir : la notification a pu vieillir. */
class SendOrderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        // Null hors d'Android réel. Sans cette attente, l'appli fermée pourrait être arrêtée avant d'avoir obéi.
        val pending: PendingResult? = goAsync()
        when (intent.action) {
            PAUSE -> SendModel.pauseFromNotification(app) { pending?.finish() }
            RESUME -> SendModel.resumeFromNotification(app) { pending?.finish() }
            else -> pending?.finish()
        }
    }

    companion object {
        private const val PAUSE = "fr.julok.esamsauvegarde.send.PAUSE"
        private const val RESUME = "fr.julok.esamsauvegarde.send.RESUME"

        internal fun pause(context: Context) = action(context, PAUSE, "Mettre en pause")
        internal fun resume(context: Context) = action(context, RESUME, "Reprendre")

        private fun action(context: Context, order: String, label: String): Notification.Action = Notification.Action.Builder(
            null, label,
            PendingIntent.getBroadcast(
                context, 0, Intent(context, SendOrderReceiver::class.java).setAction(order),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        ).build()
    }
}
