/* Onglet Envoi : avancement de la file, puis les fichiers, les échecs en premier. */
package fr.julok.esamsauvegarde.send

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.text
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
import fr.julok.esamsauvegarde.ui.EmptyState
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.FlushStart
import fr.julok.esamsauvegarde.ui.FoldLine
import fr.julok.esamsauvegarde.ui.Group
import fr.julok.esamsauvegarde.ui.ICON_GAP
import fr.julok.esamsauvegarde.ui.Ico
import fr.julok.esamsauvegarde.ui.LeadIcon
import fr.julok.esamsauvegarde.ui.ListBody
import fr.julok.esamsauvegarde.ui.LocalOpenDesk
import fr.julok.esamsauvegarde.ui.Loading
import fr.julok.esamsauvegarde.ui.LocalOpenBackup
import fr.julok.esamsauvegarde.ui.LocalSnackbar
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.MessageLines
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.ProgressBar
import fr.julok.esamsauvegarde.ui.QuietAction
import fr.julok.esamsauvegarde.ui.RunDetails
import fr.julok.esamsauvegarde.ui.RunVerdict
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.StatusLine
import fr.julok.esamsauvegarde.ui.SwitchLine
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files
import fr.julok.esamsauvegarde.ui.icon
import fr.julok.esamsauvegarde.ui.meta
import fr.julok.esamsauvegarde.ui.number
import fr.julok.esamsauvegarde.ui.of
import kotlinx.coroutines.launch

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
    val remove = rememberRemoval()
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
    val failures = remember(queue?.items, queue?.loose) { queue?.let { failureGroups(it.items, it.loose) }.orEmpty() }
    val word = queue?.let { headerWord(it.settings, sending, standing, active, failures) }
    // Un échec, ou un dossier perdu, doit se voir sans défiler : le pourcentage lui laisse la place.
    val compact = totals != null && totals.filesFailed > 0 || standing?.needsFolder == true || LocalDensity.current.fontScale > 1.3f ||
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
                queue == null -> Loading("Ouverture de la file d'envoi...")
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
                // La ligne retirée, plus rien d'autre ne dirait qu'un fichier faux porte encore un vrai nom.
                QueueRunner.damagedInDrive(emptyList(), queue.loose.filter { it.isWrong })?.let { Notice(it, Tone.WARNING) }
                if (!connected) DriveFeedback()
                SupportQuestion()
                when {
                    !connected -> EmptyState(R.drawable.ic_cloud_upload, "Drive n'est pas connecté", "Connectez-vous avec le compte ESAM, puis choisissez le dossier de l'année, par exemple « 2026 ».")
                    !supports.hasSsd -> EmptyState(R.drawable.ic_storage, "SSD pas encore choisi", "Branchez le SSD, puis choisissez-le. Aucun fichier existant ne sera modifié.")
                    else -> EmptyState(
                        R.drawable.ic_cloud_upload, "Rien à envoyer pour l'instant",
                        "Choisissez une intervention sur le SSD, ou lancez « Sauvegarder et envoyer » dans l'onglet Carte : l'envoi suivra la copie.",
                    )
                }
                if (connected && supports.hasSsd) YearReminder()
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
            QueueList(ui, queue, active, coming, live, run, standing, free, remove, questions)
        }
    }
}

/** Retire un fichier de la file, puis le confirme une fois le retrait enregistré, jamais à l'appui, avec de quoi l'annuler. */
@Composable
private fun rememberRemoval(): (Long) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    return { id ->
        SendModel.remove(context, id) { item ->
            scope.launch {
                // Un second retrait rend le premier définitif : un seul « Annuler » à la fois, sans doute possible.
                snackbar.currentSnackbarData?.dismiss()
                val answer = snackbar.showSnackbar("Retiré de la file. Le fichier reste sur le SSD.", "Annuler", duration = SnackbarDuration.Long)
                if (answer == SnackbarResult.ActionPerformed) SendModel.restore(context, item)
            }
        }
    }
}

/** Où en est la file, en deux mots, à côté du pourcentage. Null pendant l'envoi : le temps restant prend la place. */
private fun headerWord(settings: QueueSettings, sending: RunState?, standing: Standing?, active: Boolean, failures: List<FailureGroup>): String? = when {
    sending?.needsAction == true -> if (sending.message.startsWith("SSD débranché")) "SSD débranché" else "En pause"
    standing?.needsResume == true -> if (settings.paused && settings.blockedBy == null) "En pause" else "Envoi arrêté"
    standing != null -> "En attente"
    !active && failures.any { !it.settled && !it.onlyCleaning } -> "Envoi incomplet"
    else -> null
}

