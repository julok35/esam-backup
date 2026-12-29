/* Onglet Carte : ce qui est branché, la sauvegarde en cours, puis le bilan de la dernière. */
package fr.julok.esamsauvegarde.backup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.copy.CardLine
import fr.julok.esamsauvegarde.copy.CopyEssay
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.CopyUiState
import fr.julok.esamsauvegarde.copy.DriveLine
import fr.julok.esamsauvegarde.copy.SsdLine
import fr.julok.esamsauvegarde.copy.SupportQuestion
import fr.julok.esamsauvegarde.copy.rememberCardPicker
import fr.julok.esamsauvegarde.copy.rememberPresence
import fr.julok.esamsauvegarde.copy.rememberSsdPicker
import fr.julok.esamsauvegarde.copy.toPlug
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.ConfirmDialog
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.Ico
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.MessageLines
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.Panel
import fr.julok.esamsauvegarde.ui.QuietAction
import fr.julok.esamsauvegarde.ui.RunDetails
import fr.julok.esamsauvegarde.ui.RunProgress
import fr.julok.esamsauvegarde.ui.RunVerdict
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.StopAction
import fr.julok.esamsauvegarde.ui.Title
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.Verdict
import fr.julok.esamsauvegarde.ui.files
import fr.julok.esamsauvegarde.ui.icon
import fr.julok.esamsauvegarde.ui.notice
import fr.julok.esamsauvegarde.ui.of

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
    val mine = runs.copy?.takeIf { it.kind == RunKind.BACKUP }
    BackHandler(enabled = prepared != null) { BackupModel.leave() }
    when {
        mine != null && mine.outcome == null -> InProgress(mine, ui.operation)
        prepared != null -> PreparedScreen(ui, prepared, free = ui.busy == null && !running)
        else -> Home(ui, mine, running)
    }
}

@Composable
private fun InProgress(run: RunState, operation: Operation?) {
    val context = LocalContext.current
    ScreenFrame(
        "Sauvegarde de la carte",
        action = {
            StopAction("Arrêter la sauvegarde", "Ce qui est déjà copié est gardé, et vous pourrez reprendre.") { CopyEssay.cancel(context) }
        },
    ) {
        ScrollBody {
            RunProgress(run)
            if (operation != null) {
                Panel {
                    Body(operation.target.intervention)
                    Detail(operation.target.source)
                }
            }
            if (!run.needsAction) {
                Detail(
                    "Laissez la carte et le SSD branchés. Vous pouvez verrouiller le téléphone : un son annoncera la fin de la copie." +
                        if (operation?.sendWhileCopying == true) " L'envoi avance en même temps."
                        else if (operation?.send == true) " L'envoi suivra tout seul."
                        else "",
                )
            }
            RunDetails(run)
        }
    }
}

@Composable
private fun Home(ui: BackupUi, run: RunState?, running: Boolean) {
    val context = LocalContext.current
    val supports by CopyModel.state.collectAsStateWithLifecycle()
    val pickCard = rememberCardPicker()
    val pickSsd = rememberSsdPicker()
    val presence = rememberPresence(active = !running)
    val free = ui.busy == null && !running
    val operation = ui.operation
    val interrupted = operation != null && operation.safety == null

    ScreenFrame("Sauvegarder une carte", action = { HomeActions(ui, supports, presence.toPlug, interrupted, free, pickCard, pickSsd) }) {
        ScrollBody {
            ui.error?.let { Notice(it) }
            if (running) Notice("Un essai technique est en cours. La sauvegarde sera possible ensuite.", Tone.INFO)
            SupportQuestion(free, pickSsd)
            // D'abord ce qu'il est advenu de la carte : c'est la question que l'on se pose en rouvrant l'appli.
            val safety = operation?.safety
            if (interrupted) Interrupted(operation, run)
            if (safety != null) Finished(operation, safety, run)
            // Arrêt avant tout début de copie : la seule explication est ici.
            else if (operation == null && run?.outcome != null) RunVerdict(run)
            Panel {
                CardLine(presence, free, pickCard)
                HorizontalDivider(color = EsamColors.grid)
                SsdLine(presence, free, pickSsd)
                HorizontalDivider(color = EsamColors.grid)
                DriveLine()
            }
            if (run?.outcome != null) RunDetails(run)
        }
    }
}

