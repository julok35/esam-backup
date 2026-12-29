package fr.julok.esamsauvegarde.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.formatRate
import fr.julok.esamsauvegarde.run.JournalEntry
import fr.julok.esamsauvegarde.run.JournalStore
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.run.label
import fr.julok.esamsauvegarde.run.mainPhase
import fr.julok.esamsauvegarde.run.outcomeGap
import fr.julok.esamsauvegarde.run.outcomeLabel
import java.io.IOException
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun JournalsScreen(state: RunState?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { JournalStore(context.applicationContext) }
    var entries by remember { mutableStateOf<List<JournalEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val activeRunId = state?.takeIf { it.outcome == null }?.runId

    // Relue à l'ouverture de l'onglet, au début et à la fin d'un essai.
    LaunchedEffect(state?.runId, state?.outcome) {
        entries = withContext(Dispatchers.IO) { store.list() }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        error?.let { item { Text(it, color = EsamColors.failure) } }
        val list = entries
        when {
            list == null -> item { Text("Lecture des journaux", color = EsamColors.textSecondary) }
            list.isEmpty() -> item { Text("Aucun essai pour l'instant.", color = EsamColors.textSecondary) }
            else -> items(list, key = { it.runId }) { entry ->
                JournalCard(entry, running = entry.runId == activeRunId) {
                    scope.launch {
                        error = try {
                            share(context, store, entry.runId)
                            null
                        } catch (_: IOException) {
                            "Le journal n'a pas pu être préparé. Libérer de la place sur le téléphone, puis réessayer."
                        } catch (_: ActivityNotFoundException) {
                            "Aucune appli ne peut recevoir le journal."
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JournalCard(entry: JournalEntry, running: Boolean, onShare: () -> Unit) {
    val summary = entry.summary
    val kind = RunKind.entries.find { it.name == summary.kind }
    // Pas de fin écrite : l'appli a été fermée pendant l'essai. Jamais présenté comme terminé.
    val outcome = RunOutcome.entries.find { it.name == summary.outcome } ?: RunOutcome.INTERRUPTED
    val stats = kind?.let { summary.phases.find { stats -> stats.phase == it.mainPhase } }
    Column(
        Modifier.fillMaxWidth().background(EsamColors.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            listOfNotNull(displayDate(summary.startedAt), kind?.label).joinToString(", "),
            style = MaterialTheme.typography.titleMedium,
        )
        if (summary.title.isNotBlank()) Text(summary.title, color = EsamColors.textSecondary)
        if (running) {
            Text("En cours", fontWeight = FontWeight.SemiBold)
        } else {
            Text(outcomeLabel(outcome), color = outcomeColor(outcome), fontWeight = FontWeight.SemiBold)
            outcomeGap(outcome)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (summary.message.isNotBlank()) Text(summary.message, style = MaterialTheme.typography.bodyMedium)
        }
        Text("Volume : ${stats?.let { formatBytes(it.bytes) } ?: "-"}, vitesse moyenne : ${formatRate(stats?.averageSpeed)}")
        OutlinedButton(onClick = onShare, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text("Partager", color = EsamColors.text)
        }
    }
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
