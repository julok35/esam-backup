// Choix des fichiers par lesquels commencer la copie, sur l'écran d'une carte analysée.
package fr.julok.esamsauvegarde.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.core.backup.CopyOrder
import fr.julok.esamsauvegarde.core.backup.MediaType
import fr.julok.esamsauvegarde.core.backup.Sensor
import fr.julok.esamsauvegarde.core.backup.mediaTypeOf
import fr.julok.esamsauvegarde.core.backup.sensorOf
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.FoldLine
import fr.julok.esamsauvegarde.ui.RadioLine
import fr.julok.esamsauvegarde.ui.SectionTitle
import fr.julok.esamsauvegarde.ui.files

/** Replié : le choix gardé convient le plus souvent, et reste lisible sans rien ouvrir. */
@Composable
internal fun OrderFold(order: CopyOrder, toCopy: List<ImportCandidate>, onChange: (CopyOrder) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val shown = remember(toCopy, order) { order.limitedTo(toCopy.map { it.name }) }
    SectionTitle("Par quoi commencer ?")
    FoldLine(shown.label, open) { open = !open }
    if (open) OrderSection(order, toCopy, onChange)
}

/** « Vidéos, Thermique (T), puis le reste. Les plus récents d'abord ». */
private val CopyOrder.label: String
    get() {
        val dates = if (newestFirst) "Les plus récents d'abord" else "Les plus anciens d'abord"
        val priority = types.sorted().map { it.label } + sensors.sorted().map { it.label }
        return if (priority.isEmpty()) dates else "${priority.joinToString(", ")}, puis le reste. $dates"
    }

/** [toCopy] : fichiers pas encore sauvegardés. Seuls les types et caméras qu'ils contiennent sont proposés. */
@Composable
internal fun OrderSection(order: CopyOrder, toCopy: List<ImportCandidate>, onChange: (CopyOrder) -> Unit) {
    val types = remember(toCopy) { toCopy.mapNotNullTo(HashSet()) { mediaTypeOf(it.name) } }
    val sensors = remember(toCopy) { toCopy.mapNotNullTo(HashSet()) { sensorOf(it.name) } }
    val first = remember(toCopy, order) {
        val shown = order.limitedTo(toCopy.map { it.name })
        if (shown.hasPriority) toCopy.filter { shown.isFirst(it.name) } else null
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RadioLine("Les plus anciens d'abord", !order.newestFirst) { onChange(order.copy(newestFirst = false)) }
        RadioLine("Les plus récents d'abord", order.newestFirst) { onChange(order.copy(newestFirst = true)) }
        if (types.isNotEmpty() || sensors.isNotEmpty()) Body("À faire passer en premier, si vous le voulez :")
        Chips(MediaType.entries.filter { it in types }, { it.label }, { it in order.types }) { onChange(order.toggle(it)) }
        Chips(Sensor.entries.filter { it in sensors }, { it.label }, { it in order.sensors }) { onChange(order.toggle(it)) }
        if (first != null) {
            Body(
                if (first.isEmpty()) "Aucun fichier ne correspond aux deux choix à la fois : tout sera copié dans l'ordre des dates."
                else "D'abord ${files(first.size)}, ${formatBytes(first.sumOf { it.size })}. Puis tout le reste.",
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Chips(choices: List<T>, label: (T) -> String, selected: (T) -> Boolean, onToggle: (T) -> Unit) {
    if (choices.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (choice in choices) {
            FilterChip(
                selected(choice), { onToggle(choice) }, { Text(label(choice), style = MaterialTheme.typography.titleMedium) },
                Modifier.heightIn(min = 56.dp),
            )
        }
    }
}

private val MediaType.label: String
    get() = when (this) {
        MediaType.VIDEO -> "Vidéos"
        MediaType.PHOTO -> "Photos"
    }

private val Sensor.label: String
    get() = when (this) {
        Sensor.SCREEN -> "Écran (S)"
        Sensor.THERMAL -> "Thermique (T)"
        Sensor.ZOOM -> "Zoom (Z)"
        Sensor.WIDE -> "Grand angle (W)"
    }
