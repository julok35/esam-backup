package fr.julok.esamsauvegarde.backup

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.SsdStep
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.card.assessCardHealth
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.naming.normalizeInterventionName
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.files.SupportsReminder
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.ui.Alert
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.CheckLine
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.RadioLine
import fr.julok.esamsauvegarde.ui.ScreenTitle
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.files
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Sauvegarde d'une carte, suivie ou non de l'envoi. Défile d'elle-même. */
@Composable
internal fun BackupScreen() {
    val context = LocalContext.current
    val ui by BackupModel.state.collectAsStateWithLifecycle()
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    // Un envoi en cours n'empêche pas de sauvegarder la carte suivante : il laisse la place.
    val running = runs.active.any { it.kind != RunKind.QUEUE }
    LifecycleResumeEffect(running) {
        CopyModel.refresh(context)
        BackupModel.refresh(context)
        onPauseOrDispose { }
    }
    val prepared = ui.prepared
    BackHandler(enabled = prepared != null) { BackupModel.leave() }
    val free = ui.busy == null && !running

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ui.error?.let { Alert(it) }
        ui.busy?.let { Alert(it, EsamColors.text) }
        if (prepared == null) Home(ui, running, free) else Prepared(ui, prepared, free)
    }
}

@Composable
private fun Home(ui: BackupUi, running: Boolean, free: Boolean) {
    val context = LocalContext.current
    val supports by CopyModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) CopyModel.pickCard(context, uri)
    }
    val operation = ui.operation
    if (operation != null && !running) {
        val safety = operation.safety
        if (safety == null) {
            Alert("Sauvegarde interrompue : « ${operation.target.intervention} ». Ce qui est déjà copié ne sera pas recopié.", EsamColors.warning)
            MainAction("Reprendre", free) { BackupModel.resume(context) }
            SecondaryAction("Ne pas la reprendre", free) { BackupModel.forget(context) }
        } else {
            ScreenTitle("Dernière sauvegarde")
            Body("${operation.target.intervention}, ${operation.target.source}")
            Body("Copies vérifiées de la carte : ${COPIES[safety.copies]}.")
            Body(safety.advice, if (safety.copies == 2) EsamColors.success else EsamColors.warning)
        }
    }
    ScreenTitle("Sauvegarder une carte")
    SupportsReminder()
    if (supports.hasCard && supports.hasSsd) {
        MainAction("Analyser la carte", free && !supports.checking) { BackupModel.analyse(context) }
    }
    if (!supports.hasCard) Body("Branchez la carte, puis choisissez-la. Rien ne sera écrit dessus.")
    if (supports.hasCard) SecondaryAction("Choisir une autre carte", free && !supports.checking) { picker.launch(null) }
    else MainAction("Choisir la carte", free && !supports.checking) { picker.launch(null) }
    SsdStep(free)
}

@Composable
private fun Prepared(ui: BackupUi, prepared: PreparedBackup, free: Boolean) {
    val context = LocalContext.current
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val summary = prepared.plan.summary
    val known = prepared.known

    ScreenTitle(if (known?.label != null) "Carte reconnue : ${known.label}" else "Carte analysée")
    Text(
        "${files(prepared.scan.files.size)}, ${formatBytes(prepared.scan.bytes)}",
        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
    )
    if (prepared.plan.nothingNew) {
        Body("Rien de nouveau : tout est déjà sur le SSD.", EsamColors.success)
        Body("Copies vérifiées : ${if (known?.status == CardStatus.ARCHIVED) COPIES[2] else COPIES[1]}.")
    } else {
        val toCopy = summary.copy + summary.hashThenDecide
        Body("À copier : ${files(toCopy.count)}, ${formatBytes(toCopy.bytes)}. Déjà sur le SSD : ${summary.skipQuick.count}.")
    }
    prepared.warning?.let { Alert(it, EsamColors.warning) }
    if (prepared.scan.unreadable.isNotEmpty()) {
        Alert("Illisible sur la carte : ${prepared.scan.unreadable.take(3).joinToString(", ")}. Nettoyez les contacts, puis analysez de nouveau.")
    }
    known?.let(::assessCardHealth)?.reasons?.forEach { Alert(it.userMessage, EsamColors.warning) }
    if (!prepared.hasRoom) Alert("Le SSD n'a plus assez de place : ${formatBytes(prepared.freeBytes ?: 0)} libres. Branchez-en un autre.")

    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var animals by rememberSaveable { mutableStateOf("") }
    var place by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf(known?.label.orEmpty()) }
    val existing = ui.nearby.firstOrNull { it.name == chosen }

    ScreenTitle("Intervention")
    ui.nearby.forEach { nearby -> RadioLine(nearby.name, nearby == existing) { chosen = nearby.name } }
    if (ui.nearby.isNotEmpty()) RadioLine("Nouvelle intervention", existing == null) { chosen = null }
    if (existing == null) {
        Body("Date : ${ui.date.format(DATE)}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ BackupModel.moveDate(context, -1) }, Modifier.weight(1f).heightIn(min = 56.dp), enabled = free) { Text("Jour d'avant") }
            OutlinedButton({ BackupModel.moveDate(context, 1) }, Modifier.weight(1f).heightIn(min = 56.dp), enabled = free) { Text("Jour d'après") }
        }
        OutlinedTextField(animals, { animals = it }, Modifier.fillMaxWidth(), label = { Text("Animal ou animaux") }, singleLine = true)
        OutlinedTextField(place, { place = it }, Modifier.fillMaxWidth(), label = { Text("Commune ou lieu") }, singleLine = true)
        val name = normalizeInterventionName(ui.date, animals, place)
        Body(if (name == null) "Sans animal ni commune, le dossier sera nommé « à renommer »." else "Nom du dossier : $name")
    }
    OutlinedTextField(
        source, { source = it }, Modifier.fillMaxWidth(), label = { Text("Appareil ou prénom, par exemple Drone M30T") }, singleLine = true,
    )

    val toCopy = remember(prepared) { prepared.toCopy }
    if (toCopy.size > 1) OrderSection(ui.order, toCopy) { BackupModel.setOrder(context, it) }

    val canSend = drive.folder != null
    var sendWanted by rememberSaveable { mutableStateOf(true) }
    var mobile by rememberSaveable { mutableStateOf(false) }
    val send = canSend && sendWanted
    ScreenTitle("Que faire ?")
    if (canSend) {
        RadioLine("Sauvegarder et envoyer", send) { sendWanted = true }
        RadioLine("Sauvegarder seulement", !send) { sendWanted = false }
    } else {
        Body("Sauvegarde seulement. Pour envoyer aussi, connectez d'abord le Drive dans l'onglet Envoi.")
    }
    if (send) {
        CheckLine("Envoyer chaque fichier dès qu'il est copié et vérifié, sans attendre la fin de la carte", null, ui.sendWhileCopying, {
            BackupModel.setSendWhileCopying(context, !ui.sendWhileCopying)
        })
        RadioLine("Envoyer en Wi-Fi seulement", !mobile) { mobile = false }
        RadioLine("Envoyer en Wi-Fi et données mobiles", mobile) { mobile = true }
        if (mobile) Alert("L'envoi peut consommer jusqu'à ${formatBytes(prepared.scan.bytes)} de données mobiles.", EsamColors.warning)
    }
    MainAction("Démarrer", free && prepared.hasRoom) {
        BackupModel.start(context, existing, animals, place, source, send, mobile)
    }
    SecondaryAction("Retour", free) { BackupModel.leave() }
}

private val COPIES = listOf("aucune", "une (SSD)", "deux (SSD et Drive)")
private val DATE = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH)
