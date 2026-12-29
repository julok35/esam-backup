package fr.julok.esamsauvegarde

import android.app.Application
import fr.julok.esamsauvegarde.run.RunNotifications

class EsamApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RunNotifications.ensureChannels(this)
    }
}
