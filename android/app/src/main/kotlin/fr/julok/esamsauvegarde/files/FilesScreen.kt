// Onglet Fichiers : contenu de la carte, du SSD ou de Drive, avec les trois voyants de chaque fichier.
package fr.julok.esamsauvegarde.files

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.presence.Place
import fr.julok.esamsauvegarde.core.presence.SeenFolder
import fr.julok.esamsauvegarde.core.presence.isMoving
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.send.SendModel
import fr.julok.esamsauvegarde.ui.Alert
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.SecondaryAction
import kotlinx.coroutines.delay

private const val WATCH_MS = 5_000L

/** Défile de lui-même. */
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
    // Dossier ouvert : ses fichiers en haut de l'écran, le choix du support juste au-dessus.
    LaunchedEffect(ui.path) { list.scrollToItem(if (ui.path.isEmpty()) 0 else 1) }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "supports") {
            SupportsChoice(ui.place, { if (it in ui.loading) "lecture en cours..." else if (it in ui.problems) "non lu" else null }, FilesModel::show)
        }
        item(key = "commandes") { Commands(ui, names[ui.place] ?: SupportNames.fallback(ui.place)) }
        items(ui.folders, key = { "dossier:${it.key}" }) { FolderLine(it) }
        items(ui.rows, key = { "fichier:${it.file.key}" }) { FileLine(it, names, phase) }
    }
}

@Composable
private fun Commands(ui: FilesUi, name: String) {
    val context = LocalContext.current
    var legend by rememberSaveable { mutableStateOf(false) }
    val loading = ui.place in ui.loading
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryAction(if (ui.loading.isEmpty()) "Actualiser" else "Lecture...", ui.loading.isEmpty(), Modifier.weight(1f)) { FilesModel.refresh(context) }
            SecondaryAction("Légende", true, Modifier.weight(1f)) { legend = !legend }
        }
        if (legend) Legend()
        if (ui.place !in ui.problems) PathLine(name, ui.path)
        ui.problems[ui.place]?.let { Alert(it, EsamColors.warning) }
        if (ui.unreadable.isNotEmpty()) {
            Alert("Illisible sur la carte : ${ui.unreadable.take(3).joinToString(", ")}. Nettoyez les contacts, puis appuyez sur « Actualiser ».")
        }
        if (ui.place == Place.DRIVE && ui.place !in ui.problems) {
            Body("Google ne montre ici que ce que l'appli a envoyé ou créé. Un fichier envoyé autrement n'apparaît pas.", EsamColors.textSecondary)
        }
        if (ui.isEmpty && !loading && ui.place !in ui.problems) Body("Aucun fichier ici.")
    }
}

/** Où l'on est, avec le retour au dossier précédent. */
@Composable
private fun PathLine(name: String, path: List<SeenFolder>) = Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
    if (path.isNotEmpty()) {
        IconButton({ FilesModel.back() }, Modifier.size(56.dp).semantics { contentDescription = "Dossier précédent" }) {
            SignIcon(Sign.BACK, EsamColors.accent)
        }
    }
    Column(Modifier.weight(1f)) {
        if (path.isNotEmpty()) {
            Text((listOf(name) + path.dropLast(1).map { it.name }).joinToString(" / "), color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium)
        }
        Text(path.lastOrNull()?.name ?: name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Même fond pour un dossier et un fichier : les deux se touchent. */
private fun Modifier.line(label: String, onClick: () -> Unit) = fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(EsamColors.surface)
    .clickable(onClickLabel = label, onClick = onClick).heightIn(min = 56.dp).padding(12.dp)

@Composable
private fun FolderLine(folder: SeenFolder) = Row(
    Modifier.line("Ouvrir le dossier") { FilesModel.open(folder) },
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    SignIcon(Sign.FOLDER, EsamColors.accent)
    Text(folder.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    SignIcon(Sign.NEXT, EsamColors.textSecondary)
}

/** Un appui déplie l'explication des trois voyants. */
@Composable
private fun FileLine(row: SeenRow, names: Map<Place, String>, phase: State<Float>) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.line(if (open) "Masquer le détail" else "Voir le détail") { open = !open },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(row.file.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            SignIcon(if (open) Sign.LESS else Sign.MORE, EsamColors.textSecondary)
        }
        // Police agrandie : les voyants passent à la ligne au lieu d'être coupés.
        FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(formatBytes(row.file.size), Modifier.padding(end = 12.dp), color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium)
            PresenceLights(row.presences, phase)
        }
        if (open) {
            for ((place, presence) in row.presences) {
                Text("${names[place] ?: SupportNames.fallback(place)} : ${presence.detail}", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
