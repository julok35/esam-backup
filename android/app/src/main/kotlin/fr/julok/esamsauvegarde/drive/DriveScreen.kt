package fr.julok.esamsauvegarde.drive

import fr.julok.esamsauvegarde.copy.CopyMemory
import android.provider.DocumentsContract
import android.content.Intent
import android.content.Context
import android.Manifest
import android.content.pm.PackageManager
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import fr.julok.esamsauvegarde.core.drive.UploadState
import kotlinx.coroutines.delay

/** Essai A : connexion, dossier de test, puis envoi d'un gros fichier du SSD vers Drive. */
@Composable
fun DriveScreen() {
    val context = LocalContext.current
    val settings by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val upload by remember { UploadStateFile.get(context) }.state.collectAsStateWithLifecycle()
    val running by UploadJobService.running.collectAsStateWithLifecycle()
    val action by DriveEssay.busy.collectAsStateWithLifecycle()
    val message by DriveEssay.message.collectAsStateWithLifecycle()
    val pending = rememberPending(running, upload)
    val free = action == null

    // Le défilement est inutile, et interdit, si l'écran qui nous contient défile déjà.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scroll = rememberScrollState()
        val scrolling = if (constraints.hasBoundedHeight) Modifier.verticalScroll(scroll) else Modifier
        Column(
            scrolling.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Feedback(action, message)
            ConnectionStep(settings, enabled = free && !running && !pending)
            FolderStep(settings, enabled = free)
            UploadStep(settings, upload, running, pending, enabled = free)
            Checks(settings, enabled = free)
        }
    }
}

/** Android ne prévient pas quand un envoi attend le réseau : on le demande tant que l'écran est visible. */
@Composable
private fun rememberPending(running: Boolean, upload: UploadState?): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var pending by remember { mutableStateOf(false) }
    LaunchedEffect(lifecycle, running, upload == null) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                pending = UploadJobService.isPending(context)
                delay(2_000)
            }
        }
    }
    return pending
}

