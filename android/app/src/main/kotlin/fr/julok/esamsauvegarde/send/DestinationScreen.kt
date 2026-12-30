/* Choix du dossier de Drive, avec création d'une intervention ou d'un dossier libre. */
package fr.julok.esamsauvegarde.send

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.drive.yearFolderMismatch
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.naming.normalizeInterventionName
import fr.julok.esamsauvegarde.core.queue.FolderMode
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.Field
import fr.julok.esamsauvegarde.ui.FoldLine
import fr.julok.esamsauvegarde.ui.Ico
import fr.julok.esamsauvegarde.ui.InterventionFields
import fr.julok.esamsauvegarde.ui.ListBody
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.SwitchLine
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files
import java.time.LocalDate

/** Dossiers montrés d'office. */
private const val FIRST_FOLDERS = 5

private enum class Creation { INTERVENTION, FOLDER }

@Composable
internal fun DestinationScreen(ui: SendUi, mobileByDefault: Boolean) {
    var mobile by rememberSaveable { mutableStateOf(mobileByDefault) }
    var creating by rememberSaveable { mutableStateOf<Creation?>(null) }
    val cancel = { creating = null }
    BackHandler(enabled = creating != null, onBack = cancel)
    when (creating) {
        Creation.INTERVENTION -> NewIntervention(ui, cancel)
        Creation.FOLDER -> NewFolder(ui, cancel)
        null -> Folders(ui, mobile, { mobile = it }) { creating = it }
    }
}

@Composable
private fun Folders(ui: SendUi, mobile: Boolean, onMobile: (Boolean) -> Unit, onCreate: (Creation) -> Unit) {
    val context = LocalContext.current
    val plan = ui.finalPlan ?: return
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val favorites = drive.favorites.filter { favorite -> ui.driveFolders.none { it.id == favorite.id } }
    val here = ui.drivePath.lastOrNull()?.name.orEmpty()
    val free = ui.busy == null
    val recreated = plan.files.firstOrNull()?.path?.firstOrNull()?.takeIf { ui.mode == FolderMode.KEEP_FOLDER && ui.hasFolders }
    val root = ui.drivePath.firstOrNull()?.name.orEmpty()
    val year = yearFolderMismatch(root, ui.interventionYear)?.let { it to Tone.WARNING }
        ?: otherYearNote(root, ui.interventionYear, LocalDate.now().year)?.let { it to Tone.INFO }
    var showAll by rememberSaveable(here) { mutableStateOf(false) }
    val all = ui.sortedDriveFolders
    // Les plus probables sont en tête : la suite ne doit pas enterrer le réglage du réseau.
    val shown = if (showAll || all.size <= FIRST_FOLDERS + 1) all else all.take(FIRST_FOLDERS)
    ScreenFrame(
        "Où l'envoyer ?",
        onBack = { SendModel.back(context) },
        action = {
            Detail(
                (if (recreated != null) "« $recreated » sera créé dans « $here », ou complété s'il existe déjà."
                else "${files(plan.files.size)} directement dans « $here ».") +
                    // Le réglage est sous la liste des dossiers : le choix en cours se lit ici.
                    if (mobile) " Wi-Fi et données mobiles." else " Wi-Fi seulement.",
                EsamColors.text,
            )
            MainAction("Envoyer ici, ${formatBytes(plan.bytes)}", free, ui.busy) { SendModel.launch(context, mobile) }
        },
    ) {
        ListBody {
            ui.error?.let { item { Notice(it) } }
            year?.let { (text, tone) -> item(key = "annee") { Notice(text, tone) } }
            item { Text((listOf("Google Drive") + ui.drivePath.map { it.name }).joinToString(" / "), style = MaterialTheme.typography.titleLarge) }
            if (ui.drivePath.size == 1) {
                items(favorites, key = { "favori ${it.id}" }) { folder ->
                    FolderLine(R.drawable.ic_folder, "${folder.name} (favori)", free) { SendModel.openFavorite(context, folder.id) }
                }
                item { FolderLine(R.drawable.ic_create_folder, "Nouvelle intervention", free) { onCreate(Creation.INTERVENTION) } }
            }
            item { FolderLine(R.drawable.ic_create_folder, "Nouveau dossier", free) { onCreate(Creation.FOLDER) } }
            items(shown, key = { it.id }) { folder: DriveItem ->
                FolderLine(R.drawable.ic_folder, folder.name, free) { SendModel.openDriveFolder(context, folder) }
            }
            if (shown.size < all.size) {
                item(key = "suite") { FoldLine("Voir les ${all.size - shown.size} autres dossiers", false) { showAll = true } }
            }
            item { Detail("Seuls les dossiers créés par l'appli et vos favoris apparaissent ici. Les favoris se choisissent dans « Ranger dans Drive ».") }
            item(key = "reseau") {
                SwitchLine(
                    "Utiliser aussi les données mobiles",
                    if (mobile) "Jusqu'à ${formatBytes(plan.bytes)} sur votre forfait, un peu plus en cas de coupure." else "Sinon, l'envoi attend le Wi-Fi.",
                    mobile, onChange = onMobile,
                )
            }
        }
    }
}

@Composable
private fun FolderLine(icon: Int, name: String, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).heightIn(min = 56.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Ico(icon, tint = EsamColors.accent)
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Ico(R.drawable.ic_chevron_right, tint = EsamColors.textSecondary)
}

@Composable
private fun NewIntervention(ui: SendUi, onDone: () -> Unit) {
    val context = LocalContext.current
    val guess = ui.interventionGuess
    InterventionForm(ui.date, SendModel::moveDate, guess?.animals.orEmpty(), guess?.place.orEmpty(), true, ui.busy, onDone) { animals, place ->
        SendModel.createIntervention(context, animals, place)
    }
}

/** Dossier d'une nouvelle intervention, au nom convenu. Commun à l'envoi et au rangement. */
@Composable
internal fun InterventionForm(
    date: LocalDate, onMoveDate: (Long) -> Unit, knownAnimals: String, knownPlace: String, enabled: Boolean, busy: String?,
    onDone: () -> Unit, onCreate: (animals: String, place: String) -> Unit,
) {
    var animals by rememberSaveable { mutableStateOf(knownAnimals) }
    var place by rememberSaveable { mutableStateOf(knownPlace) }
    val name = normalizeInterventionName(date, animals, place)
    val free = busy == null
    ScreenFrame(
        "Nouvelle intervention",
        onBack = onDone,
        action = {
            Detail(name?.let { "Dossier : $it" } ?: "Indiquez l'animal ou la commune.", EsamColors.text)
            MainAction("Créer ce dossier", enabled && free && name != null, busy) {
                onCreate(animals, place)
                onDone()
            }
        },
    ) {
        ScrollBody {
            InterventionFields(date, onMoveDate, animals, { animals = it }, place, { place = it }, free, last = true)
        }
    }
}

@Composable
private fun NewFolder(ui: SendUi, onDone: () -> Unit) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf("") }
    ScreenFrame(
        "Nouveau dossier",
        onBack = onDone,
        action = {
            MainAction("Créer ce dossier", ui.busy == null && name.isNotBlank(), ui.busy) {
                SendModel.createFolder(context, name)
                onDone()
            }
        },
    ) {
        ScrollBody {
            Body("Dans « ${ui.drivePath.lastOrNull()?.name.orEmpty()} »")
            Field("Nom du dossier, par exemple Jour3", name, { name = it }, last = true)
        }
    }
}
