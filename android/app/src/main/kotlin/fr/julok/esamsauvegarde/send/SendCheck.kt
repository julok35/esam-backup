package fr.julok.esamsauvegarde.send

import android.content.Context
import fr.julok.esamsauvegarde.backup.noticeGone
import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.yearFolderMismatch
import fr.julok.esamsauvegarde.core.queue.SendReadiness
import fr.julok.esamsauvegarde.core.queue.SendReadiness.Level
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.GoogleAuth
import fr.julok.esamsauvegarde.drive.JobNetwork
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl

/** Contrôle à l'arrêt, avant « Sauvegarder et envoyer » : ce qui bloquerait se voit avant de prendre la route. */
internal object SendCheck {
    private const val LIMIT_MS = 20_000L

    /**
     * [year] : année de l'intervention, pour contrôler le dossier où elle ira vraiment. Rend sa réponse en une
     * vingtaine de secondes au plus. Un réseau absent n'est jamais bloquant : l'envoi l'attendra.
     */
    suspend fun run(
        context: Context,
        allowMobileData: Boolean,
        year: Int,
        tokens: AccessTokens = GoogleAuth(context),
        google: HttpUrl = DriveClient.GOOGLE_URL,
    ): SendReadiness {
        val folder = DriveSettingsStore.get(context).settings.value.folderFor(year)
            ?: return SendReadiness(Level.ACTION, "Connectez-vous à Drive et choisissez le dossier de l'année.")
        val http = DriveClient.newHttpClient().newBuilder().callTimeout(LIMIT_MS / 2, TimeUnit.MILLISECONDS).build()
        val drive = withTimeoutOrNull(LIMIT_MS) {
            runInterruptible(Dispatchers.IO) {
                SendReadiness.ofDestination(DriveClient(tokens, google) { http }, folder.id, folder.name) { noticeGone(context, folder.id) }
            }
        } ?: SendReadiness(Level.WARNING, SendReadiness.UNVERIFIED)
        return drive.withWarning(JobNetwork.departureWarning(context, allowMobileData))
            .withWarning(yearFolderMismatch(folder.name, year))
    }
}
