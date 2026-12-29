/* Onglet Envoi : avancement de la file, puis les fichiers, les échecs en premier. */
package fr.julok.esamsauvegarde.send

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.SupportQuestion
import fr.julok.esamsauvegarde.copy.rememberSsdPicker
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.percentDone
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.QueueTotals
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveFeedback
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.rememberDriveConnect
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.ConfirmDialog
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.FoldLine
import fr.julok.esamsauvegarde.ui.Ico
import fr.julok.esamsauvegarde.ui.ListBody
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.Percent
import fr.julok.esamsauvegarde.ui.ProgressBar
import fr.julok.esamsauvegarde.ui.QuietAction
import fr.julok.esamsauvegarde.ui.RunDetails
import fr.julok.esamsauvegarde.ui.RunProgress
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.StatusLine
import fr.julok.esamsauvegarde.ui.SwitchLine
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.number
import fr.julok.esamsauvegarde.ui.readable
import fr.julok.esamsauvegarde.ui.tabular

@Composable
internal fun SendScreen() {
    val context = LocalContext.current
    val ui by SendModel.state.collectAsStateWithLifecycle()
    val queue by SendModel.queue.collectAsStateWithLifecycle(null)
    LaunchedEffect(Unit) { SendModel.open(context) }
    LifecycleResumeEffect(Unit) {
        CopyModel.refresh(context)
        onPauseOrDispose { }
    }
    BackHandler(enabled = ui.step != SendStep.QUEUE) { SendModel.back(context) }
    when (ui.step) {
        SendStep.QUEUE -> QueueScreen(ui, queue)
        SendStep.BROWSE -> BrowseScreen(ui)
        SendStep.REVIEW -> ReviewScreen(ui)
        SendStep.DESTINATION -> DestinationScreen(ui, mobileByDefault = queue?.settings?.allowMobileData == true)
    }
}

@Composable
private fun QueueScreen(ui: SendUi, queue: QueueSnapshot?) {
    val context = LocalContext.current
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val connecting by DriveEssay.busy.collectAsStateWithLifecycle()
    val supports by CopyModel.state.collectAsStateWithLifecycle()
    val live by SendJobService.live.collectAsStateWithLifecycle()
    val running by SendJobService.running.collectAsStateWithLifecycle()
    val coming by QueueFeed.state.collectAsStateWithLifecycle()
    val connect = rememberDriveConnect()
    val pickSsd = rememberSsdPicker()
    val free = ui.busy == null
    val connected = drive.folder != null

    ScreenFrame(
        "Envoyer vers le Drive",
        action = {
            when {
                queue == null -> Detail("Ouverture de la file d'envoi...")
                !connected -> MainAction("Se connecter au Drive", connecting == null, connecting, connect)
                supports.ssdQuestion != null -> Detail("Répondez d'abord à la question sur le SSD.")
                !supports.hasSsd -> MainAction("Choisir le SSD", free && !supports.checking, ui.busy, pickSsd)
                else -> QueueActions(queue, coming, running, free, ui.busy)
            }
        },
    ) {
        if (queue == null) return@ScreenFrame
        if (queue.items.isEmpty() && coming == null) {
            ScrollBody {
                ui.error?.let { Notice(it) }
                if (!connected) DriveFeedback()
                SupportQuestion(free, pickSsd)
                Body(
                    when {
                        !connected -> "Connectez-vous avec le compte ESAM, puis choisissez le dossier de l'année, par exemple « 2026 »."
                        !supports.hasSsd -> "Branchez le SSD, puis choisissez-le. Aucun fichier existant ne sera modifié."
                        else -> "Rien à envoyer pour l'instant."
                    },
                )
                if (connected && supports.hasSsd) {
                    Detail("Choisissez une intervention sur le SSD, ou lancez « Sauvegarder et envoyer » dans l'onglet Carte : l'envoi suivra la copie.")
                }
            }
        } else {
            QueueList(ui, queue, coming, live, running, free) {
                if (!connected) DriveFeedback()
                SupportQuestion(free, pickSsd)
            }
        }
    }
}

