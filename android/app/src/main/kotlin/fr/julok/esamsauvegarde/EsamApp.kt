package fr.julok.esamsauvegarde

import android.app.Application
import fr.julok.esamsauvegarde.crash.CrashReport
import fr.julok.esamsauvegarde.run.RunNotifications

class EsamApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // L'écran de panne a son propre processus : rien de l'appli ne doit pouvoir l'empêcher de s'ouvrir.
        if (getProcessName().endsWith(CrashReport.PROCESS_SUFFIX)) return
        CrashReport.install(this)
        RunNotifications.ensureChannels(this)
    }
}
