package fr.julok.esamsauvegarde.send

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.SsdStep
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.percentDone
import fr.julok.esamsauvegarde.core.naming.normalizeInterventionName
import fr.julok.esamsauvegarde.core.presence.Place
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.FolderMode
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.QueueTotals
import fr.julok.esamsauvegarde.drive.ConnectionStep
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.files.supportNames
import fr.julok.esamsauvegarde.ui.Alert
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.CheckLine
import fr.julok.esamsauvegarde.ui.ConfirmDialog
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.RadioLine
import fr.julok.esamsauvegarde.ui.ScreenTitle
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.files
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Envoi de dossiers et de fichiers du SSD vers Drive. Défile de lui-même. */
@Composable
internal fun SendScreen() {
    val context = LocalContext.current
    val ui by SendModel.state.collectAsStateWithLifecycle()
    val queue by SendModel.queue.collectAsStateWithLifecycle(null)
    val live by SendJobService.live.collectAsStateWithLifecycle()
    val running by SendJobService.running.collectAsStateWithLifecycle()
    val coming by QueueFeed.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { SendModel.open(context) }
    LifecycleResumeEffect(Unit) {
        CopyModel.refresh(context)
        onPauseOrDispose { }
    }
    BackHandler(enabled = ui.step != SendStep.QUEUE) { SendModel.back(context) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ui.error?.let { item { Alert(it) } }
        ui.busy?.let { item { Alert(it, EsamColors.text) } }
        val free = ui.busy == null
        when (ui.step) {
            SendStep.QUEUE -> queueStep(queue, coming, live, running, free)
            SendStep.BROWSE -> browseStep(ui, free)
            SendStep.REVIEW -> reviewStep(ui, free)
            SendStep.DESTINATION -> item { Destination(ui, queue?.settings?.allowMobileData == true, free) }
        }
        if (ui.step == SendStep.DESTINATION) driveFolders(ui, free)
    }
}

private fun LazyListScope.queueStep(
    queue: QueueSnapshot?, coming: Coming?, live: Map<Long, FileProgress>, running: Boolean, free: Boolean,
) {
    if (queue == null) {
        item { Body("Ouverture de la file d'envoi...") }
        return
    }
    item { Start(free) }
    if (queue.items.isEmpty() && coming == null) return
    item { QueueSummary(queue, coming, live, running, free) }

    val (busy, idle) = queue.items.partition { it.id in live }
    section("En échec", idle.filter { it.status == ItemStatus.FAILED }, live, free)
    section("En cours", busy, live, free)
    section("En attente", idle.filter { it.status == ItemStatus.PENDING }, live, free)
    section("Arrivés dans Drive", idle.filter { it.status.isArrived }, live, free)
}

/** Connexion et SSD d'abord, puis le bouton qui sert à chaque envoi. */
@Composable
private fun Start(free: Boolean) {
    val context = LocalContext.current
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val connecting by DriveEssay.busy.collectAsStateWithLifecycle()
    val message by DriveEssay.message.collectAsStateWithLifecycle()
    val supports by CopyModel.state.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            drive.folder == null -> {
                (connecting ?: message?.text)?.let { Alert(it, if (message?.isError == true) EsamColors.failure else EsamColors.text) }
                ConnectionStep(drive, enabled = connecting == null, title = "Connexion au Drive")
            }
            !supports.hasSsd || supports.ssdQuestion != null -> SsdStep(free)
            else -> MainAction("Envoyer un dossier ou des fichiers", free) { SendModel.startChoosing(context) }
        }
    }
}