/** Ce qui fait avancer la file d'abord, un nouvel envoi ensuite. */
@Composable
private fun ColumnScope.QueueActions(queue: QueueSnapshot, coming: Coming?, running: Boolean, free: Boolean, busy: String?) {
    val context = LocalContext.current
    val failures = queue.items.count { it.status == ItemStatus.FAILED }
    val stopped = queue.settings.paused || queue.settings.blockedBy != null
    val active = queue.hasWork || coming != null
    val add = { SendModel.startChoosing(context) }
    when {
        busy != null -> MainAction(busy, false, busy) {}
        active && !running && stopped -> {
            MainAction("Reprendre l'envoi", free) { SendModel.resume(context) }
            QuietAction("Ajouter des fichiers", free, Modifier.fillMaxWidth(), add)
        }
        active -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryAction("Pause", free, Modifier.weight(1f)) { SendModel.pause(context) }
            SecondaryAction("Ajouter", free, Modifier.weight(1f), add)
        }
        failures > 0 -> {
            MainAction(if (failures > 1) "Relancer les ${number(failures)} échecs" else "Relancer l'échec", free) { SendModel.retry(context) }
            QuietAction("Envoyer autre chose", free, Modifier.fillMaxWidth(), add)
        }
        else -> MainAction("Choisir quoi envoyer", free, onClick = add)
    }
}

@Composable
private fun QueueList(
    ui: SendUi, queue: QueueSnapshot, coming: Coming?, live: Map<Long, FileProgress>, running: Boolean, free: Boolean,
    before: @Composable () -> Unit,
) {
    val context = LocalContext.current
    var showPending by rememberSaveable { mutableStateOf(false) }
    var showArrived by rememberSaveable { mutableStateOf(false) }
    val (busy, idle) = queue.items.partition { it.id in live }
    val failed = idle.filter { it.status == ItemStatus.FAILED }
    val pending = idle.filter { it.status == ItemStatus.PENDING }
    val arrived = idle.filter { it.status.isArrived }
    ListBody {
        ui.error?.let { item { Notice(it) } }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                before()
                QueueSummary(queue, coming, live, running, free)
            }
        }
        if (failed.isNotEmpty()) {
            item(key = "echecs") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusLine("En échec : ${number(failed.size)}", Tone.FAILURE, Modifier.weight(1f), MaterialTheme.typography.titleMedium)
                    // Le grand bouton du bas s'en charge quand plus rien n'est en cours.
                    if (queue.hasWork) QuietAction("Tout relancer", free) { SendModel.retry(context) }
                }
            }
            lines(failed, live, free)
        }
        if (busy.isNotEmpty()) {
            item(key = "en-cours") { Text("En cours : ${number(busy.size)}", style = MaterialTheme.typography.titleMedium) }
            lines(busy, live, free)
        }
        if (pending.isNotEmpty()) {
            item(key = "attente") { FoldLine("En attente : ${number(pending.size)}", showPending) { showPending = !showPending } }
            if (showPending) lines(pending, live, free)
        }
        if (arrived.isNotEmpty()) {
            item(key = "arrives") { FoldLine("Arrivés dans Drive : ${number(arrived.size)}", showArrived) { showArrived = !showArrived } }
            if (showArrived) lines(arrived, live, free)
        }
        if (queue.items.isNotEmpty()) item(key = "vider") { ClearQueue(queue.hasWork, coming != null, free) }
    }
}

private fun LazyListScope.lines(items: List<QueueItem>, live: Map<Long, FileProgress>, free: Boolean) =
    items(items, key = { it.id }) { QueueLine(it, live[it.id], free) }

