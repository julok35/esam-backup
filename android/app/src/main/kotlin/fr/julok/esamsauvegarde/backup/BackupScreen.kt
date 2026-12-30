/* Onglet Carte : ce qui est branché, la sauvegarde en cours, puis le bilan de la dernière. */
package fr.julok.esamsauvegarde.backup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.copy.CopyEssay
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.CopyUiState
import fr.julok.esamsauvegarde.copy.SsdAnswers
import fr.julok.esamsauvegarde.copy.SupportQuestion
import fr.julok.esamsauvegarde.copy.Supports
import fr.julok.esamsauvegarde.copy.rememberCardPicker
import fr.julok.esamsauvegarde.copy.rememberPresence
import fr.julok.esamsauvegarde.copy.rememberSsdPicker
import fr.julok.esamsauvegarde.copy.toPlug
import fr.julok.esamsauvegarde.core.backup.CardBalance
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.drive.rememberReconnect
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.run.withoutFormatPermission
import fr.julok.esamsauvegarde.ui.Answer
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.ConfirmDialog
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EmptyState
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.Group
import fr.julok.esamsauvegarde.ui.ICON_GAP
import fr.julok.esamsauvegarde.ui.InterventionName
import fr.julok.esamsauvegarde.ui.LeadIcon
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.MessageLines
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.QuietAction
import fr.julok.esamsauvegarde.ui.Rule
import fr.julok.esamsauvegarde.ui.RunDetails
import fr.julok.esamsauvegarde.ui.RunProgress
import fr.julok.esamsauvegarde.ui.RunVerdict
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.SectionTitle
import fr.julok.esamsauvegarde.ui.StopAction
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files
import fr.julok.esamsauvegarde.ui.icon
import fr.julok.esamsauvegarde.ui.of
import fr.julok.esamsauvegarde.ui.openNotificationSettings
import fr.julok.esamsauvegarde.ui.rememberNotificationsAllowed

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
    WatchPluggedCard()
    // Contrôle refait dès la connexion rétablie : l'avertissement ne doit pas rester après la réparation.
    val reconnect = rememberReconnect { BackupModel.reconnected(context) }
    // Un autre SSD demande une autre analyse : retour à l'accueil. Ici, et non dans l'écran de la carte analysée, qui disparaît alors.
    val changeSsd = rememberSsdPicker { BackupModel.leave() }
    val prepared = ui.prepared
    val mine = runs.copy?.takeIf { it.kind == RunKind.BACKUP }
    BackHandler(enabled = prepared != null) { BackupModel.leave() }
    when {
        mine != null && mine.outcome == null -> InProgress(mine, ui, reconnect)
        prepared != null -> PreparedScreen(ui, prepared, free = ui.busy == null && !running, changeSsd)
        else -> Home(ui, mine, running, reconnect)
    }
}

@Composable
private fun InProgress(run: RunState, ui: BackupUi, onReconnect: () -> Unit) {
    val context = LocalContext.current
    val operation = ui.operation
    val departure = ui.departure
    val notified = rememberNotificationsAllowed()
    ScreenFrame(
        "Sauvegarde de la carte",
        action = {
            DepartureAction(departure, onReconnect)
            StopAction("Arrêter la sauvegarde", "Ce qui est déjà copié est gardé, et vous pourrez reprendre.") { CopyEssay.cancel(context) }
        },
    ) {
        ScrollBody {
            // Avant l'avancement : à lire à l'arrêt, avant de verrouiller.
            ui.error?.let { Notice(it, ui.errorTone) }
            // Un support à rebrancher passe avant tout : « Vous pouvez partir » serait alors faux.
            CardsNotice(departure)
            if (departure != null && !run.needsAction) DepartureNotice(departure, copying = true, onReconnect)
            RunProgress(run)
            if (departure?.needsAction == true && run.needsAction) DepartureNotice(departure, copying = true, onReconnect)
            // La consigne avant le nom du dossier : elle se lit avant de verrouiller, et ne doit pas passer sous le bouton.
            if (!run.needsAction) {
                // La consigne seule, puis ce qui rassure : elle ne se perd pas au milieu d'un paragraphe.
                if (departure !is Departure.Checked || departure.needsAction) Body("Laissez la carte et le SSD branchés.")
                Detail(
                        // Sans l'accord d'Android, aucun son ne viendra : ne pas en promettre un.
                        (if (!notified) "Revenez voir ici : les notifications sont coupées, aucun son n'annoncera la fin."
                        else (if (departure is Departure.Checking) "Un son" else "Vous pouvez verrouiller le téléphone : un son") + " annoncera la fin de la copie.") +
                        // Tant que Drive n'a pas répondu, ou si l'envoi doit attendre, rien ne dit qu'il suivra.
                        if (departure is Departure.Checking || departure?.isReady == false || ui.sendBlocked) ""
                        else if (operation?.sendWhileCopying == true) " L'envoi avance en même temps."
                        else if (operation?.send == true) " L'envoi suivra tout seul."
                        else "",
                )
                if (!notified) SecondaryAction("Autoriser les notifications") { openNotificationSettings(context) }
            }
            if (operation != null) {
                InterventionName(operation.target.intervention, operation.target.source)
            }
            RunDetails(run)
        }
    }
}

