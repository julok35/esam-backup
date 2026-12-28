package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.formatDuration
import fr.julok.esamsauvegarde.core.metrics.formatRate
import fr.julok.esamsauvegarde.core.metrics.percentDone
import fr.julok.esamsauvegarde.core.metrics.phaseLabel
import fr.julok.esamsauvegarde.core.metrics.remainingMs
import fr.julok.esamsauvegarde.core.metrics.thermalLabel
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.run.label
import fr.julok.esamsauvegarde.run.mainPhase
import fr.julok.esamsauvegarde.run.outcomeGap
import fr.julok.esamsauvegarde.run.outcomeLabel

/** Essai en cours ou dernier essai terminé. */
@Composable
fun RunPanel(state: RunState, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.background(EsamColors.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("${state.kind.label}, ${state.title}", color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium)
        if (state.outcome == null) Running(state, onCancel) else Finished(state)
        SpeedChart(state.samples, showNetwork = state.kind.mainPhase == Phase.UPLOAD)
    }
}

@Composable
private fun Running(state: RunState, onCancel: () -> Unit) {
    val percent = percentDone(state.bytesDone, state.bytesTotal)
    Text(
        listOfNotNull(phaseLabel(state.phase), percent?.takeIf { state.overall == null }?.let { "$it %" }).joinToString(" : "),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
    )
    val overall = state.overall
    if (overall != null) Text(overall.text, style = MaterialTheme.typography.titleMedium)
    val barPercent = if (overall == null) percent else percentDone(overall.bytesDone, overall.bytesTotal)
    if (barPercent != null) {
        LinearProgressIndicator(
            progress = { barPercent / 100f },
            modifier = Modifier.fillMaxWidth(),
            color = state.phase.color,
            trackColor = EsamColors.grid,
        )
    }
    if (state.message.isNotBlank()) Text(state.message)
    val stats = state.phases.find { it.phase == state.phase } ?: state.phases.find { it.phase == state.kind.mainPhase }
    val remaining = if (state.phase == Phase.WAITING) null else remainingMs(
        // La moyenne est plus stable pour une longue série de fichiers.
        overall?.bytesDone ?: state.bytesDone, overall?.bytesTotal ?: state.bytesTotal,
        if (overall == null) state.currentSpeed else stats?.averageSpeed ?: 0.0,
    )
    Figures(
        "Vitesse actuelle" to formatRate(state.currentSpeed),
        "Moyenne" to formatRate(stats?.averageSpeed),
        "Maximum" to formatRate(stats?.maxSpeed),
        "Volume" to if (state.bytesTotal > 0) "${formatBytes(state.bytesDone)} sur ${formatBytes(state.bytesTotal)}" else "-",
        (if (overall == null) "Reste pour cette étape" else "Temps restant") to (remaining?.let(::formatDuration) ?: "-"),
        "Téléphone" to thermalLabel(state.samples.lastOrNull()?.device?.thermalStatus),
    )
    StopButton(onCancel)
}

@Composable
private fun Finished(state: RunState) {
    val outcome = state.outcome ?: return
    Text(
        outcomeLabel(outcome),
        color = outcomeColor(outcome),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
    )
    outcomeGap(outcome)?.let { Text(it, color = outcomeColor(outcome)) }
    if (state.message.isNotBlank()) Text(state.message)
    for (stats in state.phases) {
        Text(
            "${phaseLabel(stats.phase)} : ${formatBytes(stats.bytes)} en ${formatDuration(stats.activeMs)}, " +
                "moyenne ${formatRate(stats.averageSpeed)}, maximum ${formatRate(stats.maxSpeed)}",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Text(
        "Téléphone à la fin : ${thermalLabel(state.samples.lastOrNull()?.device?.thermalStatus)}",
        color = EsamColors.textSecondary,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Figures(vararg figures: Pair<String, String>) {
    FlowRow(
        Modifier.fillMaxWidth(),
        maxItemsInEachRow = 3,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((label, value) in figures) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(label, color = EsamColors.textSecondary, style = MaterialTheme.typography.labelMedium)
                Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun StopButton(onCancel: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { confirming = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text("Arrêter", color = EsamColors.text)
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Arrêter ?") },
            text = { Text("Le transfert en cours ne sera pas terminé. Les fichiers d'origine ne sont pas touchés.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirming = false
                        onCancel()
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = EsamColors.failure, contentColor = Color.Black),
                ) { Text("Arrêter") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Continuer") }
            },
        )
    }
}
