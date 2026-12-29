// Alerte sonore de batterie faible pendant un travail, commune à la copie et à l'envoi simultanés.
package fr.julok.esamsauvegarde.run

import android.content.Context
import fr.julok.esamsauvegarde.core.metrics.BatteryWatch
import fr.julok.esamsauvegarde.core.metrics.DeviceState

/** [fresh] : aucun autre travail en cours, donc une batterie peut-être rechargée depuis la dernière alerte. */
internal class BatteryAlerts(private val context: Context, fresh: Boolean) {
    init {
        if (fresh) synchronized(BatteryAlerts) { watch = BatteryWatch() }
    }

    /** À chaque mesure. Prévient une fois par palier, et retire l'alerte quand le téléphone se recharge. */
    fun check(device: DeviceState) {
        val text = synchronized(BatteryAlerts) { watch.check(device.battery, device.charging) }
        if (text != null) RunNotifications.batteryLow(context, text)
        else if (device.charging == true) RunNotifications.clearBattery(context)
    }

    private companion object {
        var watch = BatteryWatch()
    }
}
