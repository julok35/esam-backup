/* Historique des sauvegardes et des envois : résultat, explication et partage du journal. */
package fr.julok.esamsauvegarde.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.Sample
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.formatDuration
import fr.julok.esamsauvegarde.core.metrics.formatRate
import fr.julok.esamsauvegarde.run.JournalEntry
import fr.julok.esamsauvegarde.run.JournalStore
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.Runs
import fr.julok.esamsauvegarde.run.label
import fr.julok.esamsauvegarde.run.mainPhase
import fr.julok.esamsauvegarde.run.outcomeGap
import fr.julok.esamsauvegarde.run.outcomeLabel
import fr.julok.esamsauvegarde.run.withoutFormatPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

@Composable
internal fun HistoryScreen(runs: Runs) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { JournalStore(context.applicationContext) }
    var entries by remember { mutableStateOf<List<JournalEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var comparing by rememberSaveable { mutableStateOf(false) }
    val active = runs.active.map { it.runId }

    // Relu à l'ouverture de l'écran, au début et à la fin d'un travail.
    LaunchedEffect(runs.all.map { it.runId to it.outcome }) {
        entries = withContext(Dispatchers.IO) { store.list() }
    }
    val share: (String) -> Unit = { runId ->
        scope.launch {
            error = try {
                share(context, store, runId)
                null
            } catch (_: IOException) {
                "Le journal n'a pas pu être préparé. Libérez de la place sur le téléphone, puis réessayez."
            } catch (_: ActivityNotFoundException) {
                "Aucune appli ne peut recevoir le journal."
            }
        }
    }

    if (comparing) {
        BackHandler { comparing = false }
        CompareScreen(entries.orEmpty(), onBack = { comparing = false })
        return
    }
    ScreenFrame("Historique") {
        ListBody {
            error?.let { item { Notice(it) } }
            val list = entries
            when {
                list == null -> item { Detail("Lecture de l'historique...") }
                list.isEmpty() -> item { Body("Rien pour l'instant. Chaque sauvegarde et chaque envoi apparaîtra ici, avec son résultat.") }
                else -> {
                    item(key = "comparer") { SecondaryAction("Comparer les vitesses") { comparing = true } }
                    items(list, key = { it.runId }) { entry ->
                        HistoryLine(
                            entry, running = entry.runId in active, open = entry.runId == opened,
                            onToggle = { opened = if (opened == entry.runId) null else entry.runId }, onShare = { share(entry.runId) },
                        )
                    }
                }
            }
        }
    }
}

/** Le résultat d'un coup d'œil. Un appui montre l'explication et le partage du journal. */
@Composable
private fun HistoryLine(entry: JournalEntry, running: Boolean, open: Boolean, onToggle: () -> Unit, onShare: () -> Unit) {
    val summary = entry.summary
    val kind = RunKind.entries.find { it.name == summary.kind }
    // Pas de fin écrite : l'appli a été fermée pendant le travail. Jamais présenté comme terminé.
    val outcome = RunOutcome.entries.find { it.name == summary.outcome } ?: RunOutcome.INTERRUPTED
    val tone = if (running) Tone.INFO else outcome.tone
    val stats = kind?.let { summary.phases.find { stats -> stats.phase == it.mainPhase } }
    // Intervention et appareil, absents des sauvegardes faites par une version plus ancienne.
    val subject = summary.title.takeIf { kind == RunKind.BACKUP && " / " in it }
    Column(
        Modifier.fillMaxWidth().clip(PanelShape).panel()
            .clickable(role = Role.Button, onClickLabel = if (open) "Cacher le détail" else "Voir le détail", onClick = onToggle).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Ico(tone.icon, tint = EsamColors.of(tone))
            Column(Modifier.weight(1f)) {
                Text(subject?.substringBefore(" / ") ?: kind?.label ?: "Travail", style = MaterialTheme.typography.titleMedium)
                if (subject != null) Detail("${kind?.label}, ${subject.substringAfter(" / ")}")
                Text(if (running) "En cours" else outcomeLabel(outcome), color = EsamColors.of(tone), style = MaterialTheme.typography.bodyLarge)
                Detail(listOfNotNull(displayDate(summary.startedAt), stats?.let { formatBytes(it.bytes) }).joinToString(", "))
            }
            Ico(R.drawable.ic_expand_more, tint = EsamColors.textSecondary, modifier = Modifier.rotate(if (open) 180f else 0f))
        }
        if (open) {
            if (subject == null && summary.title.isNotBlank() && summary.title != kind?.label) Detail(summary.title)
            if (!running) {
                outcomeGap(outcome)?.let { Body(it) }
                MessageLines(withoutFormatPermission(summary.message).lines())
            }
            if (stats != null) Detail("Vitesse moyenne : ${formatRate(stats.averageSpeed)}, maximum : ${formatRate(stats.maxSpeed)}")
            Detail(
                listOfNotNull(
                    "Durée : ${formatDuration(summary.lastElapsedMs)}", summary.source?.let { "Appareil : $it" },
                    summary.networks.takeIf { it.isNotEmpty() }?.let { "Réseau : ${it.joinToString(" et ")}" }, summary.hardware?.let { "Matériel : $it" },
                ).joinToString("\n"),
            )
            // Celle d'un travail en cours est dans son écran, à jour.
            if (!running) SavedChart(entry.runId, showNetwork = kind?.mainPhase == Phase.UPLOAD)
            SecondaryAction("Partager le journal", onClick = onShare)
        }
    }
}

@Composable
private fun SavedChart(runId: String, showNetwork: Boolean) {
    val context = LocalContext.current
    val samples by produceState<List<Sample>>(emptyList(), runId) {
        value = withContext(Dispatchers.IO) { JournalStore(context.applicationContext).samples(runId) }
    }
    if (samples.isNotEmpty()) SpeedChart(samples, showNetwork = showNetwork)
}

private fun displayDate(iso: String?): String = runCatching {
    OffsetDateTime.parse(iso).format(DateTimeFormatter.ofPattern("dd/MM/yyyy 'à' HH:mm"))
}.getOrDefault("Date inconnue")

/** Envoie le journal complet et son tableau à l'appli choisie, en lecture seule. */
private suspend fun share(context: Context, store: JournalStore, runId: String) {
    val uris = withContext(Dispatchers.IO) {
        store.prepareExport(runId).map { FileProvider.getUriForFile(context, "${context.packageName}.export", it) }
    }
    val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = "*/*"
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(uris))
        putExtra(Intent.EXTRA_SUBJECT, "ESAM Sauvegarde, journal $runId")
        // Le droit de lecture suit les fichiers listés ici.
        clipData = ClipData.newRawUri("Journal", uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Partager le journal"))
}