@Composable
private fun Home(ui: BackupUi, run: RunState?, running: Boolean, onReconnect: () -> Unit) {
    val context = LocalContext.current
    val supports by CopyModel.state.collectAsStateWithLifecycle()
    val pickCard = rememberCardPicker()
    val pickSsd = rememberSsdPicker()
    val presence = rememberPresence(active = !running)
    val free = ui.busy == null && !running
    val operation = ui.operation
    // Le voyant de la carte la voit parfois avant le bilan : ne pas dire « aucune carte » à côté de « Branchée ».
    val plugged = if (ui.plugged == PluggedCard.Absent && presence.card == true) PluggedCard.Unchecked else ui.plugged
    // Le bilan ou la reprise ne concernent que leur carte. Une autre a pu être branchée depuis.
    val otherCard = plugged is PluggedCard.Known && !plugged.isLast

    val empty = ui.error == EMPTY_CARD
    ScreenFrame("Sauvegarder une carte", action = { HomeActions(ui, supports, presence.toPlug, plugged, free, pickCard, pickSsd) }) {
        ScrollBody {
            if (empty) answerOf(EMPTY_CARD, Tone.WARNING).let { (answer, reason) -> Answer(answer, Tone.WARNING, reason) }
            else ui.error?.let { Notice(it, ui.errorTone) }
            if (running) Notice("Un essai technique est en cours. La sauvegarde sera possible ensuite.", Tone.INFO)
            SupportQuestion()
            if (!supports.hasCard && !supports.hasSsd && supports.error == null && supports.ssdQuestion == null && !supports.checking) {
                EmptyState(R.drawable.ic_sd_card, "Pour commencer", "Branchez la carte et le SSD, puis choisissez-les. La carte est seulement lue : rien n'y est écrit ni effacé.")
            }
            val safety = operation?.safety
            val departure = ui.departure
            CardsNotice(departure)
            if (departure?.needsAction == true && operation?.send == true && (safety == null || safety.sent < safety.toSend)) {
                DepartureNotice(departure, copying = false, onReconnect)
            }
            // D'abord la carte branchée : peut-elle être formatée ?
            val answered = showsVerdict(ui, plugged, supports.hasCard, running)
            // Un support vient d'être refusé ou mis en question : cette réponse-là passe devant, la consigne tient en une ligne.
            if (answered) CardVerdict(plugged, supports.cardName ?: presence.cardName, brief = supports.ssdQuestion != null || supports.error != null)
            // Avec un bilan à lire dessous, les supports se résument : leur état reste visible sans défiler.
            val folded = ui.interrupted != null || safety != null
            ui.interrupted?.let { Interrupted(it, run, otherCard, answered) }
            val summary: @Composable () -> Unit = {
                Supports(
                    presence, free, pickCard, pickSsd, summed = true,
                    otherSsd = (plugged as? PluggedCard.Known)?.onOtherSsd == true,
                    done = (plugged as? PluggedCard.Known)?.balance?.canFormat == true,
                )
            }
            // En grande police, cette ligne repousserait le bilan sous le bord.
            val large = LocalDensity.current.fontScale >= 1.5f && safety != null
            if (folded && !large) summary()
            if (safety != null) LastBackup(ui, plugged, operation, safety, run)
            // Arrêt avant tout début de copie : la seule explication est ici.
            else if (operation == null && run?.outcome != null) RunVerdict(run)
            // Sans ce filet, la suite semble faire partie de la dernière sauvegarde.
            if (safety != null && (!folded || large || ui.cards.isNotEmpty())) Rule()
            if (folded && large) summary()
            if (!folded) Supports(presence, free, pickCard, pickSsd, summed = false)
            KnownCards(ui.cards)
            if (run?.outcome != null) RunDetails(run)
        }
    }
}

