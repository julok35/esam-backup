// Onglet Fichiers : contenu de la carte, du SSD ou de Drive, avec les trois voyants de chaque fichier.
package fr.julok.esamsauvegarde.files

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.presence.Place
import fr.julok.esamsauvegarde.core.presence.isMoving
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.send.SendModel
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EmptyState
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.FoldSign
import fr.julok.esamsauvegarde.ui.Folded
import fr.julok.esamsauvegarde.ui.FolderRow
import fr.julok.esamsauvegarde.ui.LINE_INSET
import fr.julok.esamsauvegarde.ui.ListBody
import fr.julok.esamsauvegarde.ui.Loading
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.Rule
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.Title
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.line
import fr.julok.esamsauvegarde.ui.readable
import fr.julok.esamsauvegarde.ui.tabular
import kotlinx.coroutines.delay

private const val WATCH_MS = 5_000L

@Composable
internal fun FilesScreen() {
    val context = LocalContext.current
    val ui by FilesModel.state.collectAsStateWithLifecycle()
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    val names = supportNames()
    val finished = runs.all.filter { it.outcome != null }.joinToString(" ") { it.runId }
    var seen by rememberSaveable { mutableStateOf(finished) }
    LaunchedEffect(finished) {
        // Une copie ou un envoi vient de finir : relire ce qui est vraiment arrivé.
        if (finished.split(' ').any { it !in seen }) FilesModel.refresh(context)
        seen = finished
    }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        SendModel.open(context)
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            CopyModel.refresh(context)
            FilesModel.refresh(context, ifOld = true)
            while (true) {
                delay(WATCH_MS)
                FilesModel.watch(context)
            }
        }
    }
    BackHandler(enabled = ui.path.isNotEmpty()) { FilesModel.back() }
    val phase = blinkPhase(ui.rows.any { row -> row.presences.values.any { it.signal.isMoving } })

    val list = rememberLazyListState()
    // Chaque dossier s'ouvre à son début.
    LaunchedEffect(ui.path) { list.scrollToItem(0) }
    val name = names[ui.place] ?: SupportNames.fallback(ui.place)
    ScreenFrame(
        ui.path.lastOrNull()?.name ?: "Fichiers", if (ui.path.isEmpty()) null else FilesModel::back, name = ui.path.isNotEmpty(), level = ui.path.size,
        action = { Actions(ui.loading.isEmpty()) },
    ) {
        ListBody(list, gap = 0.dp) {
            // Dans un dossier, l'emplacement suffit : la place va aux fichiers. Le retour ramène au choix du support.
            if (ui.path.isEmpty()) item(key = "supports") {
                SupportsChoice(ui.place, { if (it in ui.loading) "Lecture..." else if (it in ui.problems) "Non lu" else null }, FilesModel::show)
            }
            item(key = "messages") { Messages(ui, name) }
            itemsIndexed(ui.folders, key = { _, it -> "dossier:${it.key}" }) { i, folder ->
                if (i > 0) Rule()
                FolderRow(folder.name) { FilesModel.open(folder) }
            }
            itemsIndexed(ui.rows, key = { _, it -> "fichier:${it.file.key}" }) { i, row ->
                if (i > 0 || ui.folders.isNotEmpty()) Rule()
                FileLine(row, names, phase)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Actions(free: Boolean) {
    val context = LocalContext.current
    var legend by rememberSaveable { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryAction(if (free) "Actualiser" else "Lecture...", free, Modifier.weight(1f)) { FilesModel.refresh(context) }
        SecondaryAction("Légende", modifier = Modifier.weight(1f)) { legend = true }
    }
    if (legend) {
        // Une aide, pas une question : elle glisse depuis le bas et se referme d'un geste.
        ModalBottomSheet({ legend = false }, sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)), containerColor = EsamColors.surface) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Title("Légende des voyants", MaterialTheme.typography.headlineSmall)
                Legend()
                SecondaryAction("Fermer") { legend = false }
            }
        }
    }
}

@Composable
private fun Messages(ui: FilesUi, name: String) = Column(Modifier.padding(top = if (ui.path.isEmpty()) 12.dp else 0.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val problem = ui.problems[ui.place]
    if (problem != null) Notice(problem, Tone.WARNING)
    else if (ui.path.isNotEmpty()) Detail((listOf(name) + ui.path.dropLast(1).map { it.name }).joinToString(" / ", prefix = "Dans "))
    if (ui.unreadable.isNotEmpty()) {
        Notice("Illisible sur la carte : ${ui.unreadable.take(3).joinToString(", ")}. Nettoyez les contacts, puis appuyez sur « Actualiser ».")
    }
    if (ui.place == Place.DRIVE && problem == null) {
        Detail("Seuls les fichiers envoyés par l'appli apparaissent.")
    }
    if (ui.isEmpty && ui.place !in ui.loading && problem == null) EmptyState(R.drawable.ic_folder, "Aucun fichier ici", null)
    if (ui.isEmpty && ui.place in ui.loading && problem == null) Loading("Lecture en cours...")
}

/** Un appui déplie l'explication des trois voyants. */
@Composable
private fun FileLine(row: SeenRow, names: Map<Place, String>, phase: State<Float>) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.line().clickable(onClickLabel = if (open) "Masquer le détail" else "Voir le détail") { open = !open }.padding(horizontal = LINE_INSET, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(row.file.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            FoldSign(open)
        }
        // Police agrandie : les voyants passent à la ligne au lieu d'être coupés.
        FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            PresenceLights(row.presences, phase)
            // Au bord droit, chiffres de même largeur : les tailles se comparent d'une ligne à l'autre.
            Text(readable(formatBytes(row.file.size)), color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium.tabular())
        }
        Folded(open) {
            for ((place, presence) in row.presences) {
                Text("${names[place] ?: SupportNames.fallback(place)} : ${presence.detail}", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
