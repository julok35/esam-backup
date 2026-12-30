package fr.julok.esamsauvegarde.run

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import fr.julok.esamsauvegarde.core.metrics.DeviceState

/** Lit l'état du téléphone. Une information indisponible vaut null et ne bloque rien. */
internal class DeviceProbe(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val usb = context.getSystemService(UsbManager::class.java)
    private var headroomAt: Long? = null

    fun state() = DeviceState(
        thermalStatus = runCatching { power.currentThermalStatus }.getOrNull(),
        network = runCatching(::network).getOrNull(),
        screenOn = runCatching { power.isInteractive }.getOrNull(),
        charging = runCatching { battery.isCharging }.getOrNull(),
        battery = runCatching { battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }.getOrNull()?.takeIf { it in 0..100 },
    )

    /**
     * Marge avant la chauffe forte (1 = atteinte), prévue à 10 s. Android demande de ne pas
     * l'interroger plus souvent : null entre deux lectures, ou si le téléphone ne la donne pas.
     */
    fun thermalHeadroom(): Float? {
        val now = SystemClock.elapsedRealtime()
        if (headroomAt?.let { now - it < HEADROOM_INTERVAL_MS } == true) return null
        headroomAt = now
        return runCatching { power.getThermalHeadroom(10) }.getOrNull()?.takeIf(Float::isFinite)
    }

    /** Lecteur, SSD ou hub branchés, comme ils se nomment eux-mêmes : pour comparer le matériel ensuite. */
    fun hardware(): String? = runCatching {
        usb.deviceList.values.filter { device -> (0 until device.interfaceCount).any { device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE } }
            .mapNotNull { it.productName?.trim()?.ifEmpty { null } }.distinct().sorted().joinToString(" + ").ifEmpty { null }
    }.getOrNull()

    private fun network(): String? {
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return null
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Données mobiles"
            else -> "Autre"
        }
    }

    private companion object {
        const val HEADROOM_INTERVAL_MS = 10_000L
    }
}
