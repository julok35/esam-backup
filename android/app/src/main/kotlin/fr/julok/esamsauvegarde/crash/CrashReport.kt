// Une panne ne doit pas se résumer à « l'appli s'est fermée » : son rapport est gardé, puis montré.
package fr.julok.esamsauvegarde.crash

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import fr.julok.esamsauvegarde.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

/**
 * Garde la trace de l'erreur qui arrête l'appli, dans son stockage privé. Rien n'est envoyé nulle part : c'est
 * l'utilisateur qui copie le rapport depuis [CrashActivity]. Ne touche ni à la carte, ni au SSD, ni à Drive.
 */
object CrashReport {
    /** Processus de [CrashActivity] : à part, pour s'ouvrir même si l'appli ne démarre plus. */
    const val PROCESS_SUFFIX = ":panne"
    private const val FILE = "panne.txt"

    /** Assez pour comprendre, sans remplir le téléphone si l'erreur s'emballe. */
    private const val LONGEST = 60_000

    private fun file(context: Context) = File(context.filesDir, FILE)

    /** Rapport de la dernière panne pas encore lue, ou null. */
    fun pending(context: Context): String? = try {
        file(context).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }

    fun clear(context: Context) {
        file(context).delete()
    }

    fun install(app: Application) {
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                file(app).writeText(describe(thread.name, error))
                // Refusé par Android si l'appli n'est pas à l'écran : le rapport sera montré à la prochaine ouverture.
                app.startActivity(Intent(app, CrashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            } catch (_: Throwable) {
                // Rien de plus à tenter : l'appli s'arrête de toute façon.
            }
            Process.killProcess(Process.myPid())
            exitProcess(10)
        }
    }

    internal fun describe(thread: String, error: Throwable): String {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        return buildString {
            appendLine("ESAM Sauvegarde ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Fil : $thread")
            appendLine()
            append(trace)
        }.take(LONGEST)
    }
}