@Composable
private fun QueueSummary(queue: QueueSnapshot, coming: Coming?, live: Map<Long, FileProgress>, running: Boolean, free: Boolean) {
    val context = LocalContext.current
    val totals = QueueTotals.of(queue.items, live, coming)
    var clearing by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("File d'envoi")
        Body(totals.text)
        percentDone(totals.bytesArrived, totals.bytes)?.let { percent ->
            LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth(), trackColor = EsamColors.grid)
        }
        val settings = queue.settings
        settings.blockedBy?.let { Alert(it, EsamColors.warning) }
        if (coming != null) Body("La copie de la carte continue. Chaque fichier s'ajoute ici dès qu'il est vérifié sur le SSD.")
        val active = queue.hasWork || coming != null
        when {
            !active -> Body(
                if (totals.filesFailed == 0) "Tout est arrivé et vérifié." else "Terminé, avec des échecs à relancer.",
                if (totals.filesFailed == 0) EsamColors.success else EsamColors.warning,
            )
            running -> SecondaryAction("Mettre en pause", free) { SendModel.pause(context) }
            settings.paused || settings.blockedBy != null -> MainAction("Reprendre", free) { SendModel.resume(context) }
            else -> {
                Body("En attente : réseau autorisé absent, ou autre travail en cours. L'envoi partira tout seul.")
                SecondaryAction("Relancer maintenant", free) { SendModel.resume(context) }
                SecondaryAction("Mettre en pause", free) { SendModel.pause(context) }
            }
        }
        if (totals.filesFailed > 0) {
            MainAction(if (totals.filesFailed > 1) "Relancer tous les échecs" else "Relancer l'échec", free) { SendModel.retry(context) }
        }
        if (active) {
            RadioLine("Wi-Fi seulement", !settings.allowMobileData) { if (free) SendModel.setMobileData(context, false) }
            RadioLine("Wi-Fi et données mobiles", settings.allowMobileData) { if (free) SendModel.setMobileData(context, true) }
        }
        if (queue.items.isNotEmpty()) SecondaryAction("Vider la file", free) { clearing = true }
    }
    if (clearing) {
        ConfirmDialog(
            "Vider la file ?",
            if (coming != null) "L'envoi de cette carte est annulé. Sa copie sur le SSD continue. Rien n'est supprimé, ni sur le SSD ni sur Drive."
            else if (queue.hasWork) "L'envoi s'arrête et l'appli oublie ces fichiers. Rien n'est supprimé, ni sur le SSD ni sur Drive."
            else "L'appli oublie cette liste. Rien n'est supprimé, ni sur le SSD ni sur Drive.",
            "Vider", { SendModel.clear(context) }, { clearing = false },
        )
    }
}

private fun LazyListScope.section(title: String, items: List<QueueItem>, live: Map<Long, FileProgress>, free: Boolean) {
    if (items.isEmpty()) return
    item(key = title) { Text("$title : ${items.size}", style = MaterialTheme.typography.titleLarge) }
    items(items, key = { it.id }) { QueueLine(it, live[it.id], free) }
}

@Composable
private fun QueueLine(item: QueueItem, progress: FileProgress?, free: Boolean) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        Text(item.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        Text(item.location, color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium)
        val state = when {
            progress != null -> when (progress.stage) {
                FileProgress.Stage.PREPARING -> "Lecture : ${percentDone(progress.bytesDone, item.size) ?: 0} %"
                FileProgress.Stage.SENDING -> "Envoi : ${percentDone(progress.bytesDone, item.size) ?: 0} %"
                FileProgress.Stage.CHECKING -> "Vérification"
            }
            item.status == ItemStatus.SENT -> "Envoyé et vérifié"
            item.status == ItemStatus.ALREADY_THERE -> "Déjà dans Drive"
            item.problem != null -> item.problem
            item.confirmedBytes > 0 -> "Reprendra à ${percentDone(item.confirmedBytes, item.size) ?: 0} %"
            else -> null
        }
        val color = when {
            item.status == ItemStatus.FAILED -> EsamColors.failure
            item.status.isArrived -> EsamColors.success
            else -> EsamColors.text
        }
        Text(listOfNotNull(formatBytes(item.size), state).joinToString(" - "), color = color)
        if (!item.status.isArrived) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.status == ItemStatus.FAILED) {
                    OutlinedButton({ SendModel.retry(context, item.id) }, Modifier.heightIn(min = 56.dp), enabled = free) { Text("Relancer") }
                }
                TextButton({ SendModel.remove(context, item.id) }, Modifier.heightIn(min = 56.dp), enabled = free) {
                    Text("Retirer de la file")
                }
            }
        }
    }
}

