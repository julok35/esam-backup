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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.SsdAnswers
import fr.julok.esamsauvegarde.copy.SupportQuestion
import fr.julok.esamsauvegarde.copy.rememberSsdPicker
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.percentDone
import fr.julok.esamsauvegarde.core.metrics.thermalLabel
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueRunner
import fr.julok.esamsauvegarde.core.queue.QueueSettings
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.QueueTotals
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveFeedback
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.YearReminder
import fr.julok.esamsauvegarde.drive.rememberDriveConnect
import fr.julok.esamsauvegarde.drive.rememberReconnect
import fr.julok.esamsauvegarde.run.Lane
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.run.lane
import fr.julok.esamsauvegarde.ui.Answer
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.ConfirmDialog
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.FoldLine
import fr.julok.esamsauvegarde.ui.Ico
import fr.julok.esamsauvegarde.ui.ListBody
import fr.julok.esamsauvegarde.ui.LocalOpenDesk
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.ProgressBar
import fr.julok.esamsauvegarde.ui.QuietAction
import fr.julok.esamsauvegarde.ui.RunDetails
import fr.julok.esamsauvegarde.ui.RunVerdict
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.SwitchLine
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files
import fr.julok.esamsauvegarde.ui.number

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
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    val connect = rememberDriveConnect()
    // L'accord redonné, il n'y a plus rien à décider : l'envoi repart sans un appui de plus.
    val reconnect = rememberReconnect { SendModel.reconnected(context) }
    val pickSsd = rememberSsdPicker()
    val free = ui.busy == null
    val connected = drive.folder != null
    val around = rememberSurroundings(ui.busy, running)
    val run = runs.send?.takeIf { it.kind == RunKind.QUEUE }
    val sending = run?.takeIf { it.outcome == null }
    val active = queue != null && (queue.hasWork || coming != null)
    val standing = when {
        queue == null || !active -> null
        sending == null -> standingOf(
            queue, coming, running, runs.active.any { it.kind.lane == Lane.COPY }, around,
            run?.takeIf { it.outcome == RunOutcome.INTERRUPTED }?.message?.takeIf { it.isNotBlank() },
        )
        sending.needsAction -> Standing(sending.message, Tone.WARNING, sending.message)
        // Des octets passent encore : l'envoi a son propre réseau, il n'est pas en pause.
        else -> pauseWhileSending(queue, coming, live, around?.network.takeIf { sending.currentSpeed < 1 }, System.currentTimeMillis())
    }
    val totals = queue?.let { QueueTotals.of(it.items, live, coming) }
    val failures = remember(queue?.items) { queue?.let { failureGroups(it.items) }.orEmpty() }
    val word = queue?.let { headerWord(it.settings, sending, standing, active, failures) }
    // Un échec doit se voir sans défiler : le pourcentage lui laisse la place.
    val compact = totals != null && totals.filesFailed > 0 || LocalDensity.current.fontScale > 1.3f ||
        LocalConfiguration.current.screenHeightDp < LOW_SCREEN_DP
    val header: (@Composable () -> Unit)? = if (totals != null && (active || totals.filesFailed > 0)) {
        { QueueHeader(totals, sending, held = standing != null, word, compact) }
    } else {
        null
    }

    ScreenFrame(
        "Envoyer vers Drive",
        pinned = header,
        action = {
            when {
                queue == null && ui.error != null -> MainAction("Réessayer") { SendModel.reopen(context) }
                queue == null -> Detail("Ouverture de la file d'envoi...")
                supports.ssdQuestion != null -> SsdAnswers(free, pickSsd)
                !connected -> MainAction("Se connecter à Drive", connecting == null, connecting, connect)
                standing?.needsLogin == true -> MainAction("Se reconnecter à Drive", free && connecting == null, connecting ?: ui.busy, reconnect)
                !supports.hasSsd -> MainAction("Choisir le SSD", free && !supports.checking, ui.busy, pickSsd)
                else -> QueueActions(queue, active, standing, free, ui.busy)
            }
        },
    ) {
        if (queue == null) {
            ui.error?.let { ScrollBody { Answer("Envoi impossible", Tone.FAILURE, it) } }
            return@ScreenFrame
        }
        if (queue.items.isEmpty() && coming == null) {
            ScrollBody {
                ui.error?.let { Notice(it) }
                if (!connected) DriveFeedback()
                SupportQuestion()
                Body(
                    when {
                        !connected -> "Connectez-vous avec le compte ESAM, puis choisissez le dossier de l'année, par exemple « 2026 »."
                        !supports.hasSsd -> "Branchez le SSD, puis choisissez-le. Aucun fichier existant ne sera modifié."
                        else -> "Rien à envoyer pour l'instant."
                    },
                )
                if (connected && supports.hasSsd) {
                    YearReminder()
                    Detail("Choisissez une intervention sur le SSD, ou lancez « Sauvegarder et envoyer » dans l'onglet Carte : l'envoi suivra la copie.")
                }
                if (connected) SecondaryAction("Ranger dans Drive", onClick = LocalOpenDesk.current)
            }
        } else {
            val questions: (@Composable () -> Unit)? = if (!connected || standing?.needsLogin == true || supports.ssdQuestion != null) {
                {
                    if (!connected || standing?.needsLogin == true) DriveFeedback()
                    SupportQuestion()
                }
            } else {
                null
            }
            QueueList(ui, queue, active, coming, live, run, standing, free, questions)
        }
    }
}

