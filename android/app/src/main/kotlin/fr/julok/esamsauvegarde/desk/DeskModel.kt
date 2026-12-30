// Rangement dans Drive : parcourir, chercher, créer un dossier, renommer, déplacer, mettre à la corbeille.
package fr.julok.esamsauvegarde.desk

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationResult
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.backup.REFUSED
import fr.julok.esamsauvegarde.backup.checkMissing
import fr.julok.esamsauvegarde.backup.noteMove
import fr.julok.esamsauvegarde.backup.noticeGone
import fr.julok.esamsauvegarde.backup.rereadArrivals
import fr.julok.esamsauvegarde.backup.openFolder
import fr.julok.esamsauvegarde.backup.withdraw
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveEntry
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveOrganizer
import fr.julok.esamsauvegarde.core.drive.OrganizeReport
import fr.julok.esamsauvegarde.core.naming.cleanText
import fr.julok.esamsauvegarde.core.naming.nameKey
import fr.julok.esamsauvegarde.drive.ActionMessage
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettings
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.GoogleAuth
import fr.julok.esamsauvegarde.drive.JustGrantedToken
import fr.julok.esamsauvegarde.files.FilesModel
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.ui.files
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class DeskUi(
    /** Phrase décrivant l'action en cours, ou null. */
    val busy: String? = null,
    val message: ActionMessage? = null,
    /** « Ne pas formater » : après une demande de corbeille, même refusée ensuite par Google. */
    val advice: String? = null,
    /** Dossiers ouverts. Vide : accueil, avec le dossier de l'année, les favoris et les récents. */
    val path: List<DriveFolder> = emptyList(),
    /** Texte cherché, quand [entries] vient d'une recherche. */
    val search: String? = null,
    val entries: List<DriveEntry> = emptyList(),
    val chosen: Set<String> = emptySet(),
    /** Fichiers à déplacer, pendant le choix du dossier d'arrivée. */
    val moving: List<String> = emptyList(),
) {
    val here: DriveFolder? get() = path.lastOrNull()
    val atHome: Boolean get() = path.isEmpty() && search == null
    /** Profondeur dans l'appli : cet écran s'ouvre depuis un onglet, un dossier ou une recherche un cran plus loin. */
    val level: Int get() = 1 + path.size + if (search != null) 1 else 0
    val chosenEntries: List<DriveEntry> get() = entries.filter { it.id in chosen }
}

/** Les deux accès au Drive de cet écran. */
internal class DeskDrive(val client: DriveClient, val organizer: DriveOrganizer)

