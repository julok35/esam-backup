// Boutons de la notification d'envoi, sans ouvrir l'appli. Rien ici ne touche à la carte ni au SSD.
package fr.julok.esamsauvegarde.send

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/** Transmet l'ordre à [SendModel], qui regarde où en est vraiment l'envoi avant d'agir : la notification a pu vieillir. */
class SendOrderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        // Null hors d'Android réel. Sans cette attente, l'appli fermée pourrait être arrêtée avant d'avoir obéi.
        val pending: PendingResult? = goAsync()
        val answered = AtomicBoolean()
        val finish = { if (answered.compareAndSet(false, true)) pending?.finish() }
        // Au-delà de 10 secondes, Android jugerait l'appli bloquée. L'ordre, lui, continue.
        Handler(Looper.getMainLooper()).postDelayed({ finish() }, ANSWER_MS)
        when (intent.action) {
            PAUSE -> SendModel.pauseFromNotification(app) { finish() }
            RESUME -> SendModel.resumeFromNotification(app) { finish() }
            // Redémarrage ou mise à jour : jamais de reprise ici, la pause reste.
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> SendModel.remindPause(app) { finish() }
            else -> finish()
        }
    }

    companion object {
        private const val ANSWER_MS = 8_000L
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