/** Ce qui fait avancer la file d'abord, un nouvel envoi ensuite. */
@Composable
private fun ColumnScope.QueueActions(queue: QueueSnapshot, active: Boolean, standing: Standing?, free: Boolean, busy: String?) {
    val context = LocalContext.current
    val retryable = remember(queue.items) { failureGroups(queue.items).filter { it.canRetry }.sumOf { it.items.size } }
    val needsBackup = remember(queue.items) { failureGroups(queue.items).any { it.needsBackup } }
    val elsewhere = remember(queue.items) { failureGroups(queue.items).any { it.otherFolder } }
    val openBackup = LocalOpenBackup.current
    val add = { SendModel.startChoosing(context) }
    when {
        busy != null -> MainAction(busy, false, busy) {}
        // Rétabli dans Drive entre-temps, le dossier convient de nouveau : la reprise reste à côté.
        standing?.needsFolder == true -> {
            MainAction(OTHER_FOLDER, free) { SendModel.chooseElsewhere(context) }
            QuietAction("Reprendre l'envoi", free, Modifier.fillMaxWidth()) { SendModel.resume(context) }
        }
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
        elsewhere -> {
            MainAction(OTHER_FOLDER, free) { SendModel.chooseElsewhere(context) }
            QuietAction("Envoyer autre chose", free, Modifier.fillMaxWidth(), add)
        }
        // Le message dit de refaire la sauvegarde : le bouton plein y mène.
        needsBackup && openBackup != null -> {
            MainAction("Ouvrir l'onglet Carte", free, onClick = openBackup)
            QuietAction("Envoyer autre chose", free, Modifier.fillMaxWidth(), add)
        }
        else -> MainAction("Choisir quoi envoyer", free, onClick = add)
    }
}