private fun LazyListScope.browseStep(ui: SendUi, free: Boolean) {
    item { BrowseHeader(ui, free) }
    if (ui.entries.isEmpty() && free) item { Body("Ce dossier est vide.") }
    items(ui.entries, key = { it.id }) { entry ->
        val context = LocalContext.current
        Row(verticalAlignment = Alignment.CenterVertically) {
            CheckLine(
                entry.name, if (entry.isFolder) null else formatBytes(entry.size), entry.id in ui.chosen,
                { SendModel.toggle(entry) }, Modifier.weight(1f),
            )
            if (entry.isFolder) {
                OutlinedButton({ SendModel.openFolder(context, entry) }, Modifier.heightIn(min = 56.dp), enabled = free) { Text("Ouvrir") }
            }
        }
    }
}

@Composable
private fun BrowseHeader(ui: SendUi, free: Boolean) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("Que faut-il envoyer ?")
        Body((listOf(supportNames()[Place.SSD] ?: "SSD") + ui.path.map { it.name }).joinToString(" / "), EsamColors.textSecondary)
        Body("Cochez des dossiers complets ou des fichiers. Les sous-dossiers sont compris.")
        MainAction(
            if (ui.chosen.isEmpty()) "Continuer" else "Continuer (${ui.chosen.size} cochés)", free && ui.chosen.isNotEmpty(),
        ) { SendModel.review(context) }
        val all = ui.entries.isNotEmpty() && ui.chosen.size == ui.entries.size
        SecondaryAction(if (all) "Tout désélectionner" else "Tout sélectionner", free && ui.entries.isNotEmpty()) { SendModel.chooseAll(!all) }
        SecondaryAction(if (ui.path.isEmpty()) "Annuler" else "Dossier précédent", free) { SendModel.back(context) }
    }
}

private fun LazyListScope.reviewStep(ui: SendUi, free: Boolean) {
    val plan = ui.plan ?: return
    item { ReviewHeader(ui, free) }
    items(plan.files, key = { it.key }) { file ->
        CheckLine(
            (file.path + file.name).joinToString(" / "), formatBytes(file.size), file.key !in ui.unticked, { SendModel.tick(file.key) },
        )
    }
}

@Composable
private fun ReviewHeader(ui: SendUi, free: Boolean) {
    val context = LocalContext.current
    val plan = ui.plan ?: return
    val final = ui.finalPlan ?: return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle(plan.title)
        Text("${files(final.files.size)}, ${formatBytes(final.bytes)}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (plan.incomplete.isNotEmpty()) {
            Alert("${files(plan.incomplete.size)} jamais terminé(s) sur le SSD, laissé(s) de côté : ${plan.incomplete.take(3).joinToString(", ")}", EsamColors.warning)
        }
        if (plan.broken.isNotEmpty()) {
            Alert("Vidéo découpée dont un morceau manque, laissée de côté : ${plan.broken.take(3).joinToString(", ")}")
        }
        if (ui.hasFolders) {
            RadioLine("Recréer le dossier choisi dans Drive", ui.mode == FolderMode.KEEP_FOLDER) {
                if (free) SendModel.review(context, FolderMode.KEEP_FOLDER)
            }
            RadioLine("Envoyer seulement son contenu", ui.mode == FolderMode.CONTENTS_ONLY) {
                if (free) SendModel.review(context, FolderMode.CONTENTS_ONLY)
            }
        }
        MainAction("Choisir le dossier de Drive", free && final.files.isNotEmpty()) { SendModel.chooseDestination(context) }
        SecondaryAction("Retour", free) { SendModel.back(context) }
        val all = ui.unticked.isEmpty()
        SecondaryAction(if (all) "Tout décocher" else "Tout cocher", free) { SendModel.tickAll(!all) }
    }
}

