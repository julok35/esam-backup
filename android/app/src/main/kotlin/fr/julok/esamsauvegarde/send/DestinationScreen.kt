/* Choix du dossier de Drive, avec création d'une intervention ou d'un dossier libre. */
package fr.julok.esamsauvegarde.send

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveFeedback
import fr.julok.esamsauvegarde.drive.rememberReconnect
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.Field
import fr.julok.esamsauvegarde.ui.FoldLine
import fr.julok.esamsauvegarde.ui.FolderRow
import fr.julok.esamsauvegarde.ui.InterventionFields
import fr.julok.esamsauvegarde.ui.ListBody
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.Rule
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
    if (ui.moving != null && ui.drivePath.isEmpty()) return NewYearFolder(ui, ui.moving)
    when (creating) {
        Creation.INTERVENTION -> NewIntervention(ui, cancel)
        Creation.FOLDER -> NewFolder(ui, cancel)
        null -> Folders(ui, mobile, { mobile = it }) { creating = it }
    }
}

@Composable
private fun Folders(ui: SendUi, mobile: Boolean, onMobile: (Boolean) -> Unit, onCreate: (Creation) -> Unit) {
    val context = LocalContext.current
    // Sans fichiers : rangement de Drive, hors de tout envoi.
    val plan = ui.finalPlan
    val moving = ui.moving
    val here = ui.drivePath.lastOrNull()?.name.orEmpty()
    val free = ui.busy == null
    val recreated = plan?.files?.firstOrNull()?.path?.firstOrNull()?.takeIf { ui.mode == FolderMode.KEEP_FOLDER && ui.hasFolders }
    val root = ui.drivePath.firstOrNull()?.name.orEmpty()
    val year = yearFolderMismatch(root, ui.interventionYear)?.let { it to Tone.WARNING }
        ?: otherYearNote(root, ui.interventionYear, LocalDate.now().year)?.let { it to Tone.INFO }
    var showAll by rememberSaveable(here) { mutableStateOf(false) }
    val all = ui.sortedDriveFolders
    // Les plus probables sont en tête : la suite ne doit pas enterrer le réglage du réseau.
    val shown = if (showAll || all.size <= FIRST_FOLDERS + 1) all else all.take(FIRST_FOLDERS)
    ScreenFrame(
        if (plan != null || moving != null) "Où l'envoyer ?" else "Dossiers de Drive",
        onBack = { SendModel.back(context) },
        action = {
            if (moving != null) {
                Detail(landingText(moving, ui.landing?.name.orEmpty()), EsamColors.text)
                MainAction("Envoyer ici, ${formatBytes(moving.bytes)}", free, ui.busy) { SendModel.moveHere(context) }
                return@ScreenFrame
            }
            if (plan == null) {
                Detail("Vous êtes dans « $here ».", EsamColors.text)
                MainAction("Terminer", free, ui.busy, SendModel::close)
                return@ScreenFrame
            }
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
        ListBody(gap = 0.dp) {
            ui.error?.let { item { Box(Modifier.padding(bottom = 12.dp)) { Notice(it) } } }
            if (plan != null || moving != null) year?.let { (text, tone) -> item(key = "annee") { Box(Modifier.padding(bottom = 16.dp)) { Notice(text, tone) } } }
            if (moving != null && moving.arrived > 0) {
                item(key = "arrives") {
                    danger(moving)?.let { Box(Modifier.padding(bottom = 16.dp)) { Notice(it, Tone.WARNING) } } ?: Text(
                        if (moving.arrived > 1) "Les ${files(moving.arrived)} déjà arrivés restent dans l'ancien dossier « ${moving.from} » et ne sont pas renvoyés."
                        else "Le fichier déjà arrivé reste dans l'ancien dossier « ${moving.from} » et n'est pas renvoyé.",
                        Modifier.padding(bottom = 16.dp), color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            item { Text((listOf("Google Drive") + ui.drivePath.map { it.name }).joinToString(" / "), style = MaterialTheme.typography.titleLarge) }
            if (ui.drivePath.size == 1) {
                item { FolderRow("Nouvelle intervention", R.drawable.ic_create_folder, free) { onCreate(Creation.INTERVENTION) } }
            }
            item { FolderRow("Nouveau dossier", R.drawable.ic_create_folder, free) { onCreate(Creation.FOLDER) } }
            items(shown, key = { it.id }) { folder: DriveItem ->
                Rule()
                FolderRow(folder.name, enabled = free) { SendModel.openDriveFolder(context, folder) }
            }
            if (shown.size < all.size) {
                item(key = "suite") { FoldLine("Voir les ${all.size - shown.size} autres dossiers", false) { showAll = true } }
            }
            item { Box(Modifier.padding(top = 8.dp, bottom = 16.dp)) { Detail("Dossiers créés par l'appli seulement.") } }
            if (plan != null) {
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
}

/** Le danger que courent les fichiers restés dans l'ancien dossier, ou null. */
private fun danger(moving: Moving) = moving.state.danger(moving.arrived, "l'ancien dossier « ${moving.from} »")

/** Où iront les fichiers, avec leurs sous-dossiers. */
internal fun landingText(moving: Moving, here: String): String = when (moving.tops.size) {
    0 -> "${files(moving.files)} directement dans « $here »."
    1 -> "« ${moving.tops.single()} » sera créé dans « $here », ou complété s'il existe déjà."
    else -> "${moving.tops.size} dossiers seront créés dans « $here », ou complétés s'ils existent déjà."
}

/** Le dossier de l'année est perdu lui aussi : seul Google peut en désigner un nouveau. La liste attend. */
@Composable
private fun NewYearFolder(ui: SendUi, moving: Moving) {
    val context = LocalContext.current
    val connecting by DriveEssay.busy.collectAsStateWithLifecycle()
    val choose = rememberReconnect { SendModel.chooseElsewhere(context) }
    val year = ui.interventionYear
    ScreenFrame(
        "Où l'envoyer ?",
        onBack = { SendModel.back(context) },
        action = { MainAction("Choisir le dossier de l'année", ui.busy == null && connecting == null, connecting ?: ui.busy, choose) },
    ) {
        ScrollBody {
            ui.error?.let { Notice(it) }
            DriveFeedback()
            val cause = "Le dossier de l'année a disparu de Drive, ou refuse les fichiers."
            Notice(listOfNotNull(cause, danger(moving), "Choisissez celui qui le remplace, par exemple « $year ».").joinToString("\n"), Tone.WARNING)
            Body("${files(moving.files)} à envoyer : la liste est gardée.")
            Detail("S'il n'existe pas encore, créez-le d'abord avec l'appli Google Drive. Les prochaines sauvegardes iront aussi dans ce dossier.")
        }
    }
}

@Composable
private fun NewIntervention(ui: SendUi, onDone: () -> Unit) {
    val context = LocalContext.current
    val guess = ui.interventionGuess
    var animals by rememberSaveable { mutableStateOf(guess?.animals.orEmpty()) }
    var place by rememberSaveable { mutableStateOf(guess?.place.orEmpty()) }
    val name = normalizeInterventionName(ui.date, animals, place)
    val free = ui.busy == null
    ScreenFrame(
        "Nouvelle intervention",
        onBack = onDone,
        action = {
            Detail(name?.let { "Dossier : $it" } ?: "Indiquez l'animal ou le lieu.", EsamColors.text)
            MainAction("Créer ce dossier", free && name != null, ui.busy) {
                SendModel.createIntervention(context, animals, place)
                onDone()
            }
        },
    ) {
        ScrollBody {
            InterventionFields(ui.date, SendModel::moveDate, animals, { animals = it }, place, { place = it }, free, last = true)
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