internal object DeskModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(DeskUi())
    private val http by lazy { DriveClient.newHttpClient() }

    /** Remplacé dans les tests par un faux Drive. */
    internal var connect: (Context) -> DeskDrive = { context ->
        val auth = GoogleAuth(context)
        val client = DriveClient(auth) { http }
        DeskDrive(client, DriveOrganizer(client, auth, onGone = { id, sha256 -> noticeGone(context, id, sha256) }) { http })
    }

    val state: StateFlow<DeskUi> = mutable.asStateFlow()

    fun home() = mutable.update { DeskUi(busy = it.busy, moving = it.moving) }

    fun open(context: Context, folder: DriveFolder) = act("Lecture de Drive...") { show(context, mutable.value.path + folder) }

    /** Dossier trouvé dans la liste affichée. */
    fun open(context: Context, entry: DriveEntry) =
        open(context, DriveFolder(entry.id, entry.name, (mutable.value.here ?: settings(context).folder)?.driveId))

    /** Retour au dossier précédent. Faux à l'accueil : l'écran se ferme. */
    fun back(context: Context): Boolean {
        val ui = mutable.value
        when {
            ui.chosen.isNotEmpty() -> choose(emptySet())
            ui.atHome -> {
                if (ui.moving.isEmpty()) return false
                cancelMove()
            }
            ui.path.size > 1 -> act("Lecture de Drive...") { show(context, ui.path.dropLast(1)) }
            else -> home()
        }
        return true
    }

    fun search(context: Context, text: String) = act("Recherche dans Drive...") {
        val found = organizer(context).search(text, settings(context).folder?.driveId)
        mutable.update { it.copy(path = emptyList(), search = text.trim(), entries = found, chosen = emptySet()) }
        null
    }

    fun toggle(entry: DriveEntry) = choose(mutable.value.chosen.let { if (entry.id in it) it - entry.id else it + entry.id })

    fun choose(ids: Set<String>) = mutable.update { it.copy(chosen = ids) }

    /** Un dossier du même nom est repris, jamais créé en double. */
    fun createFolder(context: Context, input: String) = act("Création du dossier...") {
        val parent = mutable.value.here ?: return@act problem("Ouvrez d'abord un dossier.")
        val name = cleanText(input)
        if (name.isEmpty()) return@act problem("Donnez un nom au dossier.")
        val client = client(context)
        // Un envoi en cours pourrait créer le même dossier au même moment.
        val folder = RunHub.whileIdle {
            val existing = client.listChildren(client.openFolder(context, parent.id, parent.name)).firstOrNull { it.isFolder && nameKey(it.name) == nameKey(name) }
            existing ?: client.createFolder(parent.id, name)
        } ?: return@act problem(BUSY)
        show(context, mutable.value.path + DriveFolder(folder.id, folder.name, folder.driveId))
    }

    fun rename(context: Context, id: String, name: String) = change(context, "Changement de nom...") {
        done("Nouveau nom : « ${it.rename(id, name)} ».")
    }

    fun startMove() = mutable.update { it.copy(moving = it.chosen.toList(), chosen = emptySet(), message = null) }

    fun cancelMove() = mutable.update { it.copy(moving = emptyList()) }

    fun moveHere(context: Context) {
        val ui = mutable.value
        val target = ui.here ?: return
        change(context, "Déplacement...") { organizer ->
            val folder = client(context).openFolder(context, target.id, target.name)
            val report = organizer.move(ui.moving, folder) { file -> noteMove(context, file, folder) }
            mutable.update { it.copy(moving = emptyList()) }
            summary(report, "déplacé", "déplacés")
        }
    }

    /** Le bilan de la carte est corrigé fichier par fichier, avant chaque demande à Google. */
    fun trash(context: Context) = mutable.value.chosen.toList().let { ids ->
        change(context, "Mise à la corbeille...") { organizer ->
            var withdrawn = false
            val result = if (CopyMemory(context).ssd?.let { SsdStore(context, it).isReachable() } != true) problem(SSD_FIRST)
            else summary(
                organizer.trash(ids) {
                    withdraw(context, it)
                    withdrawn = true
                }, "mis à la corbeille de Drive", "mis à la corbeille de Drive",
            )
            if (withdrawn) mutable.update { it.copy(advice = ONE_COPY_LEFT) }
            result
        }
    }

    fun setFavorite(context: Context, folder: DriveFolder, kept: Boolean) = act("Enregistrement...") {
        DriveSettingsStore.get(context).update { if (kept) it.withFavorite(folder) else it.withoutFavorite(folder.id) }
        null
    }

    /** Désigne dans les écrans de Google un dossier que l'appli n'a pas créé. Ouvre ces écrans par [show]. */
    fun addFavorite(context: Context, show: (PendingIntent) -> Unit) = act("Ouverture de Google...") {
        if (RunHub.runs.value.active.isNotEmpty()) return@act problem(BUSY)
        DriveEssay.forgetConsent(context)
        val result = GoogleAuth(context).requestFolder()
        val screens = result.pendingIntent
        if (!result.hasResolution() || screens == null) return@act accept(context, result)
        withContext(Dispatchers.Main) { show(screens) }
        null
    }

    fun onFavoriteAnswer(context: Context, data: Intent?) = act("Contrôle du dossier choisi...") {
        if (data == null) problem("Aucun dossier ajouté.") else accept(context, GoogleAuth(context).readFolderAnswer(data))
    }

    private fun accept(context: Context, result: AuthorizationResult): ActionMessage {
        val token = result.accessToken ?: return problem("Google n'a pas donné l'autorisation. Réessayez.")
        val client = DriveClient(JustGrantedToken(token)) { http }
        val store = DriveSettingsStore.get(context)
        if (client.about().email != store.settings.value.email) {
            return problem("Ce n'est pas le compte connecté à l'appli. Recommencez avec le même compte.")
        }
        store.update { it.copy(consentAtMs = System.currentTimeMillis()) }
        val folders = GoogleAuth.pickedIds(result).map(client::getItem).onEach { if (it.trashed) noticeGone(context, it.id, it.sha256, it.isFolder, client) }.filter { it.isFolder && !it.trashed }
        if (folders.isEmpty()) return problem("Aucun dossier choisi. Recommencez et choisissez un dossier.")
        store.update { folders.fold(it) { all, item -> all.withFavorite(DriveFolder(item.id, item.name, item.driveId)) } }
        return done("Ajouté aux favoris : ${folders.joinToString(", ") { "« ${it.name} »" }}.")
    }

    /** Ouvre le dernier dossier de [path]. Son nom est relu : il a pu changer dans Google Drive. */
    private fun show(context: Context, path: List<DriveFolder>): ActionMessage? {
        val client = client(context)
        val item = path.last().let { client.openFolder(context, it.id, it.name) }
        rereadArrivals(context, client)
        val folder = DriveFolder(item.id, item.name, item.driveId)
        val entries = organizer(context).browse(folder.id, folder.driveId)
        mutable.update { it.copy(path = path.dropLast(1) + folder, search = null, entries = entries, chosen = emptySet()) }
        DriveSettingsStore.get(context).update { it.withRecent(folder) }
        return checkMissing(context, client, item, entries)?.let(::problem)
    }

    /** Modification du Drive : seulement quand aucune copie ni aucun envoi ne tourne, puis la liste est relue. */
    private fun change(context: Context, label: String, action: (DriveOrganizer) -> ActionMessage) = act(label) {
        val result = RunHub.whileIdle { action(organizer(context)) } ?: return@act problem(BUSY)
        val ui = mutable.value
        val warning = try {
            if (ui.path.isNotEmpty()) show(context, ui.path)?.text
            else {
                ui.search?.let { text ->
                    val found = organizer(context).search(text, settings(context).folder?.driveId)
                    mutable.update { it.copy(entries = found, chosen = emptySet()) }
                }
                null
            }
        } catch (e: IOException) {
            // La liste affichée n'est plus sûre : mieux vaut la fermer que proposer un fichier déjà parti.
            home()
            // Dossier perdu : c'est l'appli qui le dit, avec la consigne sur les cartes. Une panne, elle, n'apprend rien.
            (e as? DriveException)?.takeIf { it.reason == REFUSED }?.userMessage
        }
        // Les voyants « Cloud » de l'onglet Fichiers suivent.
        FilesModel.refresh(context)
        // Ce que la relecture a appris sur les cartes se lit aussi, après le résultat.
        if (warning == null) result else problem("${result.text}\n$warning")
    }

    private fun summary(report: OrganizeReport, one: String, many: String): ActionMessage {
        val result = if (report.done == 0) "Aucun fichier $one." else "${files(report.done)} ${if (report.done > 1) many else one}."
        if (report.problems.isEmpty()) return done(result)
        val rest = report.problems.size - SHOWN_PROBLEMS
        val lines = listOf(result) + report.problems.take(SHOWN_PROBLEMS) + listOfNotNull(if (rest > 0) if (rest > 1) "Et $rest autres refus." else "Et 1 autre refus." else null)
        return problem(lines.joinToString("\n"))
    }

    private fun settings(context: Context): DriveSettings = DriveSettingsStore.get(context).settings.value
    private fun client(context: Context) = connect(context).client
    private fun organizer(context: Context) = connect(context).organizer
    private fun problem(text: String) = ActionMessage(text, isError = true)
    private fun done(text: String) = ActionMessage(text, isError = false)

    /** Une action à la fois. [action] retourne ce qu'il faut dire, ou null. */
    private fun act(label: String, action: suspend () -> ActionMessage?) {
        // Occupé ou libre se lit et se change d'un seul coup : un bouton affiché actif n'ignore jamais un appui.
        if (mutable.getAndUpdate { if (it.busy != null) it else it.copy(busy = label, message = null, advice = null) }.busy != null) return
        scope.launch {
            val message = try {
                action()
            } catch (e: DriveException) {
                problem(e.userMessage)
            } catch (_: IOException) {
                problem("Pas de réponse. Vérifiez la connexion Internet, puis réessayez.")
            } catch (e: RuntimeException) {
                problem("Action impossible (${e.javaClass.simpleName}). Réessayez.")
            }
            mutable.update { it.copy(busy = null, message = message) }
        }
    }

    private const val BUSY = "Une copie ou un envoi est en cours. Attendez la fin, ou mettez l'envoi en pause."
    private const val SSD_FIRST = "Branchez le SSD pour mettre à la corbeille : l'appli doit d'abord y noter que la carte n'a plus ses deux copies."
    private const val ONE_COPY_LEFT = "Ne pas formater la carte d'origine avant un nouvel envoi vérifié."
    private const val SHOWN_PROBLEMS = 4
}