@Composable
private fun QueueList(
    ui: SendUi, queue: QueueSnapshot, active: Boolean, coming: Coming?, live: Map<Long, FileProgress>, run: RunState?, standing: Standing?,
    free: Boolean, remove: (Long) -> Unit, questions: (@Composable () -> Unit)?,
) {
    val context = LocalContext.current
    var showPending by rememberSaveable { mutableStateOf(false) }
    var showArrived by rememberSaveable { mutableStateOf(false) }
    /** Causes dont tous les fichiers sont montrés. */
    var unfolded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val groups = remember(queue.items, queue.loose) { failureGroups(queue.items, queue.loose) }
    val (busy, idle) = queue.items.partition { it.id in live }
    val pending = idle.filter { it.status == ItemStatus.PENDING }
    val arrived = idle.filter { it.status.isArrived }
    val finished = !active && groups.isEmpty()
    // Le résultat, avec son « Ne pas formater », passe avant le détail des causes.
    val summed = !active && groups.isNotEmpty() && run?.outcome == RunOutcome.PARTIAL
    // Appli rouverte : le moteur n'a plus son bilan. Des fichiers déjà réparés ne rendent pas l'envoi incomplet.
    val reopened = !active && !summed && groups.any { !it.settled && !it.onlyCleaning }
    val list = rememberLazyListState()
    // Une liste garde sa première ligne en place : ce qui arrive au-dessus, bilan ou pause, resterait caché.
    // Celui qui a déjà fait défiler n'est pas ramené en haut.
    val above = listOf(ui.error != null, questions != null, standing != null, finished, summed, reopened)
    var shownAbove by remember { mutableStateOf(above) }
    if (above != shownAbove) SideEffect {
        shownAbove = above
        if (list.firstVisibleItemIndex == 0) list.requestScrollToItem(0)
    }
    ListBody(list) {
        ui.error?.let { item { Notice(it) } }
        if (questions != null || standing != null || finished) item(key = "etat") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                questions?.invoke()
                if (standing != null) Notice(standing.text, standing.tone)
                if (standing?.canHurry == true) QuietAction("Reprendre maintenant", free, FlushStart) { SendModel.resume(context) }
                // L'accord a pu être redonné dans les réglages : la file ne le sait pas.
                if (standing?.needsLogin == true) QuietAction("Reprendre sans se reconnecter", free, FlushStart) { SendModel.resume(context) }
                if (standing?.needsWifi == true) MobileData(queue, coming, free)
                if (finished) Finished(queue, run)
            }
        }
        if (summed) item(key = "bilan") { Finished(queue, run) }
        // La consigne d'abord, sur une ligne : la cause, qui dit quoi faire, reste visible sans défiler.
        if (reopened) item(key = "bilan") { StatusLine("Ne pas formater la carte : des fichiers ne sont pas dans Drive.", Tone.WARNING, style = MaterialTheme.typography.titleMedium) }
        // Un seul échec : le bouton du bas le relance déjà.
        val retryable = groups.sumOf { if (it.canRetry) it.items.size else 0 }
        // Avant le détail des causes : un seul appui suffit. Le bouton du bas s'en charge quand plus rien n'est en cours.
        if (active && retryable > 1) {
            item(key = "relancer") { SecondaryAction("Relancer tous les échecs", free) { SendModel.retry(context) } }
        }
        for (group in groups) {
            // Plus d'air avant une nouvelle cause qu'entre une cause et ses fichiers.
            item(key = "cause-${group.cause}") { Box(Modifier.padding(top = if (group === groups.first()) 0.dp else 12.dp)) { FailureNotice(group) } }
            // Le bouton du bas a déjà un autre rôle : celui que la phrase nomme est juste dessous.
            if (group.otherFolder && (active || retryable > 0)) {
                item(key = "ailleurs-${group.cause}") { SecondaryAction(OTHER_FOLDER, free) { SendModel.chooseElsewhere(context) } }
            }
            val open = group.items.size <= FEW_FILES || group.cause in unfolded
            // Une cause ne doit pas repousser la suivante hors de l'écran.
            lines(if (open) group.items else group.items.take(FEW_FILES), live, free, remove, group.canRetry, inMenu = retryable > 1 || !active, settled = group.settled)
            if (group.items.size > FEW_FILES) {
                item(key = "suite-${group.cause}") {
                    FoldLine("Voir les ${files(group.items.size)}", open) {
                        unfolded = if (open) unfolded - group.cause else unfolded + group.cause
                    }
                }
            }
        }
        if (reopened) QueueRunner.incompleteFlights(queue.items)?.let { flights ->
            item(key = "vols") {
                // Le bandeau dit déjà « Envoi incomplet ».
                Box(Modifier.padding(top = 12.dp)) { Group { MessageLines(listOf(flights)) } }
            }
        }
        val heat = run?.takeIf { it.outcome == null }?.samples?.lastOrNull()?.device?.thermalStatus
        if (heat != null && heat >= HOT) {
            item(key = "chaleur") { Notice("Le téléphone chauffe (${thermalLabel(heat).lowercase()}) : mettez-le à l'ombre, sans coque.", Tone.WARNING) }
        }
        if (busy.isNotEmpty()) {
            item(key = "en-cours") { Text("En cours : ${number(busy.size)}", style = MaterialTheme.typography.titleMedium) }
            lines(busy, live, free, remove)
        }
        if (coming != null && run?.outcome == null && run != null) {
            item(key = "copie") { Detail("La copie de la carte continue. Chaque fichier s'ajoute ici dès qu'il est vérifié sur le SSD.") }
        }
        if (active && standing?.needsWifi != true) item(key = "reseau") { MobileData(queue, coming, free) }
        if (pending.isNotEmpty()) {
            item(key = "attente") { FoldLine("En attente : ${number(pending.size)}", showPending) { showPending = !showPending } }
            if (showPending) lines(pending, live, free, remove)
        }
        if (arrived.isNotEmpty()) {
            item(key = "arrives") { FoldLine("Arrivés dans Drive : ${number(arrived.size)}", showArrived) { showArrived = !showArrived } }
            if (showArrived) lines(arrived, live, free, remove)
        }
        if (run != null) item(key = "vitesse") { RunDetails(run) }
        // Impossible pendant un envoi : inutile de le proposer alors.
        if (!active && coming == null) item(key = "ranger") { SecondaryAction("Ranger dans Drive", onClick = LocalOpenDesk.current) }
        if (queue.items.isNotEmpty()) item(key = "vider") { ClearQueue(queue.hasWork, coming != null, free) }
    }
}

private fun LazyListScope.lines(items: List<QueueItem>, live: Map<Long, FileProgress>, free: Boolean, remove: (Long) -> Unit, canRetry: Boolean = false, inMenu: Boolean = false, settled: Boolean = false) =
    items(items, key = { it.id }) { QueueLine(it, live[it.id], free, remove, canRetry, inMenu, settled) }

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

/** Fin de l'envoi, tant que l'appli n'a pas été rouverte. La phrase du moteur nomme les vols incomplets. */
@Composable
private fun Finished(queue: QueueSnapshot, run: RunState?) {
    val failed = queue.items.any { it.status == ItemStatus.FAILED }
    // Une relance ou un retrait a pu changer la file depuis : l'ancien bilan ne vaut alors plus rien.
    if (run != null && run.outcome == (if (failed) RunOutcome.PARTIAL else RunOutcome.VERIFIED)) {
        // Sur sa propre ligne, cette consigne prend sa couleur et son signe.
        return RunVerdict(run.copy(message = run.message.replace(" Ne pas formater", "\nNe pas formater")))
    }
    if (!failed) return Notice("Les fichiers de cette liste sont arrivés et vérifiés. Avant de formater une carte, regardez l'onglet Carte.", Tone.SUCCESS)
}

