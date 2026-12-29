/* Écran « Ranger dans Drive » : favoris, récents et recherche, puis le contenu d'un dossier. */
package fr.julok.esamsauvegarde.desk

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.drive.DriveEntry
import fr.julok.esamsauvegarde.core.drive.DriveOrganizer
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettings
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.CheckLine
import fr.julok.esamsauvegarde.ui.ConfirmDialog
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.Field
import fr.julok.esamsauvegarde.ui.Ico
import fr.julok.esamsauvegarde.ui.ListBody
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.QuietAction
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.SectionTitle
import fr.julok.esamsauvegarde.ui.SwitchLine
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files

/** Ce que Julok est en train de saisir, par-dessus la liste. */
private enum class Naming { FOLDER, FILE }

@Composable
internal fun DeskScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val ui by DeskModel.state.collectAsStateWithLifecycle()
    val settings by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    var naming by rememberSaveable { mutableStateOf<Naming?>(null) }
    val back = { if (!DeskModel.back(context)) onClose() }
    BackHandler { if (naming != null) naming = null else back() }
    val file = ui.chosenEntries.singleOrNull()
    val here = ui.here
    when {
        naming == Naming.FOLDER && here != null ->
            NameForm("Nouveau dossier", "Dans « ${here.name} »", "Nom du dossier", "", "Créer ce dossier", ui.busy, { naming = null }) {
                DeskModel.createFolder(context, it)
            }
        naming == Naming.FILE && file != null ->
            NameForm("Renommer", file.name, "Nouveau nom", file.name.substringBeforeLast('.'), "Renommer ce fichier", ui.busy, { naming = null }) {
                DeskModel.rename(context, file.id, it)
            }
        settings.folder == null -> ScreenFrame(TITLE, onClose) {
            ScrollBody { Body("Connectez-vous d'abord au Drive, dans l'onglet Envoi ou dans les réglages.") }
        }
        else -> Contents(ui, settings, idle = runs.active.isEmpty(), back) { naming = it }
    }
}

@Composable
private fun Contents(ui: DeskUi, settings: DriveSettings, idle: Boolean, onBack: () -> Unit, onName: (Naming) -> Unit) {
    val context = LocalContext.current
    val free = ui.busy == null
    ScreenFrame(ui.here?.name ?: ui.search?.let { "Recherche : $it" } ?: TITLE, onBack, action = { Actions(ui, free, idle, onName) }) {
        ListBody {
            ui.message?.let { item { Notice(it.text, if (it.isError) Tone.FAILURE else Tone.SUCCESS) } }
            if (!idle) item { Notice("Un travail est en cours : renommer, déplacer et mettre à la corbeille seront possibles ensuite.", Tone.INFO) }
            if (ui.atHome) {
                item { SearchLine(free) }
                folders("Dossier de l'année", listOfNotNull(settings.folder), free)
                folders("Favoris", settings.favorites, free)
                folders("Ouverts récemment", settings.recents.filter { recent -> settings.favorites.none { it.id == recent.id } }, free)
                item { AddFavorite(free && idle) }
            } else {
                ui.here?.takeIf { it.id != settings.folder?.id && ui.moving.isEmpty() }?.let { here ->
                    item(key = "favori") {
                        SwitchLine("Garder en favori", null, settings.favorites.any { it.id == here.id }, free) { DeskModel.setFavorite(context, here, it) }
                    }
                }
                entries(ui, free)
            }
        }
    }
}

private fun LazyListScope.folders(title: String, folders: List<DriveFolder>, free: Boolean) {
    if (folders.isEmpty()) return
    item { SectionTitle(title) }
    items(folders, key = { "$title ${it.id}" }) { folder ->
        val context = LocalContext.current
        FolderLine(folder.name, free) { DeskModel.open(context, folder) }
    }
}

private fun LazyListScope.entries(ui: DeskUi, free: Boolean) {
    // Pendant le choix du dossier d'arrivée, les fichiers ne servent à rien.
    val shown = if (ui.moving.isEmpty()) ui.entries else ui.entries.filter { it.isFolder }
    val sent = shown.filter { it.sent }
    if (shown.isEmpty() && free) {
        item { Body(if (ui.search != null) "Rien trouvé parmi ce que l'appli peut voir." else if (ui.moving.isEmpty()) "Rien de visible ici." else "Aucun sous-dossier ici.") }
    }
    items(shown.filter { it.isFolder }, key = { it.id }) { folder ->
        val context = LocalContext.current
        FolderLine(folder.name, free) { DeskModel.open(context, folder) }
    }
    if (sent.size > 1) {
        item(key = "tout") {
            val all = ui.chosen.size == sent.size
            CheckLine("Tout sélectionner", null, all, { DeskModel.choose(if (all) emptySet() else sent.mapTo(HashSet()) { it.id }) })
        }
    }
    items(shown.filter { !it.isFolder }, key = { it.id }) { FileLine(it, it.id in ui.chosen) }
    item(key = "limite") { Detail("L'appli ne voit que ses envois et les dossiers que vous lui avez désignés. Le reste est dans Google Drive.") }
}