/** Où en est la file, en deux mots, à côté du pourcentage. Null pendant l'envoi : le temps restant prend la place. */
private fun headerWord(settings: QueueSettings, sending: RunState?, standing: Standing?, active: Boolean, failures: List<FailureGroup>): String? = when {
    sending?.needsAction == true -> "En pause"
    standing?.needsResume == true -> if (settings.paused && settings.blockedBy == null) "En pause" else "Envoi arrêté"
    standing != null -> "En attente"
    !active && failures.any { !it.settled } -> "Envoi incomplet"
    else -> null
}

/** Ce qui fait avancer la file d'abord, un nouvel envoi ensuite. */
@Composable
private fun ColumnScope.QueueActions(queue: QueueSnapshot, active: Boolean, standing: Standing?, free: Boolean, busy: String?) {
    val context = LocalContext.current
    val retryable = remember(queue.items) { failureGroups(queue.items).filter { it.canRetry }.sumOf { it.items.size } }
    val add = { SendModel.startChoosing(context) }
    when {
        busy != null -> MainAction(busy, false, busy) {}
        standing?.needsResume == true -> {
            MainAction("Reprendre l'envoi", free) { SendModel.resume(context) }
            QuietAction("Ajouter des fichiers", free, Modifier.fillMaxWidth(), add)
        }
        // Mêmes places que « Reprendre l'envoi » : le pouce retrouve le geste au même endroit.
        active -> {
            SecondaryAction("Mettre en pause", free) { SendModel.pause(context) }
            QuietAction("Ajouter des fichiers", free, Modifier.fillMaxWidth(), add)
        }
        retryable > 0 -> {
            MainAction(if (retryable > 1) "Relancer ${number(retryable)} échecs" else "Relancer l'échec", free) { SendModel.retry(context) }
            QuietAction("Envoyer autre chose", free, Modifier.fillMaxWidth(), add)
        }
        else -> MainAction("Choisir quoi envoyer", free, onClick = add)
    }
}