/** Un fichier de la file. Le retrait, rare, est dans le menu. [canRetry] : un échec qu'une relance peut réparer. [inMenu] : un bouton commun les relance déjà tous. [settled] : déjà réparé. */
@Composable
private fun QueueLine(item: QueueItem, progress: FileProgress?, free: Boolean, remove: (Long) -> Unit, canRetry: Boolean, inMenu: Boolean, settled: Boolean) {
    val context = LocalContext.current
    val percent = progress?.let { percentDone(it.bytesDone, item.size) ?: 0 }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Nom entier : l'heure, le numéro et la caméra distinguent deux vidéos DJI.
            LongNames(item.name, MaterialTheme.typography.bodyLarge)
            val (state, tone) = if (settled) "ancienne copie" to null else stateOf(item, progress, percent)
            Row(horizontalArrangement = Arrangement.spacedBy(ICON_GAP)) {
                if (tone != null) LeadIcon(tone.icon, EsamColors.of(tone), MaterialTheme.typography.bodyMedium, size = 20.dp)
                Detail(meta(formatBytes(item.size), state), if (tone != null) EsamColors.of(tone) else if (progress != null) EsamColors.text else EsamColors.textSecondary)
            }
            if (progress == null && item.status == ItemStatus.PENDING && item.problem != null) {
                StatusLine("${item.problem} Nouvel essai automatique.", Tone.WARNING, style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                item.location, color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.StartEllipsis,
            )
            if (percent != null) ProgressBar(percent)
            // Sous le nom, et non à côté : il ne lui laisserait que quelques lettres.
            if (canRetry && !inMenu) Box(Modifier.padding(top = 8.dp)) { SecondaryAction("Relancer", free) { SendModel.retry(context, item.id) } }
        }
        if (!item.status.isArrived) LineMenu(item, free, remove, canRetry)
    }
}

@Composable
private fun stateOf(item: QueueItem, progress: FileProgress?, percent: Int?): Pair<String?, Tone?> = when {
    progress != null -> when (progress.stage) {
        FileProgress.Stage.PREPARING -> "lecture $percent %"
        FileProgress.Stage.SENDING -> "envoi $percent %"
        FileProgress.Stage.CHECKING -> "vérification"
    } to null
    item.status == ItemStatus.SENT -> "envoyé et vérifié" to Tone.SUCCESS
    item.status == ItemStatus.ALREADY_THERE -> "déjà dans Drive" to Tone.SUCCESS
    item.status == ItemStatus.FAILED -> "en échec" to Tone.FAILURE
    item.confirmedBytes > 0 -> "reprendra à ${percentDone(item.confirmedBytes, item.size) ?: 0} %" to null
    else -> null to null
}

private const val OTHER_FOLDER = "Choisir un autre dossier"

/** Montrés d'office pour chaque cause d'échec. */
private const val FEW_FILES = 3

/** Téléphone couché : la hauteur manque. */
private const val LOW_SCREEN_DP = 480

/** À partir de « chauffe modérée », Android ralentit le téléphone. */
private const val HOT = 2

@Composable
private fun LineMenu(item: QueueItem, free: Boolean, remove: (Long) -> Unit, canRetry: Boolean) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Box {
        // Le signe, et non sa zone à toucher, finit au bord droit de la page.
        IconButton({ open = true }, Modifier.offset(x = 16.dp).size(56.dp)) { Ico(R.drawable.ic_more, "Autres actions pour ${item.name}", EsamColors.textSecondary) }
        DropdownMenu(open, { open = false }) {
            if (canRetry) DropdownMenuItem(
                text = { Body("Relancer ce fichier") }, enabled = free,
                onClick = {
                    open = false
                    SendModel.retry(context, item.id)
                },
            )
            DropdownMenuItem(
                text = { Body("Retirer de la file") }, enabled = free,
                onClick = {
                    open = false
                    remove(item.id)
                },
            )
        }
    }
}

@Composable
private fun ClearQueue(hasWork: Boolean, copying: Boolean, free: Boolean) {
    val context = LocalContext.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    QuietAction("Vider la file", free, FlushStart) { confirming = true }
    if (confirming) {
        ConfirmDialog(
            "Vider la file ?",
            if (copying) "L'envoi de cette carte est annulé. Sa copie sur le SSD continue. Rien n'est supprimé, ni sur le SSD ni dans Drive."
            else if (hasWork) "L'envoi s'arrête et l'appli oublie ces fichiers. Pour les envoyer, il faudra les choisir de nouveau. Rien n'est supprimé, ni sur le SSD ni dans Drive."
            else "L'appli oublie cette liste, mais n'efface aucun fichier. Pour envoyer de nouveau, il faudra choisir quoi. Rien n'est supprimé, ni sur le SSD ni dans Drive.",
            "Vider", { SendModel.clear(context) }, { confirming = false }, dismiss = "Garder",
        )
    }
}