/** L'action qui suit logiquement : arrivée d'un déplacement, fichiers cochés, ou dossier ouvert. */
@Composable
private fun ColumnScope.Actions(ui: DeskUi, free: Boolean, idle: Boolean, onName: (Naming) -> Unit) {
    val context = LocalContext.current
    val here = ui.here
    var confirming by remember { mutableStateOf(false) }
    val count = ui.chosen.size
    when {
        ui.busy != null -> MainAction(ui.busy, false, ui.busy) {}
        ui.moving.isNotEmpty() -> {
            MainAction(
                if (here == null) "Ouvrez le dossier d'arrivée" else "Déplacer ici, ${files(ui.moving.size)}", free && idle && here != null,
            ) { DeskModel.moveHere(context) }
            QuietAction("Annuler le déplacement", free, Modifier.fillMaxWidth()) { DeskModel.cancelMove() }
        }
        count > 0 -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryAction("Renommer", free && idle && count == 1, Modifier.weight(1f)) { onName(Naming.FILE) }
                SecondaryAction("Déplacer", free && idle, Modifier.weight(1f)) { DeskModel.startMove() }
            }
            QuietAction("Mettre à la corbeille, ${files(count)}", free && idle, Modifier.fillMaxWidth()) { confirming = true }
        }
        here != null -> {
            SecondaryAction("Nouveau dossier", free) { onName(Naming.FOLDER) }
            QuietAction("Ouvrir dans Google Drive", free, Modifier.fillMaxWidth()) { openInDrive(context, here) }
        }
        ui.search != null -> SecondaryAction("Nouvelle recherche", free) { DeskModel.home() }
        else -> Detail("Ouvrez un dossier pour le ranger.")
    }
    if (confirming) {
        ConfirmDialog(
            "Mettre à la corbeille ?",
            "${files(count)}, dans la corbeille de Google Drive. Tant qu'elle n'est pas vidée, on peut les y retrouver.\n\n" +
                "Ils ne compteront plus comme copie : la carte d'où ils viennent repasse à « Ne pas formater ».",
            "Mettre à la corbeille", { DeskModel.trash(context) }, { confirming = false },
        )
    }
}

@Composable
private fun SearchLine(free: Boolean) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Animal, lieu ou fichier", text, { text = it }, last = true)
        SecondaryAction("Chercher", free && text.isNotBlank()) { DeskModel.search(context, text) }
    }
}

@Composable
private fun AddFavorite(free: Boolean) {
    val context = LocalContext.current
    val google = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        DeskModel.onFavoriteAnswer(context, it.data)
    }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryAction("Ajouter un dossier existant", free) {
            DeskModel.addFavorite(context) { google.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
        }
        Detail("Pour une intervention créée par un autre bénévole : choisissez-la une fois dans Google, elle restera en favori.")
    }
}

@Composable
private fun FolderLine(name: String, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 56.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Ico(R.drawable.ic_folder, tint = EsamColors.accent)
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Ico(R.drawable.ic_chevron_right, tint = EsamColors.textSecondary)
}

/** Case à cocher seulement si l'appli a envoyé ce fichier : elle ne peut rien faire des autres. */
@Composable
private fun FileLine(entry: DriveEntry, chosen: Boolean) {
    val toggle = if (entry.sent) Modifier.toggleable(chosen, role = Role.Checkbox) { DeskModel.toggle(entry) } else Modifier
    Row(
        Modifier.fillMaxWidth().then(toggle).heightIn(min = 56.dp).padding(vertical = 8.dp).semantics { contentDescription = entry.name },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (entry.sent) Checkbox(chosen, onCheckedChange = null) else Ico(R.drawable.ic_file, tint = EsamColors.textSecondary)
        }
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge)
            if (!entry.sent) Detail("Pas envoyé par l'appli")
        }
        entry.size?.let { Detail(formatBytes(it)) }
    }
}

@Composable
private fun NameForm(
    title: String, about: String, label: String, initial: String, action: String, busy: String?, onClose: () -> Unit, onDone: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    ScreenFrame(
        title, onClose,
        action = {
            MainAction(action, name.isNotBlank(), busy) {
                onClose()
                onDone(name)
            }
        },
    ) {
        ScrollBody {
            Detail(about)
            Field(label, name, { name = it }, last = true)
        }
    }
}

private fun openInDrive(context: Context, folder: DriveFolder) = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, DriveOrganizer.webAddress(folder.id, isFolder = true).toUri()))
} catch (_: ActivityNotFoundException) {
    // Ni Google Drive ni navigateur : rien à ouvrir.
}

private const val TITLE = "Ranger dans Drive"
