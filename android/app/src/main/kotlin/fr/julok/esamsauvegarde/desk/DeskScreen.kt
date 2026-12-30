/* Écran « Ranger dans Drive » : favoris, récents et recherche, puis le contenu d'un dossier. */
package fr.julok.esamsauvegarde.desk

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.drive.DriveEntry
import fr.julok.esamsauvegarde.core.drive.DriveOrganizer
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.naming.normalizeInterventionName
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettings
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.send.InterventionForm
import fr.julok.esamsauvegarde.send.LongNames
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.CheckLine
import fr.julok.esamsauvegarde.ui.ConfirmDialog
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EmptyState
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.Field
import fr.julok.esamsauvegarde.ui.FlushStart
import fr.julok.esamsauvegarde.ui.FolderRow
import fr.julok.esamsauvegarde.ui.ICON_GAP
import fr.julok.esamsauvegarde.ui.LARGEST_ICON
import fr.julok.esamsauvegarde.ui.LINE_INSET
import fr.julok.esamsauvegarde.ui.LeadIcon
import fr.julok.esamsauvegarde.ui.ListBody
import fr.julok.esamsauvegarde.ui.LocalOpenSend
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.MessageLines
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.QuietAction
import fr.julok.esamsauvegarde.ui.Rule
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.SectionTitle
import fr.julok.esamsauvegarde.ui.SwitchLine
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files
import fr.julok.esamsauvegarde.ui.line
import fr.julok.esamsauvegarde.ui.readable
import fr.julok.esamsauvegarde.ui.tabular
import java.time.LocalDate

/** Ce que Julok est en train de saisir, par-dessus la liste. */
private enum class Naming { INTERVENTION, FOLDER, FILE }

@Composable
internal fun DeskScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val ui by DeskModel.state.collectAsStateWithLifecycle()
    val settings by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    var naming by rememberSaveable { mutableStateOf<Naming?>(null) }
    // Dans un dossier déjà ouvert, la date du jour est la plus probable.
    var date by rememberSaveable { mutableStateOf(LocalDate.now()) }
    val idle = runs.active.isEmpty()
    val back = { if (!DeskModel.back(context)) onClose() }
    BackHandler { if (naming != null) naming = null else back() }
    val file = ui.chosenEntries.singleOrNull()
    val here = ui.here
    // Une saisie s'ouvre un cran plus loin que le dossier d'où elle part.
    val level = ui.level + 1
    when {
        naming == Naming.INTERVENTION && here != null ->
            InterventionForm(date, { date = date.plusDays(it) }, "", "", idle, ui.busy, { naming = null }, level) { animals, place ->
                normalizeInterventionName(date, animals, place)?.let { DeskModel.createFolder(context, it) }
            }
        naming == Naming.FOLDER && here != null ->
            NameForm("Nouveau dossier", "Dans « ${here.name} »", "Nom du dossier", "", "Créer ce dossier", level, idle, ui.busy, { naming = null }) {
                DeskModel.createFolder(context, it)
            }
        naming == Naming.FILE && file != null ->
            NameForm("Renommer", file.name, "Nouveau nom", file.name.substringBeforeLast('.'), "Renommer ce fichier", level, idle, ui.busy, { naming = null }) {
                DeskModel.rename(context, file.id, it)
            }
        settings.folder == null -> {
            val openSend = LocalOpenSend.current
            ScreenFrame(TITLE, onClose, action = openSend?.let { { MainAction("Ouvrir l'onglet Envoi", onClick = it) } }) {
                ScrollBody { EmptyState(R.drawable.ic_cloud_upload, "Drive n'est pas connecté", "Connectez-vous d'abord, dans l'onglet Envoi.") }
            }
        }
        else -> Contents(ui, settings, idle, back) { naming = it }
    }
}

