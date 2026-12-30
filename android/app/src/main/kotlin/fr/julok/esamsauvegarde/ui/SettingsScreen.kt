/* Réglages faits une fois pour toutes : SSD, compte et dossier de Drive, essais techniques. */
package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import fr.julok.esamsauvegarde.BuildConfig
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.SsdAnswers
import fr.julok.esamsauvegarde.copy.SsdLine
import fr.julok.esamsauvegarde.copy.SupportQuestion
import fr.julok.esamsauvegarde.copy.rememberPresence
import fr.julok.esamsauvegarde.copy.rememberSsdPicker
import fr.julok.esamsauvegarde.core.metrics.batteryWarning
import fr.julok.esamsauvegarde.core.metrics.isBatteryLow
import fr.julok.esamsauvegarde.core.presence.Place as FilePlace
import fr.julok.esamsauvegarde.drive.DriveConnection
import fr.julok.esamsauvegarde.run.DeviceProbe
import fr.julok.esamsauvegarde.run.RunHub
import kotlinx.coroutines.delay

@Composable
internal fun SettingsScreen(onBack: () -> Unit, onEssays: () -> Unit) {
    val context = LocalContext.current
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    val free = runs.active.isEmpty()
    val pickSsd = rememberSsdPicker()
    val presence = rememberPresence(free)
    val supports by CopyModel.state.collectAsStateWithLifecycle()
    ScreenFrame("Réglages", onBack, action = if (supports.ssdQuestion == null) null else { { SsdAnswers(free, pickSsd) } }) {
        ScrollBody {
            if (!free) Notice("Un travail est en cours : ces réglages se changent une fois qu'il est terminé.", Tone.INFO)
            // En tête : ses réponses sont fixes en bas, elle doit se lire sans défiler.
            SupportQuestion()
            SectionTitle(FilePlace.SSD.label)
            SsdLine(presence, free, titled = false, pickSsd)
            SectionTitle(FilePlace.DRIVE.label)
            DriveConnection(free)
            SectionTitle("Notifications")
            Group {
                if (rememberNotificationsAllowed()) Body("Un son annonce la fin et les problèmes.")
                else {
                    StatusLine("Coupées : rien n'annoncera la fin d'une copie.", Tone.WARNING)
                    SecondaryAction("Autoriser les notifications") { openNotificationSettings(context) }
                }
            }
            BatteryState()
            Row(
                Modifier.padding(top = 12.dp).line().clickable(role = Role.Button, onClick = onEssays).heightIn(min = 56.dp).padding(horizontal = LINE_INSET, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Essais techniques", color = EsamColors.text, style = MaterialTheme.typography.titleMedium)
                    Detail("Mesurer la vitesse avec un gros fichier.")
                }
                Ico(R.drawable.ic_chevron_right, tint = EsamColors.textSecondary)
            }
            Detail("Version ${BuildConfig.VERSION_NAME}")
        }
    }
}

/** Une batterie vide arrête la copie : son niveau se vérifie ici, avant de partir. Rien si le téléphone ne le donne pas. */
@Composable
private fun BatteryState() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val battery by produceState<Pair<Int, Boolean?>?>(null, lifecycle) {
        val probe = DeviceProbe(context)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = probe.state().let { now -> now.battery?.takeIf { it > 0 }?.let { it to now.charging } }
                delay(BATTERY_PERIOD_MS)
            }
        }
    }
    val (percent, charging) = battery ?: return
    SectionTitle("Batterie")
    Group(gap = 0.dp) {
        if (isBatteryLow(percent, charging)) StatusLine(batteryWarning(percent), Tone.WARNING)
        else {
            Body("$percent %" + when (charging) { true -> ", en charge"; false -> ", sans recharge"; null -> "" })
            Detail("L'appli prévient pendant un travail si elle devient faible.")
        }
    }
}

private const val BATTERY_PERIOD_MS = 5_000L