/** Un seul bouton plein : l'étape suivante. [toPlug] : ce qui manque, dit par le bouton lui-même. */
@Composable
private fun ColumnScope.HomeActions(
    ui: BackupUi, supports: CopyUiState, toPlug: String?, interrupted: Boolean, free: Boolean,
    pickCard: () -> Unit, pickSsd: () -> Unit,
) {
    val context = LocalContext.current
    val ready = free && !supports.checking
    val busy = ui.busy ?: if (supports.checking) "Lecture du support..." else null
    when {
        // La question sur le SSD a déjà ses deux boutons.
        supports.ssdQuestion != null -> Detail("Répondez d'abord à la question sur le SSD.")
        !supports.hasCard -> MainAction("Choisir la carte", ready, busy, pickCard)
        !supports.hasSsd -> MainAction("Choisir le SSD", ready, busy, pickSsd)
        interrupted -> {
            MainAction(toPlug ?: "Reprendre la sauvegarde", ready && toPlug == null, busy) { BackupModel.resume(context) }
            Abandon(ready) { BackupModel.forget(context) }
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
            "Vous ne pourrez plus la reprendre. Les fichiers déjà copiés restent sur le SSD. La carte n'est pas sauvegardée en entier : ne la formatez pas.",
            "Abandonner", onForget, { confirming = false }, dismiss = "Garder",
        )
    }
}

@Composable
private fun Interrupted(operation: Operation, run: RunState?) = Panel {
    Verdict("Sauvegarde interrompue", Tone.WARNING)
    Body(operation.target.intervention)
    Detail(operation.target.source)
    val reasons = run?.message?.lines().orEmpty().filter { it.isNotBlank() }
    if (reasons.isEmpty()) Body("Ce qui est déjà copié ne sera pas recopié.") else MessageLines(reasons)
    // Le moteur le dit au bilan, qui n'existe pas encore ici : même phrase.
    val advice = CardSafety(complete = false, saved = 0).advice
    if (advice !in reasons) MessageLines(listOf(advice))
}

/** Bilan de la carte : peut-elle être formatée, puis où sont ses fichiers. La réponse d'abord, visible sans défiler. */
@Composable
private fun Finished(operation: Operation, safety: CardSafety, run: RunState?) {
    // Écrit à la fin de la copie : l'envoi a pu avancer depuis, et le conseil changer.
    val outdated = setOf(safety.advice, safety.copy(sent = 0, sendFailed = 0).advice, SEND_STARTS, SEND_CONTINUES)
    val lines = run?.message?.lines().orEmpty().filter { it.isNotBlank() && it !in outdated }
    SafetyAnswer(safety)
    Panel {
        Column {
            Detail("Dernière carte")
            Text(operation.target.intervention, color = EsamColors.text, style = MaterialTheme.typography.titleMedium)
            Detail(operation.target.source)
        }
        HorizontalDivider(color = EsamColors.grid)
        CopyPlace(
            "SSD : ${files(safety.saved)} ${if (safety.saved > 1) "vérifiés" else "vérifié"}",
            if (safety.complete) Tone.SUCCESS else Tone.WARNING,
            // Réussite : la première phrase ne fait que détailler ce nombre. Sinon, elle dit quoi faire.
            lines.firstOrNull()?.takeIf { safety.complete },
        )
        CopyPlace("Drive : ${driveText(safety)}", driveTone(safety))
        MessageLines(lines.drop(if (safety.complete) 1 else 0))
    }
}

/** Le conseil du moteur, mot pour mot : ce qui précède les deux points en grand, la raison dessous. */
@Composable
private fun SafetyAnswer(safety: CardSafety) {
    val tone = if (safety.copies == 2) Tone.SUCCESS else Tone.WARNING
    val answer = safety.advice.substringBefore(" : ")
    val reason = safety.advice.substringAfter(" : ", "")
    Row(
        Modifier.fillMaxWidth().notice(tone).padding(16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Ico(tone.icon, tint = EsamColors.of(tone), modifier = Modifier.size(36.dp))
        Column(Modifier.weight(1f)) {
            Title(answer, MaterialTheme.typography.headlineMedium)
            if (reason.isNotEmpty()) Body(reason.replaceFirstChar { it.uppercase() })
        }
    }
}

@Composable
private fun CopyPlace(text: String, tone: Tone, detail: String? = null) =
    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Ico(tone.icon, tint = EsamColors.of(tone))
        Column(Modifier.weight(1f)) {
            Body(text)
            if (detail != null) Detail(detail)
        }
    }

private fun driveTone(safety: CardSafety): Tone = when {
    safety.toSend > 0 && safety.sent == safety.toSend -> Tone.SUCCESS
    safety.sendFailed > 0 -> Tone.FAILURE
    else -> Tone.INFO
}

private fun driveText(safety: CardSafety): String = when {
    safety.toSend == 0 -> "rien d'envoyé avec cette sauvegarde"
    safety.sent == safety.toSend -> "${files(safety.sent)} ${if (safety.sent > 1) "vérifiés" else "vérifié"}"
    safety.sendFailed > 0 -> "${safety.sent} sur ${safety.toSend}, ${safety.sendFailed} en échec à relancer dans l'onglet Envoi"
    else -> "${files(safety.toSend)} à envoyer. Gardez le SSD branché."
}
