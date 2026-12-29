/* Connexion au Drive hors des essais : compte, dossier de l'année, et bouton pour les choisir. */
package fr.julok.esamsauvegarde.drive

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.core.drive.yearFolderReminder
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.Panel
import fr.julok.esamsauvegarde.ui.SecondaryAction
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

@Composable
internal fun DriveConnection(enabled: Boolean) {
    val context = LocalContext.current
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val busy by DriveEssay.busy.collectAsStateWithLifecycle()
    val connect = rememberDriveConnect()
    DriveFeedback()
    Panel {
        val folder = drive.folder
        if (folder == null) {
            Body("Pas encore connecté.")
            Detail("Connectez-vous avec le compte ESAM, puis choisissez le dossier de l'année, par exemple « 2026 ».")
            MainAction("Se connecter au Drive", enabled, busy, connect)
        } else {
            Body("Dossier de l'année : ${folder.name}")
            Detail("Compte : ${drive.email.orEmpty()}")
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
    drive.folder?.let { yearFolderReminder(it.name, LocalDate.now().year) }?.let { Detail(it, EsamColors.warning) }
}

/** Résultat de la dernière demande faite à Google. */
@Composable
internal fun DriveFeedback() {
    val message by DriveEssay.message.collectAsStateWithLifecycle()
    message?.let { Notice(it.text, if (it.isError) Tone.FAILURE else Tone.SUCCESS) }
}
