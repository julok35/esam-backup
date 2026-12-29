package fr.julok.esamsauvegarde.run

import android.content.Context
import fr.julok.esamsauvegarde.core.metrics.BatteryWatch

/** Une seule surveillance pour la copie et l'envoi : ensemble, ils ne sonnent pas deux fois. */
internal object BatteryAlert {
    private var watch = BatteryWatch()
    private var shown = false

    /** Nouveau travail : une batterie déjà faible doit se signaler de nouveau. */
    @Synchronized
    fun restart() {
        watch = BatteryWatch()
    }

    @Synchronized
    fun check(context: Context, percent: Int?, charging: Boolean?) {
        val warning = watch.check(percent, charging)
        if (warning != null) {
            RunNotifications.ensureChannels(context)
            RunNotifications.batteryLow(context, warning)
            shown = true
        } else if (shown && charging == true) {
            RunNotifications.clearBattery(context)
            shown = false
        }
    }
}
