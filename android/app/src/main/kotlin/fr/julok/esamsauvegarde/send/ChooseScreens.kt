/* Choix de ce qui part vers Drive : parcours du SSD, puis vérification du total. */
package fr.julok.esamsauvegarde.send

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.presence.Place
import fr.julok.esamsauvegarde.core.queue.FolderMode
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.files.SupportNames
import fr.julok.esamsauvegarde.files.supportNames
import fr.julok.esamsauvegarde.ui.CheckLine
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EmptyState
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.FoldLine
import fr.julok.esamsauvegarde.ui.Ico
import fr.julok.esamsauvegarde.ui.ListBody
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.RadioLine
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files
import fr.julok.esamsauvegarde.ui.number
import fr.julok.esamsauvegarde.ui.rowPanel

@Composable
internal fun BrowseScreen(ui: SendUi) {
    val context = LocalContext.current
    val ssd = supportNames()[Place.SSD] ?: SupportNames.fallback(Place.SSD)
    val free = ui.busy == null
    ScreenFrame(
        ui.path.lastOrNull()?.name ?: ssd,
        onBack = { SendModel.back(context) },
        name = true,
        action = {
            // Rien à cocher ici : le bouton fait ce que dit le message.
            if (ui.entries.isEmpty() && ui.chosen.isEmpty() && free && ui.error == null) MainAction("Revenir en arrière") { SendModel.back(context) }
            else MainAction(
                when (ui.chosen.size) {
                    0 -> "Cochez ce qu'il faut envoyer"
                    1 -> "Continuer avec 1 élément"
                    else -> "Continuer avec ${number(ui.chosen.size)} éléments"
                },
                free && ui.chosen.isNotEmpty(), ui.busy,
            ) { SendModel.review(context) }
        },
    ) {
        ListBody(gap = 8.dp) {
            ui.error?.let { item { Notice(it) } }
            if (ui.entries.isNotEmpty()) item { Detail("Cochez un dossier pour l'envoyer en entier, ou appuyez sur son nom pour l'ouvrir.") }
            else if (free && ui.error == null) item { EmptyState(R.drawable.ic_folder, "Ce dossier est vide", "Revenez en arrière pour en choisir un autre.") }
            if (ui.entries.size > 1) {
                item(key = "tout") {
                    val all = ui.chosen.size == ui.entries.size
                    CheckLine("Tout sélectionner", null, all, { SendModel.chooseAll(!all) })
                }
            }
            items(ui.entries, key = { it.id }) { EntryLine(it, it.id in ui.chosen, free) }
            if (ui.path.isNotEmpty()) {
                item(key = "chemin") { Detail("Emplacement : $ssd / ${ui.path.joinToString(" / ") { it.name }}") }
            }
        }
    }
}

/** Case à gauche pour choisir ; le nom ouvre un dossier, ou coche un fichier. */
@Composable
private fun EntryLine(entry: LocalEntry, chosen: Boolean, free: Boolean) {
    val context = LocalContext.current
    Row(Modifier.rowPanel(chosen), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(56.dp).toggleable(chosen, role = Role.Checkbox) { SendModel.toggle(entry) }
                .semantics { contentDescription = "Choisir ${entry.name}" },
            contentAlignment = Alignment.Center,
        ) { Checkbox(chosen, onCheckedChange = null) }
        Row(
            Modifier.weight(1f).clickable(enabled = free) { if (entry.isFolder) SendModel.openFolder(context, entry) else SendModel.toggle(entry) }
                .heightIn(min = 56.dp).padding(end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Ico(if (entry.isFolder) R.drawable.ic_folder else R.drawable.ic_file, tint = if (entry.isFolder) EsamColors.accent else EsamColors.textSecondary)
            Text(entry.name, Modifier.weight(1f), style = if (entry.isFolder) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
            if (entry.isFolder) Ico(R.drawable.ic_chevron_right, tint = EsamColors.textSecondary) else Detail(formatBytes(entry.size))
        }
    }
}

@Composable
internal fun ReviewScreen(ui: SendUi) {
    val context = LocalContext.current
    val plan = ui.plan ?: return
    val final = ui.finalPlan ?: return
    val free = ui.busy == null
    var showFiles by rememberSaveable { mutableStateOf(false) }
    ScreenFrame(
        "Vérifier l'envoi",
        onBack = { SendModel.back(context) },
        action = {
            MainAction("Choisir où l'envoyer", free && final.files.isNotEmpty(), ui.busy) { SendModel.chooseDestination(context) }
        },
    ) {
        ListBody {
            ui.error?.let { item { Notice(it) } }
            item { Text(plan.title, color = EsamColors.text, style = MaterialTheme.typography.titleLarge) }
            item { Text("${files(final.files.size)}, ${formatBytes(final.bytes)}", style = MaterialTheme.typography.headlineMedium) }
            if (plan.incomplete.isNotEmpty()) {
                item {
                    Notice(
                        "Laissé de côté, jamais terminé sur le SSD : ${files(plan.incomplete.size)}, dont ${plan.incomplete.take(3).joinToString(", ")}",
                        Tone.WARNING,
                    )
                }
            }
            if (plan.broken.isNotEmpty()) {
                item { Notice("Vidéo découpée dont un morceau manque, laissée de côté : ${plan.broken.take(3).joinToString(", ")}") }
            }
            if (ui.hasFolders) {
                item {
                    RadioLine("Recréer le dossier dans Drive", ui.mode == FolderMode.KEEP_FOLDER, "Avec le même nom que sur le SSD.") {
                        if (free) SendModel.review(context, FolderMode.KEEP_FOLDER)
                    }
                }
                item {
                    RadioLine("Envoyer seulement son contenu", ui.mode == FolderMode.CONTENTS_ONLY, "Dans un dossier de Drive que vous choisirez.") {
                        if (free) SendModel.review(context, FolderMode.CONTENTS_ONLY)
                    }
                }
            }
            item(key = "liste") {
                FoldLine(if (plan.files.size > 1) "Voir les ${files(plan.files.size)}" else "Voir le fichier", showFiles) { showFiles = !showFiles }
            }
            if (showFiles) {
                item(key = "tout") {
                    val all = ui.unticked.isEmpty()
                    CheckLine("Tout sélectionner", null, all, { SendModel.tickAll(!all) })
                }
                items(plan.files, key = { it.key }) { file ->
                    CheckLine(
                        (file.path + file.name).joinToString(" / "), formatBytes(file.size), file.key !in ui.unticked, { SendModel.tick(file.key) },
                    )
                }
            }
        }
    }
}