@Composable
private fun Feedback(action: String?, message: ActionMessage?) {
    val text = action ?: message?.text ?: return
    val color = if (action == null && message?.isError == true) MaterialTheme.colorScheme.error
    else MaterialTheme.colorScheme.onBackground
    Text(
        text, color = color, style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Aussi utilisé par l'écran d'envoi. */
@Composable
internal fun ConnectionStep(settings: DriveSettings, enabled: Boolean, title: String = "1. Connexion et dossier de l'année") {
    val context = LocalContext.current
    val google = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        DriveEssay.onFolderAnswer(context, it.data)
    }
    Step(title) {
        val folder = settings.folder
        if (folder == null) {
            Body("Connectez-vous avec le compte ESAM, puis choisissez le dossier de l'année (par exemple « 2026 »).")
        } else {
            Body("Compte : ${settings.email}")
            Body("Dossier : ${folder.name}")
            Body("Choisir à nouveau remet à zéro le délai de 7 jours du point 3.")
        }
        val open = {
            DriveEssay.chooseFolder(context) { google.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
        }
        if (folder == null) MainButton("Se connecter et choisir le dossier", enabled, open)
        else SecondButton("Changer de compte ou de dossier", enabled, open)
    }
}

@Composable
private fun FolderStep(settings: DriveSettings, enabled: Boolean) {
    val context = LocalContext.current
    Step("2. Dossier de test") {
        val folder = settings.testFolder
        if (folder == null) Body("Crée une fausse intervention avec un sous-dossier et deux petits fichiers.")
        else Body("Dossier de test : ${folder.name}")
        val run = { DriveEssay.testFolder(context) }
        val ready = enabled && settings.folder != null
        if (folder == null) MainButton("Créer le dossier de test", ready, run)
        else SecondButton("Recommencer avec un nouveau dossier", ready, run)
        Body("L'appli ne supprime rien sur Drive : effacez ces dossiers à la main après les essais.")
    }
}

@Composable
private fun UploadStep(
    settings: DriveSettings,
    upload: UploadState?,
    running: Boolean,
    pending: Boolean,
    enabled: Boolean,
) {
    val context = LocalContext.current
    var mobile by rememberSaveable { mutableStateOf(false) }
    var slow by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(OpenFromSsd()) {
        if (it != null) DriveEssay.chooseFile(context, it)
    }
    var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Un refus n'empêche pas l'envoi, seulement ses notifications.
        afterPermission?.invoke()
        afterPermission = null
    }
    val launch = { start: () -> Unit ->
        val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            start()
        } else {
            afterPermission = start
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Step("3. Envoi d'un fichier du SSD") {
        when {
            running || pending -> {
                if (!running) Body("L'envoi attend : réseau autorisé absent, ou autre essai en cours.")
                Body("Fichier : ${upload?.name.orEmpty()}")
                SecondButton("Arrêter l'envoi (reprise possible)", true) { DriveEssay.cancel(context) }
            }
            upload != null -> {
                Body("Envoi interrompu : ${upload.name}")
                Body(progressText(upload))
                NetworkChoice(mobile, upload.size?.minus(upload.confirmedBytes)) { mobile = it }
                MainButton("Reprendre l'envoi", enabled) { launch { DriveEssay.resumeUpload(context, mobile) } }
                SecondButton("Oublier cet envoi", enabled) { DriveEssay.cancel(context, forget = true) }
                Body("Oublier ne supprime rien, ni sur le SSD ni sur Drive.")
            }
            else -> {
                val file = settings.file
                val choose = { picker.launch(arrayOf("*/*")) }
                if (file == null) {
                    Body("Choisissez sur le SSD une vidéo de plus de 5 Go. Elle est seulement lue.")
                    MainButton("Choisir un fichier du SSD", enabled, choose)
                } else {
                    Body("Fichier : ${file.name} (${Formatter.formatFileSize(context, file.size)})")
                    if (file.size < FIVE_GB) Warning("Ce fichier fait moins de 5 Go : l'essai ne sera pas complet.")
                    SecondButton("Choisir un autre fichier", enabled, choose)
                    NetworkChoice(mobile, file.size) { mobile = it }
                    SlowChoice(slow) { slow = it }
                    MainButton("Envoyer vers le dossier de test", enabled && settings.testFolder != null) {
                        launch { DriveEssay.startUpload(context, mobile, slow) }
                    }
                }
            }
        }
    }
}

@Composable
private fun progressText(upload: UploadState): String {
    val context = LocalContext.current
    val size = upload.size
    return when {
        upload.fileId != null -> "Tout est envoyé. Il reste à vérifier l'empreinte."
        size == null || size == 0L -> "Rien n'est encore confirmé par Drive."
        else -> "Confirmé par Drive au dernier contrôle : ${Formatter.formatFileSize(context, upload.confirmedBytes)} " +
            "sur ${Formatter.formatFileSize(context, size)}."
    }
}

@Composable
private fun NetworkChoice(mobile: Boolean, bytes: Long?, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    Choice("Wi-Fi seulement", !mobile) { onChange(false) }
    Choice("Wi-Fi et données mobiles", mobile) { onChange(true) }
    if (mobile) {
        val volume = bytes?.let { "jusqu'à ${Formatter.formatFileSize(context, it)}" } ?: "beaucoup"
        Warning("Cet envoi peut consommer $volume de données mobiles, un peu plus en cas de coupure.")
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun SlowChoice(slow: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = slow, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = slow, onCheckedChange = null)
        Text(
            "Ralentir pour durer au moins 2 heures (utile seulement pour le point 4)",
            Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun Checks(settings: DriveSettings, enabled: Boolean) {
    val context = LocalContext.current
    Step("Les quatre points à vérifier") {
        CheckLine("1. Le dossier de l'année accepte dossiers et fichiers", settings.foldersAccepted)
        CheckLine("2. Tout marche dans le Drive partagé", settings.inSharedDrive)
        CheckLine("3. L'autorisation tient plus de 7 jours", settings.lastsSevenDays)
        SecondButton("Vérifier l'autorisation", enabled && settings.email != null) {
            DriveEssay.checkAuthorization(context)
        }
        CheckLine("4. Le jeton se renouvelle seul, écran éteint, pendant un envoi", settings.renewsAlone)
    }
}

@Composable
private fun CheckLine(label: String, check: Check) {
    val (word, color) = when (check.status) {
        CheckStatus.TODO -> "À FAIRE" to MaterialTheme.colorScheme.onSurface
        CheckStatus.OK -> "OK" to Color(0xFF4CD964)
        CheckStatus.FAILED -> "ÉCHEC" to MaterialTheme.colorScheme.error
    }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(word, color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        if (check.detail.isNotEmpty()) Text(check.detail, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Step(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge)

@Composable
private fun Warning(text: String) = Text(
    "Attention : $text", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold,
    style = MaterialTheme.typography.bodyLarge,
)

@Composable
private fun MainButton(text: String, enabled: Boolean, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }

@Composable
private fun SecondButton(text: String, enabled: Boolean, onClick: () -> Unit) =
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }

/** Ouvre le sélecteur directement sur le SSD choisi dans l'essai B, pour ne pas prendre la carte par erreur. */
private class OpenFromSsd : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent {
        val intent = super.createIntent(context, input)
        CopyMemory(context).ssd?.let {
            val folder = DocumentsContract.buildDocumentUriUsingTree(it, DocumentsContract.getTreeDocumentId(it))
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, folder)
        }
        return intent
    }
}

private const val FIVE_GB = 5_000_000_000L
