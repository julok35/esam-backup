package fr.julok.esamsauvegarde.drive

import android.app.job.JobParameters
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.InetAddress
import java.net.UnknownHostException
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

    /**
     * Toutes les connexions passent par le réseau donné par Android pour ce travail. S'il n'en donne pas, le
     * réseau du moment sert, sauf s'il ne respecte pas le choix « Wi-Fi uniquement ».
     */
    fun httpFor(context: Context, network: Network?, allowMobileData: Boolean): OkHttpClient {
        val base = DriveClient.newHttpClient()
        if (network == null) {
            if (allowMobileData) return base
            val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
            return base.newBuilder().dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val wifi = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
                        ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                    if (!wifi) throw UnknownHostException("Pas de Wi-Fi")
                    return Dns.SYSTEM.lookup(hostname)
                }
            }).build()
        }
        return base.newBuilder()
            .socketFactory(network.socketFactory)
            .dns(object : Dns {
                override fun lookup(hostname: String) = network.getAllByName(hostname).toList()
            })
            .build()
    }

    /** Ce qui empêcherait l'envoi de partir tout de suite, en une phrase, ou null. */
    fun departureWarning(context: Context, allowMobileData: Boolean): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val now = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        return when {
            now?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true ->
                "Pas d'Internet pour le moment : l'envoi partira tout seul dès que possible."
            !allowMobileData && !now.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                "Pas de Wi-Fi pour le moment : l'envoi l'attendra. Pour envoyer maintenant, autorisez les données mobiles."
            else -> null
        }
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