@Composable
private fun QueueList(
    ui: SendUi, queue: QueueSnapshot, active: Boolean, coming: Coming?, live: Map<Long, FileProgress>, run: RunState?, standing: Standing?,
    free: Boolean, questions: (@Composable () -> Unit)?,
) {
    val context = LocalContext.current
    var showPending by rememberSaveable { mutableStateOf(false) }
    var showArrived by rememberSaveable { mutableStateOf(false) }
    /** Causes dont tous les fichiers sont montrés. */
    var unfolded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val groups = remember(queue.items) { failureGroups(queue.items) }
    val (busy, idle) = queue.items.partition { it.id in live }
    val pending = idle.filter { it.status == ItemStatus.PENDING }
    val arrived = idle.filter { it.status.isArrived }
    ListBody {
        ui.error?.let { item { Notice(it) } }
        val finished = !active && groups.isEmpty()
        if (questions != null || standing != null || finished) item(key = "etat") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                questions?.invoke()
                if (standing != null) Notice(standing.text, standing.tone)
                if (standing?.canHurry == true) QuietAction("Reprendre maintenant", free) { SendModel.resume(context) }
                // L'accord a pu être redonné dans les réglages : la file ne le sait pas.
                if (standing?.needsLogin == true) QuietAction("Reprendre sans se reconnecter", free) { SendModel.resume(context) }
                if (standing?.needsWifi == true) MobileData(queue, coming, free)
                if (finished) Finished(queue, run)
            }
        }
        // Le résultat, avec son « Ne pas formater », passe avant le détail des causes.
        val summed = !active && groups.isNotEmpty() && run?.outcome == RunOutcome.PARTIAL
        if (summed) item(key = "bilan") { Finished(queue, run) }
        // Un seul échec : le bouton du bas le relance déjà.
        val retryable = groups.sumOf { if (it.canRetry) it.items.size else 0 }
        for (group in groups) {
            item(key = "cause-${group.cause}") { FailureNotice(group) }
            val open = group.items.size <= FEW_FILES || group.cause in unfolded
            // Une cause ne doit pas repousser la suivante hors de l'écran.
            lines(if (open) group.items else group.items.take(FEW_FILES), live, free, group.canRetry && (active || retryable > 1), group.settled)
            if (group.items.size > FEW_FILES) {
                item(key = "suite-${group.cause}") {
                    FoldLine("Voir les ${files(group.items.size)}", open) {
                        unfolded = if (open) unfolded - group.cause else unfolded + group.cause
                    }
                }
            }
        }
        if (active && retryable > 1) {
            // Le grand bouton du bas s'en charge quand plus rien n'est en cours.
            item(key = "relancer") { SecondaryAction("Relancer tous les échecs", free) { SendModel.retry(context) } }
        }
        // Des fichiers déjà réparés ne rendent pas l'envoi incomplet : leur message suffit.
        if (!active && !summed && groups.any { !it.settled }) item(key = "bilan") { Finished(queue, run) }
        val heat = run?.takeIf { it.outcome == null }?.samples?.lastOrNull()?.device?.thermalStatus
        if (heat != null && heat >= HOT) {
            item(key = "chaleur") { Notice("Le téléphone chauffe (${thermalLabel(heat).lowercase()}) : mettez-le à l'ombre, sans coque.", Tone.WARNING) }
        }
        if (busy.isNotEmpty()) {
            item(key = "en-cours") { Text("En cours : ${number(busy.size)}", style = MaterialTheme.typography.titleMedium) }
            lines(busy, live, free)
        }
        if (coming != null && run?.outcome == null && run != null) {
            item(key = "copie") { Detail("La copie de la carte continue. Chaque fichier s'ajoute ici dès qu'il est vérifié sur le SSD.") }
        }
        if (active && standing?.needsWifi != true) item(key = "reseau") { MobileData(queue, coming, free) }
        if (pending.isNotEmpty()) {
            item(key = "attente") { FoldLine("En attente : ${number(pending.size)}", showPending) { showPending = !showPending } }
            if (showPending) lines(pending, live, free)
        }
        if (arrived.isNotEmpty()) {
            item(key = "arrives") { FoldLine("Arrivés dans Drive : ${number(arrived.size)}", showArrived) { showArrived = !showArrived } }
            if (showArrived) lines(arrived, live, free)
        }
        if (run != null) item(key = "vitesse") { RunDetails(run) }
        // Impossible pendant un envoi : inutile de le proposer alors.
        if (!active && coming == null) item(key = "ranger") { SecondaryAction("Ranger dans Drive", onClick = LocalOpenDesk.current) }
        if (queue.items.isNotEmpty()) item(key = "vider") { ClearQueue(queue.hasWork, coming != null, free) }
    }
}

private fun LazyListScope.lines(items: List<QueueItem>, live: Map<Long, FileProgress>, free: Boolean, canRetry: Boolean = false, settled: Boolean = false) =
    items(items, key = { it.id }) { QueueLine(it, live[it.id], free, canRetry, settled) }