/** Sans carte branchée, le voyant de la carte suffit, sauf si le bilan d'une autre peut prêter à confusion. */
private fun showsVerdict(ui: BackupUi, plugged: PluggedCard, hasCard: Boolean, running: Boolean): Boolean = when (plugged) {
    PluggedCard.Absent -> ui.operation?.safety != null
    // La reprise dit déjà « Ne pas formater » pour cette carte.
    is PluggedCard.Known -> ui.error != EMPTY_CARD && !(plugged.isLast && ui.interrupted != null)
    PluggedCard.Unchecked -> hasCard && !running && ui.interrupted == null && ui.error != EMPTY_CARD
    PluggedCard.SsdAbsent, is PluggedCard.Unreadable -> true
}

/** Un seul bouton plein : l'étape suivante. [toPlug] : ce qui manque, dit par le bouton lui-même. */
@Composable
private fun ColumnScope.HomeActions(
    ui: BackupUi, supports: CopyUiState, toPlug: String?, plugged: PluggedCard, free: Boolean,
    pickCard: () -> Unit, pickSsd: () -> Unit,
) {
    val context = LocalContext.current
    val ready = free && !supports.checking
    val busy = ui.busy ?: if (supports.checking) "Lecture du support..." else null
    when {
        supports.ssdQuestion != null -> SsdAnswers(free, pickSsd)
        !supports.hasCard -> MainAction("Choisir la carte", ready, busy, pickCard)
        !supports.hasSsd -> MainAction("Choisir le SSD", ready, busy, pickSsd)
        // La reprise refuserait cette carte.
        ui.interrupted != null && (plugged !is PluggedCard.Known || plugged.isLast) -> {
            MainAction(toPlug ?: "Reprendre la sauvegarde", ready && toPlug == null, busy) { BackupModel.resume(context) }
            Abandon(ready) { BackupModel.forget(context) }
        }
        // Deux copies vérifiées : plus rien à faire ici, aucun bouton ne doit laisser croire le contraire.
        plugged is PluggedCard.Known && plugged.balance.canFormat && toPlug == null && busy == null ->
            SecondaryAction("Analyser de nouveau", ready) { BackupModel.analyse(context) }
        // Le conseil est de brancher l'autre SSD : le bouton plein ne doit pas mener à tout recopier sur celui-ci.
        plugged is PluggedCard.Known && plugged.onOtherSsd && toPlug == null && busy == null -> {
            MainAction("Changer de SSD", ready, onClick = pickSsd)
            SecondaryAction("Analyser quand même", ready) { BackupModel.analyse(context) }
        }
        else -> MainAction(toPlug ?: "Analyser la carte", ready && toPlug == null, busy) { BackupModel.analyse(context) }
    }
}

/** Confirmé : un appui par erreur, avec des gants, ferait perdre la reprise. */
@Composable
private fun Abandon(enabled: Boolean, onForget: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    QuietAction("Abandonner cette sauvegarde", enabled, Modifier.fillMaxWidth()) { confirming = true }
    if (confirming) {
        ConfirmDialog(
            "Abandonner ?",
            "Vous ne pourrez plus la reprendre, mais les fichiers déjà copiés restent sur le SSD. Ne formatez pas la carte : elle n'est pas sauvegardée en entier.",
            "Abandonner", onForget, { confirming = false }, dismiss = "Garder",
        )
    }
}

@Composable
private fun Interrupted(operation: Operation, run: RunState?, otherCard: Boolean, answered: Boolean) {
    // Le moteur le dit au bilan, qui n'existe pas encore ici : même phrase.
    val advice = CardSafety(complete = false, saved = 0).advice
    if (!answered) answerOf(advice, Tone.WARNING).let { (answer, reason) -> Answer(answer, Tone.WARNING, reason) }
    // Pas de second triangle : l'alerte est déjà en tête d'écran.
    SectionTitle("Sauvegarde interrompue")
    Group {
        InterventionName(operation.target.intervention, operation.target.source)
        // La réponse en tête d'écran parle de la carte branchée, pas forcément de celle-ci.
        if (answered) MessageLines(listOf(advice))
        if (otherCard) Body("Ce n'est pas sa carte qui est branchée. Pour la reprendre, branchez la bonne.")
        val reasons = run?.message?.lines().orEmpty().filter { it.isNotBlank() && it != advice }
        if (reasons.isEmpty()) Body("Ce qui est déjà copié ne sera pas recopié.") else MessageLines(reasons)
    }
}

