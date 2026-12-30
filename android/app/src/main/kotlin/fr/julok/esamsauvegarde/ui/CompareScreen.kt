/* Comparaison des transferts terminés : quelle carte, quel matériel ou quel réseau va le plus vite. */
package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.journal.ComparisonLine
import fr.julok.esamsauvegarde.core.journal.compareRuns
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.formatRate
import fr.julok.esamsauvegarde.run.JournalEntry

@Composable
internal fun CompareScreen(entries: List<JournalEntry>, onBack: () -> Unit) {
    val runs = entries.map { it.summary }
    val groups = remember(entries) {
        listOf(
            "Copie vers le SSD, par appareil" to compareRuns(runs, Phase.COPY) { it.source },
            "Copie vers le SSD, par matériel branché" to compareRuns(runs, Phase.COPY) { it.hardware },
            "Envoi vers Drive, par réseau" to compareRuns(runs, Phase.UPLOAD) { run -> run.networks.sorted().joinToString(" et ").ifEmpty { null } },
        ).filter { it.second.isNotEmpty() }
    }
    ScreenFrame("Comparer les vitesses", onBack) {
        ScrollBody {
            if (groups.isEmpty()) EmptyState(R.drawable.ic_history, "Pas encore de quoi comparer", "Il faut au moins un transfert de 100 Mo fait avec cette version de l'appli.")
            groups.forEach { (title, lines) ->
                SectionTitle(title)
                Panel { lines.forEach { Line(it) } }
            }
            if (groups.isNotEmpty()) Detail("Vitesse moyenne pendant le transfert, pauses comprises. Les transferts de moins de 100 Mo ne comptent pas.")
        }
    }
}

@Composable
private fun Line(line: ComparisonLine) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Body(line.label)
        Detail("${line.runs} ${if (line.runs > 1) "transferts" else "transfert"}, ${formatBytes(line.bytes)}, maximum ${formatRate(line.maxSpeed)}")
    }
    Text(formatRate(line.averageSpeed), style = MaterialTheme.typography.titleMedium.tabular())
}