@Composable
private fun MobileData(queue: QueueSnapshot, coming: Coming?, free: Boolean) {
    val context = LocalContext.current
    val allowed = queue.settings.allowMobileData
    val totals = QueueTotals.of(queue.items, coming = coming)
    SwitchLine(
        "Utiliser aussi les données mobiles",
        if (allowed) "Reste ${formatBytes(totals.bytes - totals.bytesArrived)} à envoyer." else "L'envoi se fait en Wi-Fi seulement.",
        allowed, free,
    ) { SendModel.setMobileData(context, it) }
}

/** Fin de l'envoi. La phrase du moteur nomme les vols incomplets ; appli rouverte depuis, la file les redonne. */
@Composable
private fun Finished(queue: QueueSnapshot, run: RunState?) {
    val failed = queue.items.any { it.status == ItemStatus.FAILED }
    // Une relance ou un retrait a pu changer la file depuis : l'ancien bilan ne vaut alors plus rien.
    if (run != null && run.outcome == (if (failed) RunOutcome.PARTIAL else RunOutcome.VERIFIED)) {
        // Sur sa propre ligne, cette consigne prend sa couleur et son signe.
        return RunVerdict(run.copy(message = run.message.replace(" Ne pas formater", "\nNe pas formater")))
    }
    if (!failed) return Notice("Tout est arrivé et vérifié.", Tone.SUCCESS)
    Notice(listOfNotNull("Envoi terminé, mais incomplet.", QueueRunner.incompleteFlights(queue.items)).joinToString(" "), Tone.WARNING)
}

/** Un fichier de la file. Le retrait, rare, est dans le menu. [canRetry] : un échec qu'une relance peut réparer. [settled] : déjà réparé. */
@Composable
private fun QueueLine(item: QueueItem, progress: FileProgress?, free: Boolean, canRetry: Boolean, settled: Boolean) {
    val context = LocalContext.current
    val percent = progress?.let { percentDone(it.bytesDone, item.size) ?: 0 }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FileName(item.name)
            val (state, color) = if (settled) "ancienne copie" to EsamColors.textSecondary else stateOf(item, progress, percent)
            Detail(listOfNotNull(formatBytes(item.size), state).joinToString(", "), color)
            if (progress == null && item.status == ItemStatus.PENDING && item.problem != null) {
                Detail("${item.problem} Nouvel essai automatique.", EsamColors.warning)
            }
            Text(
                item.location, color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.StartEllipsis,
            )
            if (percent != null) ProgressBar(percent)
            // Sous le nom, et non à côté : il ne lui laisserait que quelques lettres.
            if (canRetry) SecondaryAction("Relancer", free) { SendModel.retry(context, item.id) }
        }
        if (!item.status.isArrived) LineMenu(item, free)
    }
}

/** Nom entier : l'heure, le numéro et la caméra distinguent deux vidéos DJI. Se coupe après un tiret bas, pas au milieu de l'heure. */
@Composable
private fun FileName(name: String) = Text(
    name.replace("_", "_\u200B"),
    // TalkBack et la recherche gardent le vrai nom.
    Modifier.clearAndSetSemantics { text = AnnotatedString(name) },
    style = MaterialTheme.typography.bodyLarge,
)

@Composable
private fun stateOf(item: QueueItem, progress: FileProgress?, percent: Int?) = when {
    progress != null -> when (progress.stage) {
        FileProgress.Stage.PREPARING -> "lecture $percent %"
        FileProgress.Stage.SENDING -> "envoi $percent %"
        FileProgress.Stage.CHECKING -> "vérification"
    } to EsamColors.text
    item.status == ItemStatus.SENT -> "envoyé et vérifié" to EsamColors.success
    item.status == ItemStatus.ALREADY_THERE -> "déjà dans Drive" to EsamColors.success
    item.status == ItemStatus.FAILED -> "en échec" to EsamColors.failure
    item.confirmedBytes > 0 -> "reprendra à ${percentDone(item.confirmedBytes, item.size) ?: 0} %" to EsamColors.textSecondary
    else -> null to EsamColors.textSecondary
}

/** Montrés d'office pour chaque cause d'échec. */
private const val FEW_FILES = 3

/** Téléphone couché : la hauteur manque. */
private const val LOW_SCREEN_DP = 480

/** À partir de « chauffe modérée », Android ralentit le téléphone. */
private const val HOT = 2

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