@Composable
private fun Destination(ui: SendUi, mobileByDefault: Boolean, free: Boolean) {
    val context = LocalContext.current
    val plan = ui.finalPlan ?: return
    var mobile by rememberSaveable { mutableStateOf(mobileByDefault) }
    var creating by rememberSaveable { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("Où l'envoyer ?")
        Body((listOf("Google Drive") + ui.drivePath.map { it.name }).joinToString(" / "), EsamColors.textSecondary)
        RadioLine("Wi-Fi seulement", !mobile) { mobile = false }
        RadioLine("Wi-Fi et données mobiles", mobile) { mobile = true }
        if (mobile) Alert("Cet envoi peut consommer jusqu'à ${formatBytes(plan.bytes)} de données mobiles, un peu plus en cas de coupure.", EsamColors.warning)
        if (ui.mode == FolderMode.KEEP_FOLDER && ui.hasFolders) {
            Body("« ${plan.files.firstOrNull()?.path?.firstOrNull().orEmpty()} » sera créé dans ce dossier, ou complété s'il existe déjà.")
        }
        MainAction("Envoyer ici : ${files(plan.files.size)}, ${formatBytes(plan.bytes)}", free) { SendModel.launch(context, mobile) }
        when (creating) {
            INTERVENTION -> NewIntervention(ui, free) { creating = null }
            FOLDER -> NewFolder(free) { creating = null }
            else -> {
                if (ui.drivePath.size == 1) SecondaryAction("Créer une intervention", free) { creating = INTERVENTION }
                SecondaryAction("Nouveau dossier", free) { creating = FOLDER }
            }
        }
        SecondaryAction("Retour", free) { SendModel.back(context) }
        Body(
            if (ui.driveFolders.isEmpty()) "Aucun dossier créé par l'appli ici."
            else "Dossiers créés par l'appli, les plus proches de la date d'abord :",
        )
    }
}

private fun LazyListScope.driveFolders(ui: SendUi, free: Boolean) = items(ui.sortedDriveFolders, key = { it.id }) { folder ->
    val context = LocalContext.current
    Text(
        folder.name,
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = free) { SendModel.openDriveFolder(context, folder) }.padding(vertical = 16.dp),
        style = MaterialTheme.typography.titleMedium, color = EsamColors.accent,
    )
}

@Composable
private fun NewIntervention(ui: SendUi, free: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    var animals by rememberSaveable { mutableStateOf("") }
    var place by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Body("Date : ${ui.date.format(DATE)}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ SendModel.moveDate(-1) }, Modifier.weight(1f).heightIn(min = 56.dp)) { Text("Jour d'avant") }
            OutlinedButton({ SendModel.moveDate(1) }, Modifier.weight(1f).heightIn(min = 56.dp)) { Text("Jour d'après") }
        }
        OutlinedTextField(animals, { animals = it }, Modifier.fillMaxWidth(), label = { Text("Animal ou animaux") }, singleLine = true)
        OutlinedTextField(place, { place = it }, Modifier.fillMaxWidth(), label = { Text("Commune ou lieu") }, singleLine = true)
        val name = normalizeInterventionName(ui.date, animals, place)
        Body(if (name == null) "Indiquez l'animal et la commune." else "Nom du dossier : $name")
        MainAction("Créer ce dossier", free && name != null) {
            SendModel.createIntervention(context, animals, place)
            onDone()
        }
        SecondaryAction("Annuler la création", free, onDone)
    }
}

@Composable
private fun NewFolder(free: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nom du dossier") }, singleLine = true)
        MainAction("Créer ce dossier", free && name.isNotBlank()) {
            SendModel.createFolder(context, name)
            onDone()
        }
        SecondaryAction("Annuler la création", free, onDone)
    }
}

private const val INTERVENTION = "intervention"
private const val FOLDER = "dossier"
private val DATE = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH)