@Composable
private fun Contents(ui: DeskUi, settings: DriveSettings, idle: Boolean, onBack: () -> Unit, onName: (Naming) -> Unit) {
    val context = LocalContext.current
    val free = ui.busy == null
    var wanted by rememberSaveable { mutableStateOf("") }
    ScreenFrame(
        ui.here?.name ?: ui.search?.let { "Recherche : $it" } ?: TITLE, onBack, name = !ui.atHome, level = ui.level,
        action = { Actions(ui, settings, wanted, free, idle, onName) },
    ) {
        ListBody(gap = 0.dp) {
            ui.advice?.let { block("consigne") { MessageLines(listOf(it)) } }
            // Pas de vert : il ne dit qu'une copie vérifiée.
            ui.message?.let { block("resultat") { Notice(it.text, if (it.isError) Tone.FAILURE else Tone.INFO, list = true) } }
            if (!idle) block("travail") { Notice("Un travail est en cours : Drive se consulte, mais ne se range qu'ensuite.", Tone.INFO) }
            if (ui.atHome) {
                item(key = "recherche") { Field("Animal, lieu ou fichier", wanted, { wanted = it }, last = true) }
                folders("Dossier de l'année", listOfNotNull(settings.folderFor(LocalDate.now().year), settings.folder).distinctBy { it.id }, free)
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
                ui.here?.takeIf { ui.moving.isEmpty() }?.let { here ->
                    item(key = "google") { QuietAction("Ouvrir dans Google Drive", free, FlushStart) { openInDrive(context, here) } }
                }
            }
        }
    }
}

/** Bloc de tête, suivi du même espace que partout. Les lignes de la liste, elles, se touchent : un filet les sépare. */
private fun LazyListScope.block(key: String, content: @Composable () -> Unit) =
    item(key = key) { Column(Modifier.padding(bottom = 12.dp)) { content() } }

private fun LazyListScope.folders(title: String, folders: List<DriveFolder>, free: Boolean) {
    if (folders.isEmpty()) return
    item(key = title) { Box(Modifier.padding(top = 12.dp, bottom = 4.dp)) { SectionTitle(title) } }
    itemsIndexed(folders, key = { _, it -> "$title ${it.id}" }) { i, folder ->
        if (i > 0) Rule()
        val context = LocalContext.current
        FolderRow(folder.name, enabled = free) { DeskModel.open(context, folder) }
    }
}

private fun LazyListScope.entries(ui: DeskUi, free: Boolean) {
    // Pendant le choix du dossier d'arrivée, les fichiers ne servent à rien.
    val shown = if (ui.moving.isEmpty()) ui.entries else ui.entries.filter { it.isFolder }
    val sent = shown.filter { it.sent }
    if (shown.isEmpty() && free) {
        item {
            when {
                ui.search != null -> EmptyState(R.drawable.ic_folder, "Rien trouvé", "Essayez un autre mot, ou une partie du nom.")
                ui.moving.isEmpty() -> EmptyState(R.drawable.ic_folder, "Rien de visible ici", null)
                else -> EmptyState(R.drawable.ic_folder, "Aucun sous-dossier ici", null)
            }
        }
    }
    val (folders, files) = shown.partition { it.isFolder }
    itemsIndexed(folders, key = { _, it -> it.id }) { i, folder ->
        if (i > 0) Rule()
        val context = LocalContext.current
        FolderRow(folder.name, enabled = free) { DeskModel.open(context, folder) }
    }
    if (sent.size > 1) {
        item(key = "tout") {
            if (folders.isNotEmpty()) Rule()
            val all = ui.chosen.size == sent.size
            CheckLine("Tout sélectionner", null, all, { DeskModel.choose(if (all) emptySet() else sent.mapTo(HashSet()) { it.id }) })
        }
    }
    itemsIndexed(files, key = { _, it -> it.id }) { i, file ->
        if (i > 0 || folders.isNotEmpty() || sent.size > 1) Rule()
        FileLine(file, file.id in ui.chosen)
    }
    item(key = "limite") { Box(Modifier.padding(top = 12.dp)) { Detail("Seuls les envois de l'appli et les dossiers que vous lui avez désignés apparaissent.") } }
}

