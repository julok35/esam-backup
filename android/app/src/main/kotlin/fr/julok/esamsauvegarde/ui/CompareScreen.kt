/* Comparaison des transferts terminés : quelle carte, quel matériel ou quel réseau va le plus vite. */
package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
                lines.forEachIndexed { i, line ->
                    if (i > 0) Rule()
                    Line(line)
                }
            }
            if (groups.isNotEmpty()) Detail("Vitesse moyenne, pauses comprises, sans les transferts de moins de 100 Mo.")
        }
    }
}

/** Les vitesses au bord droit, l'une sous l'autre. Les précisions prennent toute la largeur, dessous. */
@Composable
private fun Line(line: ComparisonLine) = Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f)) { Body(line.label) }
        Text(formatRate(line.averageSpeed), style = MaterialTheme.typography.titleMedium.tabular())
    }
    Detail(meta("${line.runs} ${if (line.runs > 1) "transferts" else "transfert"}", formatBytes(line.bytes), "maximum ${formatRate(line.maxSpeed)}"))
}
