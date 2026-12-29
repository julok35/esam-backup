package fr.julok.esamsauvegarde.drive

import android.app.job.JobParameters
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import fr.julok.esamsauvegarde.core.drive.DriveClient
import okhttp3.Dns
import okhttp3.OkHttpClient

/** Réseau des envois confiés à Android. */
internal object JobNetwork {
    /** Réseau demandé à Android : Internet réellement joignable, en Wi-Fi seulement sauf accord. */
    fun request(allowMobileData: Boolean): NetworkRequest = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .apply { if (!allowMobileData) addTransportType(NetworkCapabilities.TRANSPORT_WIFI) }
        .build()

    /** Toutes les connexions passent par le réseau donné par Android pour ce travail. */
    fun httpFor(network: Network?): OkHttpClient {
        val base = DriveClient.newHttpClient()
        if (network == null) return base
        return base.newBuilder()
            .socketFactory(network.socketFactory)
            .dns(object : Dns {
                override fun lookup(hostname: String) = network.getAllByName(hostname).toList()
            })
            .build()
    }

    fun name(context: Context, network: Network?): String? {
        val capabilities = network?.let {
            context.getSystemService(ConnectivityManager::class.java).getNetworkCapabilities(it)
        } ?: return null
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Données mobiles"
            else -> "Autre"
        }
    }

    fun stopText(reason: Int) = when (reason) {
        JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY -> "plus de réseau autorisé"
        JobParameters.STOP_REASON_TIMEOUT -> "durée limite atteinte"
        JobParameters.STOP_REASON_DEVICE_STATE -> "téléphone trop chaud ou en économie d'énergie"
        JobParameters.STOP_REASON_PREEMPT, JobParameters.STOP_REASON_SYSTEM_PROCESSING -> "téléphone occupé"
        else -> "raison $reason"
    }
}
