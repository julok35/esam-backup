package fr.julok.esamsauvegarde.run

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.toArgb
import fr.julok.esamsauvegarde.MainActivity
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.journal.Redactor
import fr.julok.esamsauvegarde.core.metrics.percentDone
import fr.julok.esamsauvegarde.core.metrics.phaseLabel
import fr.julok.esamsauvegarde.ui.EsamBrand

/** Notifications des essais. Appeler [ensureChannels] avant toute autre méthode. */
object RunNotifications {
    const val COPY_ID = 1
    const val UPLOAD_ID = 2
    private const val FINISHED_ID = 3
    const val QUEUE_ID = 4

    /** À part : la fin de l'envoi n'efface pas celle d'une copie qui avançait en même temps. */
    private const val SEND_FINISHED_ID = 5

    /** À part aussi : la fin d'un travail ne doit pas la cacher. */
    const val BATTERY_ID = 6

    /** À part : Android retire celle de l'envoi quand il s'arrête. */
    const val PAUSED_ID = 7

    private const val ONGOING_CHANNEL = "essai_en_cours"
    private const val FINISHED_CHANNEL = "essai_termine"

    fun ensureChannels(context: Context) {
        manager(context).createNotificationChannels(
            listOf(
                NotificationChannel(ONGOING_CHANNEL, "Travail en cours", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Avancement et vitesse, sans son."
                    setShowBadge(false)
                },
                NotificationChannel(FINISHED_CHANNEL, "Fin ou action nécessaire", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Résultat, ou action nécessaire, avec un son."
                    enableVibration(true)
                },
            ),
        )
    }

    /** Notification silencieuse et permanente d'un essai en cours. [state] null : préparation. */
    fun ongoing(context: Context, title: String, state: RunState?, action: Notification.Action? = null): Notification {
        val builder = builder(context, ONGOING_CHANNEL)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        action?.let(builder::addAction)
        if (state == null) return builder.setContentText("Préparation").setProgress(0, 0, true).build()

        val percent = state.overall?.let { percentDone(it.bytesDone, it.bytesTotal) }
            ?: percentDone(state.bytesDone, state.bytesTotal)
        return builder
            .setContentText(progressText(state))
            // Le temps restant est déjà en tête du texte : une seule durée par notification.
            .setSubText(phaseLabel(state.phase))
            .setProgress(100, percent ?: 0, percent == null)
            .build()
    }

    /** Notification sonore de fin, ou d'action indispensable. */
    fun finished(context: Context, state: RunState) {
        val outcome = state.outcome
        val text = listOfNotNull(state.message.takeIf(String::isNotBlank), outcome?.let(::outcomeGap)).distinct().joinToString("\n")
            .let(::withoutFormatPermission).let(Redactor::text)
        val notification = builder(context, FINISHED_CHANNEL)
            .setContentTitle(if (outcome == null) "Action nécessaire" else finishedTitle(outcome, state.kind, state.message))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSubText(state.kind.label)
            .setAutoCancel(true)
            .build()
        // Sans l'accord de l'utilisateur, Android ignore la notification : l'écran reste la référence.
        manager(context).notify(state.kind.lane.finishedId, notification)
    }

    /** Batterie faible sans alimentation : avec un son, car le travail va s'arrêter. */
    fun batteryLow(context: Context, text: String) = manager(context).notify(
        BATTERY_ID,
        builder(context, FINISHED_CHANNEL)
            .setContentTitle("Batterie faible")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build(),
    )

    fun clearBattery(context: Context) = manager(context).cancel(BATTERY_ID)

    /** Envoi en pause, sans son : Julok vient de le demander. [resume] null si un appui ici ne peut pas le faire repartir. */
    fun paused(context: Context, text: String, resume: Notification.Action?, title: String = "Envoi en pause") {
        // Un ordre reçu appli fermée passe ici avant tout écran.
        ensureChannels(context)
        val shown = Redactor.text(text)
        val builder = builder(context, ONGOING_CHANNEL)
            .setContentTitle(title)
            .setContentText(shown)
            .setStyle(Notification.BigTextStyle().bigText(shown))
            .setShowWhen(false)
        resume?.let(builder::addAction)
        manager(context).notify(PAUSED_ID, builder.build())
    }

    fun clearPaused(context: Context) = manager(context).cancel(PAUSED_ID)

    /** Prévient avec un son qu'il faut faire quelque chose, sans que le travail soit terminé. */
    fun actionNeeded(context: Context, kind: RunKind, message: String) {
        // Lisible écran verrouillé : mêmes règles que le journal.
        val text = Redactor.text(message)
        val notification = builder(context, FINISHED_CHANNEL)
            .setContentTitle("Action nécessaire")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSubText(kind.label)
            .setAutoCancel(true)
            .build()
        manager(context).notify(kind.lane.finishedId, notification)
    }

    /** [lane] : ne retire que ce qui la concerne, quand l'autre travaille aussi. */
    fun clearFinished(context: Context, lane: Lane? = null) =
        Lane.entries.filter { lane == null || it == lane }.forEach { manager(context).cancel(it.finishedId) }

    private val Lane.finishedId: Int get() = if (this == Lane.COPY) FINISHED_ID else SEND_FINISHED_ID

    private fun builder(context: Context, channel: String): Notification.Builder {
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(EsamBrand.glacier.toArgb())
            .setContentIntent(open)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
