/* Connexion à Drive hors des essais : compte, dossier de l'année, et bouton pour les choisir. */
package fr.julok.esamsauvegarde.drive

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.core.drive.yearFolderReminder
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.Group
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.StatusLine
import fr.julok.esamsauvegarde.ui.Tone
import java.time.LocalDate

/** Ouvre les écrans de Google pour choisir le compte et le dossier de l'année. */
@Composable
internal fun rememberDriveConnect(): () -> Unit {
    val context = LocalContext.current
    val google = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        DriveEssay.onFolderAnswer(context, it.data)
    }
    return { DriveEssay.chooseFolder(context) { google.launch(IntentSenderRequest.Builder(it.intentSender).build()) } }
}

/**
 * Même connexion, puis [onDone] une seule fois dès qu'elle a abouti. À placer au-dessus des écrans qui changent
 * entre-temps : la réponse de Google serait perdue avec l'écran qui l'attend.
 */
@Composable
internal fun rememberReconnect(onDone: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val connect = rememberDriveConnect()
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val done by rememberUpdatedState(onDone)
    val state = "${drive.consentAtMs}/${drive.folder?.id}"
    // Dernier état déjà traité, null tant que rien n'a été demandé. Un téléphone tourné ne doit pas relancer la suite.
    var handled by rememberSaveable { mutableStateOf<String?>(null) }
    // Effacée dès l'ouverture de Google, la date d'accord ne revient qu'une fois la connexion faite.
    LaunchedEffect(state) {
        if (handled != null && handled != state && drive.consentAtMs != null) {
            handled = state
            done()
        }
    }
    return {
        handled = state
        connect()
    }
}

@Composable
internal fun DriveConnection(enabled: Boolean) {
    val context = LocalContext.current
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val busy by DriveEssay.busy.collectAsStateWithLifecycle()
    val connect = rememberDriveConnect()
    DriveFeedback()
    Group {
        val folder = drive.folder
        if (folder == null) {
            Body("Pas encore connecté.")
            Detail("Prenez le compte ESAM, puis le dossier de l'année, par exemple « 2026 ».")
            MainAction("Se connecter à Drive", enabled, busy, connect)
        } else {
            Column {
                Body("Dossier de l'année : ${folder.name}")
                Detail("Compte : ${drive.email.orEmpty()}")
            }
            YearReminder()
            SecondaryAction(busy ?: "Changer de compte ou de dossier", enabled && busy == null, onClick = connect)
        }
    }
}

/** En janvier, les envois iraient sinon dans le dossier de l'année passée sans que rien ne le montre. */
@Composable
internal fun YearReminder() {
    val context = LocalContext.current
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    drive.folder?.let { yearFolderReminder(it.name, LocalDate.now().year) }?.let { StatusLine(it, Tone.WARNING, style = MaterialTheme.typography.bodyMedium) }
}

/** Résultat de la dernière demande faite à Google. Sans vert : une connexion ne prouve rien sur les fichiers. */
@Composable
internal fun DriveFeedback() {
    val message by DriveEssay.message.collectAsStateWithLifecycle()
    message?.let { Notice(it.text, if (it.isError) Tone.FAILURE else Tone.INFO) }
}