@Composable
private fun QueueSummary(queue: QueueSnapshot, coming: Coming?, live: Map<Long, FileProgress>, running: Boolean, free: Boolean) {
    val context = LocalContext.current
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    val run = runs.send?.takeIf { it.kind == RunKind.QUEUE }
    val sending = run?.takeIf { it.outcome == null }
    val totals = QueueTotals.of(queue.items, live, coming)
    val active = queue.hasWork || coming != null
    val settings = queue.settings
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (sending != null) {
            RunProgress(sending)
        } else {
            val percent = percentDone(totals.bytesArrived, totals.bytes)
            val blocked = settings.blockedBy
            when {
                !active && totals.filesFailed == 0 -> Notice("Tout est arrivé et vérifié.", Tone.SUCCESS)
                !active -> Notice("Terminé, avec des échecs à relancer.", Tone.WARNING)
                blocked != null -> Notice(blocked, Tone.WARNING)
                settings.paused -> Notice("Envoi en pause. Il reprendra où il en était.", Tone.INFO)
                coming != null -> Notice("L'envoi partira dès le premier fichier copié et vérifié.", Tone.INFO)
                running -> Notice("L'envoi commencera quand la carte sera copiée.", Tone.INFO)
                else -> {
                    Notice(
                        if (settings.allowMobileData) "L'envoi attend le réseau. Il partira tout seul."
                        else "L'envoi attend le Wi-Fi. Il partira tout seul.", Tone.INFO,
                    )
                    QuietAction("Relancer maintenant", free) { SendModel.resume(context) }
                }
            }
            if (active) Percent(percent ?: 0)
            if (active) ProgressBar(percent ?: 0)
            Text(readable(totals.detail), style = MaterialTheme.typography.titleMedium.tabular())
        }
        if (coming != null && sending != null) Detail("La copie de la carte continue. Chaque fichier s'ajoute ici dès qu'il est vérifié sur le SSD.")
        if (active) {
            SwitchLine(
                "Utiliser aussi les données mobiles",
                if (settings.allowMobileData) "Reste ${formatBytes(totals.bytes - totals.bytesArrived)} à envoyer." else "L'envoi se fait en Wi-Fi seulement.",
                settings.allowMobileData, free,
            ) { SendModel.setMobileData(context, it) }
        }
        run?.let { RunDetails(it) }
    }
}

/** Un fichier de la file. Le retrait, rare, est dans le menu. */
@Composable
private fun QueueLine(item: QueueItem, progress: FileProgress?, free: Boolean) {
    val context = LocalContext.current
    val percent = progress?.let { percentDone(it.bytesDone, item.size) ?: 0 }
    // Police agrandie : à côté du nom, le bouton ne lui laisserait que quelques lettres.
    val stacked = LocalDensity.current.fontScale > 1.3f
    val retry: @Composable () -> Unit = {
        if (item.status == ItemStatus.FAILED) QuietAction("Relancer", free) { SendModel.retry(context, item.id) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Le début et la fin distinguent deux vidéos DJI : date, puis numéro et caméra.
            Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            val (state, color) = stateOf(item, progress, percent)
            Detail(listOfNotNull(formatBytes(item.size), state).joinToString(", "), color)
            Text(
                item.location, color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.StartEllipsis,
            )
            if (percent != null) ProgressBar(percent)
            if (stacked) retry()
        }
        if (!stacked) retry()
        if (!item.status.isArrived) LineMenu(item, free)
    }
}

@Composable
private fun stateOf(item: QueueItem, progress: FileProgress?, percent: Int?) = when {
    progress != null -> when (progress.stage) {
        FileProgress.Stage.PREPARING -> "lecture $percent %"
        FileProgress.Stage.SENDING -> "envoi $percent %"
        FileProgress.Stage.CHECKING -> "vérification"
    } to EsamColors.text
    item.status == ItemStatus.SENT -> "envoyé et vérifié" to EsamColors.success
    item.status == ItemStatus.ALREADY_THERE -> "déjà dans Drive" to EsamColors.success
    item.problem != null -> item.problem to if (item.status == ItemStatus.FAILED) EsamColors.failure else EsamColors.warning
    item.confirmedBytes > 0 -> "reprendra à ${percentDone(item.confirmedBytes, item.size) ?: 0} %" to EsamColors.textSecondary
    else -> null to EsamColors.textSecondary
}

@Composable
private fun LineMenu(item: QueueItem, free: Boolean) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, Modifier.size(56.dp)) { Ico(R.drawable.ic_more, "Autres actions pour ${item.name}", EsamColors.textSecondary) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(
                text = { Body("Retirer de la file") }, enabled = free,
                onClick = {
                    open = false
                    SendModel.remove(context, item.id)
                },
            )
        }
    }
}

@Composable
private fun ClearQueue(hasWork: Boolean, copying: Boolean, free: Boolean) {
    val context = LocalContext.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    QuietAction("Vider la file", free) { confirming = true }
    if (confirming) {
        ConfirmDialog(
            "Vider la file ?",
            if (copying) "L'envoi de cette carte est annulé. Sa copie sur le SSD continue. Rien n'est supprimé, ni sur le SSD ni sur Drive."
            else if (hasWork) "L'envoi s'arrête et l'appli oublie ces fichiers. Rien n'est supprimé, ni sur le SSD ni sur Drive."
            else "L'appli oublie cette liste. Rien n'est supprimé, ni sur le SSD ni sur Drive.",
            "Vider", { SendModel.clear(context) }, { confirming = false }, dismiss = "Garder",
        )
    }
}