/** L'action qui suit logiquement : arrivée d'un déplacement, fichiers cochés, ou dossier ouvert. */
@Composable
private fun ColumnScope.Actions(ui: DeskUi, settings: DriveSettings, wanted: String, free: Boolean, idle: Boolean, onName: (Naming) -> Unit) {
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
            MainAction("Déplacer, ${files(count)}", free && idle) { DeskModel.startMove() }
            val rename = @Composable { modifier: Modifier -> SecondaryAction("Renommer", free && idle && count == 1, modifier) { onName(Naming.FILE) } }
            val trash = @Composable { modifier: Modifier -> SecondaryAction("Corbeille", free && idle, modifier) { confirming = true } }
            if (count > 1) Detail("« Renommer » : un seul fichier à la fois.", EsamColors.text)
            // Côte à côte, ces mots seraient coupés en grands caractères, ou dans la colonne étroite du téléphone couché.
            BoxWithConstraints {
                if (maxWidth / LocalDensity.current.fontScale < SIDE_BY_SIDE) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rename(Modifier)
                        trash(Modifier)
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rename(Modifier.weight(1f))
                        trash(Modifier.weight(1f))
                    }
                }
            }
        }
        // Les interventions se rangent dans le dossier d'une année.
        here != null && (here.id == settings.folder?.id || settings.olderFolders.any { it.id == here.id }) -> {
            MainAction("Nouvelle intervention", free && idle) { onName(Naming.INTERVENTION) }
            QuietAction("Nouveau dossier", free && idle, Modifier.fillMaxWidth()) { onName(Naming.FOLDER) }
        }
        here != null -> MainAction("Nouveau dossier", free && idle) { onName(Naming.FOLDER) }
        ui.search != null -> MainAction("Nouvelle recherche", free) { DeskModel.home() }
        wanted.isBlank() -> MainAction("Ouvrez un dossier ou cherchez", false) {}
        else -> MainAction("Chercher", free) { DeskModel.search(context, wanted) }
    }
    if (confirming) {
        ConfirmDialog(
            "Mettre à la corbeille ?",
            // Deux phrases, toutes les conséquences : délai, retour possible, et ce que devient la carte.
            "${files(count)}, dans la corbeille de Google Drive, vidée au bout de 30 jours et d'où l'appli ne peut rien ressortir.\n\n" +
                "La carte d'origine repasse à « Ne pas formater », même s'il reste un autre exemplaire dans Drive.",
            "Mettre à la corbeille", { DeskModel.trash(context) }, { confirming = false }, dismiss = "Garder dans Drive",
        )
    }
}

@Composable
private fun AddFavorite(free: Boolean) {
    val context = LocalContext.current
    val google = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        DeskModel.onFavoriteAnswer(context, it.data)
    }
    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryAction("Ajouter un dossier existant", free) {
            DeskModel.addFavorite(context) { google.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
        }
        Detail("Pour l'intervention d'un autre bénévole : choisie une fois dans Google, elle reste en favori.")
    }
}

/** Case à cocher seulement si l'appli a envoyé ce fichier : elle ne peut rien faire des autres. */
@Composable
private fun FileLine(entry: DriveEntry, chosen: Boolean) {
    val toggle = if (entry.sent) Modifier.toggleable(chosen, role = Role.Checkbox) { DeskModel.toggle(entry) } else Modifier
    Row(
        Modifier.line(chosen).then(toggle).heightIn(min = 60.dp).padding(horizontal = LINE_INSET, vertical = 16.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(ICON_GAP),
    ) {
        if (entry.sent) Box(Modifier.heightIn(min = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }), contentAlignment = Alignment.Center) {
            Checkbox(chosen, onCheckedChange = null)
        } else LeadIcon(
            // La case ne grandit pas avec la police : l'icône non plus, pour que les noms restent sur une même verticale.
            R.drawable.ic_file, EsamColors.textSecondary, size = 24.dp / LocalDensity.current.fontScale.coerceIn(1f, LARGEST_ICON),
        )
        Column(Modifier.weight(1f)) {
            LongNames(entry.name, MaterialTheme.typography.bodyLarge)
            if (!entry.sent) Detail("Pas envoyé par l'appli")
        }
        // Au bord droit, chiffres de même largeur : les tailles se comparent d'une ligne à l'autre.
        entry.size?.let { Text(readable(formatBytes(it)), color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium.tabular()) }
    }
}

@Composable
private fun NameForm(
    title: String, about: String, label: String, initial: String, action: String, level: Int, enabled: Boolean, busy: String?, onClose: () -> Unit, onDone: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    ScreenFrame(
        title, onClose, level = level,
        action = {
            MainAction(action, enabled && name.isNotBlank(), busy) {
                onClose()
                onDone(name)
            }
        },
    ) {
        ScrollBody {
            if (!enabled) Notice("Un travail est en cours : attendez sa fin.", Tone.INFO)
            Body(about)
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

/** Largeur, à taille de police normale, sous laquelle « Renommer » et « Corbeille » passent l'un sous l'autre. */
private val SIDE_BY_SIDE = 260.dp
