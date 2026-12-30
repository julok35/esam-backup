/* Interroge Android sur l'envoi en attente et le réseau, et rappelle un envoi arrêté dans les autres onglets. */
package fr.julok.esamsauvegarde.send

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.run.Lane
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.lane
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.Ico
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.files
import fr.julok.esamsauvegarde.ui.readable
import kotlinx.coroutines.delay

internal fun surroundings(context: Context): Surroundings {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val now = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
    return Surroundings(
        scheduled = SendJobService.isPending(context),
        // Mêmes conditions que la demande faite à Android, voir JobNetwork.request.
        network = when {
            now?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true -> NetworkState.NONE
            !now.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkState.NO_WIFI
            else -> NetworkState.READY
        },
    )
}

/** Null avant la première réponse, et juste après un geste ([keys]) : l'ancienne réponse serait trompeuse. */
@Composable
internal fun rememberSurroundings(vararg keys: Any?): Surroundings? {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var seen by remember(*keys) { mutableStateOf<Surroundings?>(null) }
    LaunchedEffect(lifecycle, *keys) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                seen = surroundings(context)
                delay(2_000)
            }
        }
    }
    return seen
}

/**
 * Rappel, dans les autres onglets, d'un envoi que rien ne relancera ou de fichiers en échec. L'envoi en cours a
 * déjà le sien. Rien à montrer sinon.
 */
@Composable
internal fun SendReminder(onOpen: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { SendModel.open(context) }
    val queue = SendModel.queue.collectAsStateWithLifecycle(null).value ?: return
    val ui by SendModel.state.collectAsStateWithLifecycle()
    val coming by QueueFeed.state.collectAsStateWithLifecycle()
    val running by SendJobService.running.collectAsStateWithLifecycle()
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    if (runs.active(RunKind.QUEUE) != null) return
    // Une copie abîmée déjà refaite et arrivée ne demande plus rien.
    val failures = remember(queue.items) { failureGroups(queue.items).filter { !it.settled }.sumOf { it.items.size } }
    if (!queue.hasWork && failures == 0) return
    val around = rememberSurroundings(ui.busy, running)
    val standing = if (!queue.hasWork) null
    else standingOf(queue, coming, running, runs.active.any { it.kind.lane == Lane.COPY }, around)?.takeIf { it.needsResume }
    val text = standing?.short ?: if (failures > 0) "Envoi : ${files(failures)} en échec." else return
    Surface(color = EsamColors.warningContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Voir le détail", onClick = onOpen).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Ico(R.drawable.ic_warning, tint = EsamColors.warning)
                Text(readable(text), Modifier.weight(1f), color = EsamColors.text, style = MaterialTheme.typography.titleSmall)
                Ico(R.drawable.ic_chevron_right, tint = EsamColors.textSecondary)
            }
            if (standing != null && !standing.needsLogin) {
                SecondaryAction("Reprendre l'envoi", ui.busy == null) { SendModel.resume(context) }
            }
        }
    }
}