/** Ce qu'est devenue la dernière sauvegarde. Jamais une autorisation de formater : elle ne dit rien de la carte branchée. */
@Composable
private fun LastBackup(ui: BackupUi, card: PluggedCard, operation: Operation, safety: CardSafety, run: RunState?) {
    // Écrit à la fin de la copie : l'envoi a pu avancer depuis, et le conseil changer.
    val outdated = setOf(safety.advice, safety.copy(sent = 0, sendFailed = 0).advice, SEND_STARTS, SEND_CONTINUES)
    val lines = run?.message.orEmpty().lines().filter { it.isNotBlank() && it !in outdated && withoutFormatPermission(it) == it }
    val plugged = card as? PluggedCard.Known
    val isPlugged = plugged?.isLast == true
    val otherCard = plugged?.isLast == false
    // Vert seulement si la carte et le SSD branchés viennent de le confirmer. Sinon, c'est un souvenir.
    val copies = if (isPlugged) plugged.balance.copies else 0
    SectionTitle(if (otherCard) "Dernière sauvegarde : une autre carte" else "Dernière sauvegarde")
    Group {
        InterventionName(operation.target.intervention, operation.target.source)
        if (copies == 0) Detail("Au dernier contrôle :")
        CopyPlace(
            "SSD : ${files(safety.saved)} ${if (safety.saved > 1) "vérifiés" else "vérifié"}",
            if (safety.complete) reached(copies >= 1) else Tone.WARNING,
            // Réussite : la première phrase détaille ce nombre, ou ne fait que le répéter. Sinon, elle dit quoi faire.
            lines.firstOrNull()?.takeIf { safety.complete && NOTHING_MORE !in it },
        )
        CopyPlace(
            "Drive : ${driveText(safety, lost = operation.lost.count { it in operation.hashes })}",
            driveTone(safety).let { if (it == Tone.SUCCESS) reached(copies == 2) else it },
        )
        MessageLines(lines.drop(if (safety.complete) 1 else 0))
        // Branchée, sa réponse est déjà en tête d'écran.
        if (!isPlugged) MessageLines(listOf(awayAdvice(operation, safety, ui.cards)))
    }
}

/** Sans vert, rien ici ne peut passer pour le verdict d'une autre carte, ou d'un support qui n'est pas là. */
private fun reached(confirmed: Boolean) = if (confirmed) Tone.SUCCESS else Tone.INFO

/** Le SSD relu passe avant le souvenir du téléphone : un fichier a pu en disparaître. */
private fun awayAdvice(operation: Operation, safety: CardSafety, cards: List<CardBalance>): String =
    if (safety.copies < 2) safety.advice
    else cards.firstOrNull { it.cardId == operation.cardId }?.advice ?: "Rebranchez cette carte et le SSD avant de la formater : l'appli la contrôlera."

@Composable
private fun CopyPlace(text: String, tone: Tone, detail: String? = null) =
    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(ICON_GAP)) {
        LeadIcon(tone.icon, EsamColors.of(tone))
        Column(Modifier.weight(1f)) {
            Body(text)
            if (detail != null) Detail(detail)
        }
    }

/** Fin de la phrase du moteur quand tout vient d'être copié, sans rien d'autre à dire. */
private const val NOTHING_MORE = ", 0 déjà sauvegardé, 0 échec"

private fun driveTone(safety: CardSafety): Tone = when {
    safety.toSend > 0 && safety.sent == safety.toSend -> Tone.SUCCESS
    safety.sendFailed > 0 -> Tone.FAILURE
    else -> Tone.INFO
}

/** [lost] : fichiers de cet envoi mis depuis à la corbeille. Rien ne les renvoie tout seul. */
private fun driveText(safety: CardSafety, lost: Int): String = when {
    safety.toSend == 0 -> "rien d'envoyé avec cette sauvegarde"
    safety.sent == safety.toSend -> "${files(safety.sent)} ${if (safety.sent > 1) "vérifiés" else "vérifié"}"
    lost > 0 && safety.sent + safety.sendFailed + lost >= safety.toSend ->
        "${safety.sent} sur ${safety.toSend}, $lost ${if (lost > 1) "ne comptent plus" else "ne compte plus"}. Pour renvoyer, analysez de nouveau la carte."
    safety.sendFailed > 0 -> "${safety.sent} sur ${safety.toSend}, ${safety.sendFailed} en échec à relancer dans l'onglet Envoi"
    else -> "${files(safety.toSend)} à envoyer. Gardez le SSD branché."
}
