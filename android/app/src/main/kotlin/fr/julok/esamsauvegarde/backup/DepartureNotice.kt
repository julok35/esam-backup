/* Contrôle avant départ : l'envoi suivra-t-il ? Affiché pendant que la copie, elle, a déjà commencé. */
package fr.julok.esamsauvegarde.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.core.queue.SendReadiness
import fr.julok.esamsauvegarde.core.queue.SendReadiness.Level
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveFeedback
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.rememberDriveConnect
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.Tone

/** Réponse de SendCheck. */
internal sealed interface Departure {
    data object Checking : Departure

    /** [mobileWouldHelp] : seul le choix « Wi-Fi uniquement » empêche l'envoi de partir maintenant. */
    data class Checked(val readiness: SendReadiness, val mobileWouldHelp: Boolean = false) : Departure

    val needsAction: Boolean get() = this is Checked && readiness.level == Level.ACTION
}

/**
 * Connexion au Drive, avec un nouveau contrôle dès qu'elle a abouti. À placer au-dessus des écrans qui changent
 * pendant la copie : la réponse de Google serait perdue avec l'écran qui l'attend.
 */
@Composable
internal fun rememberReconnect(): () -> Unit {
    val context = LocalContext.current
    val connect = rememberDriveConnect()
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    var asked by rememberSaveable { mutableStateOf(false) }
    // Effacée dès l'ouverture de Google, la date d'accord ne revient qu'une fois la connexion faite.
    LaunchedEffect(drive.consentAtMs, drive.folder) {
        if (asked && drive.consentAtMs != null) BackupModel.reconnected(context)
    }
    return {
        asked = true
        connect()
    }
}

@Composable
internal fun DepartureNotice(departure: Departure, onConnect: () -> Unit) = when (departure) {
    Departure.Checking -> Notice("La copie a commencé. Contrôle du Drive : attendez quelques secondes avant de verrouiller le téléphone.", Tone.INFO)
    is Departure.Checked -> when (departure.readiness.level) {
        Level.READY -> Notice(departure.readiness.text, Tone.INFO)
        Level.WARNING -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val context = LocalContext.current
            Notice("Vous pouvez partir. ${departure.readiness.text}", Tone.WARNING)
            if (departure.mobileWouldHelp) SecondaryAction("Autoriser les données mobiles") { BackupModel.allowMobileData(context) }
        }
        Level.ACTION -> Blocked(departure.readiness.text, onConnect)
    }
}

@Composable
private fun Blocked(reason: String, onConnect: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val busy by DriveEssay.busy.collectAsStateWithLifecycle()
    var asked by rememberSaveable { mutableStateOf(false) }
    Notice("L'envoi vers Drive ne suivra pas. $reason La copie vers le SSD n'est pas touchée.", Tone.WARNING)
    if (asked) DriveFeedback()
    SecondaryAction(busy ?: "Se connecter au Drive", busy == null) {
        asked = true
        onConnect()
    }
}
