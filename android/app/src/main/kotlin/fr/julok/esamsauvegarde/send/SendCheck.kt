package fr.julok.esamsauvegarde.send

import android.content.Context
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.askAbsent
import fr.julok.esamsauvegarde.backup.noticeGone
import fr.julok.esamsauvegarde.backup.rereadArrivals
import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.yearFolderMismatch
import fr.julok.esamsauvegarde.core.queue.SendReadiness
import fr.julok.esamsauvegarde.core.queue.SendReadiness.Level
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.GoogleAuth
import fr.julok.esamsauvegarde.drive.JobNetwork
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl

/** Contrôle à l'arrêt, avant « Sauvegarder et envoyer » : ce qui bloquerait se voit avant de prendre la route. */
internal object SendCheck {
    private const val LIMIT_MS = 20_000L

    /** Temps laissé aux dossiers des envois passés : la réponse sur le départ ne doit pas en dépendre. */
    private const val ARRIVALS_MS = 8_000L
    private const val MAX_FOLDERS = 40
    private const val MAX_ABSENT = 10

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
                val client = DriveClient(tokens, google) { http }
                val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ARRIVALS_MS)
                val answer = SendReadiness.ofDestination(client, folder.id, folder.name) { noticeGone(context, folder.id, isFolder = true, drive = client) }
                if (answer.text == SendReadiness.UNVERIFIED) answer else answer.withArrivals(context, client, folder.id, until)
            }
        } ?: SendReadiness(Level.WARNING, SendReadiness.UNVERIFIED)
        return drive.withWarning(JobNetwork.departureWarning(context, allowMobileData))
            .withWarning(yearFolderMismatch(folder.name, year))
    }

    /**
     * Les dossiers où des fichiers sont arrivés, les plus récents d'abord : jetés dans Google Drive, ils ne comptent plus.
     * Ce qui en est dit reste à part de l'envoi : une carte à ne pas formater se dit même quand l'envoi part.
     */
    private fun SendReadiness.withArrivals(context: Context, client: DriveClient, checked: String, until: Long): SendReadiness {
        rereadArrivals(context, client)
        val absentLeft = !askAbsent(context, client, MAX_ABSENT)
        val state = QueueStore.getOrNull(context)?.state?.value ?: return copy(copiesUnchecked = true)
        var lost = false
        var complete = false
        try {
            for ((done, id) in (state.arrivalFolders() - checked).withIndex()) {
                if (done == MAX_FOLDERS || System.nanoTime() > until) return copy(copiesLost = lost, copiesUnchecked = true)
                if (client.folderState(id).losesCopies) {
                    lost = true
                    noticeGone(context, id, isFolder = true, drive = client)
                }
            }
            complete = !absentLeft && !BackupMemory(context).hasUnknownLoss
        } catch (_: IOException) {
            // Le reste n'est pas contrôlé, et c'est dit.
        }
        return copy(copiesLost = lost, copiesUnchecked = !complete)
    }
}
