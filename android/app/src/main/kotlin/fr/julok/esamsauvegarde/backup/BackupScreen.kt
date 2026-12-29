/* Onglet Carte : ce qui est branché, la sauvegarde en cours, puis le bilan de la dernière. */
package fr.julok.esamsauvegarde.backup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.Panel
import fr.julok.esamsauvegarde.ui.QuietAction
import fr.julok.esamsauvegarde.ui.RunDetails
import fr.julok.esamsauvegarde.ui.RunProgress
import fr.julok.esamsauvegarde.ui.RunVerdict
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.StopAction
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.Verdict
import fr.julok.esamsauvegarde.ui.files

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
                    if (operation?.sendWhileCopying == true) "Vous pouvez verrouiller le téléphone. Un son annoncera la fin de la copie. L'envoi avance en même temps."
                    else if (operation?.send == true) "Vous pouvez verrouiller le téléphone. Un son annoncera la fin de la copie, puis l'envoi suivra tout seul."
                    else "Vous pouvez verrouiller le téléphone. Un son annoncera la fin de la copie.",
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
            if (interrupted) Interrupted(operation, run)
            Panel {
                CardLine(presence, free, pickCard)
                HorizontalDivider(color = EsamColors.grid)
                SsdLine(presence, free, pickSsd)
                HorizontalDivider(color = EsamColors.grid)
                DriveLine()
            }
            val safety = operation?.safety
            if (safety != null) Finished(operation, safety, run)
            // Arrêt avant tout début de copie : la seule explication est ici.
            else if (operation == null && run?.outcome != null) RunVerdict(run)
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
            QuietAction("Abandonner cette sauvegarde", ready, Modifier.fillMaxWidth()) { BackupModel.forget(context) }
        }
        else -> MainAction(toPlug ?: "Analyser la carte", ready && toPlug == null, busy) { BackupModel.analyse(context) }
    }
}

@Composable
private fun Interrupted(operation: Operation, run: RunState?) = Panel {
    Verdict("Sauvegarde interrompue", Tone.WARNING)
    Body(operation.target.intervention)
    Detail(operation.target.source)
    val reasons = run?.message?.lines().orEmpty().filter { it.isNotBlank() }
    if (reasons.isEmpty()) Body("Ce qui est déjà copié ne sera pas recopié.") else reasons.forEach { Body(it) }
}

/** Bilan de la carte : où sont les fichiers, et si elle peut être formatée. */
@Composable
private fun Finished(operation: Operation, safety: CardSafety, run: RunState?) {
    // Écrit à la fin de la copie : l'envoi a pu avancer depuis, et le conseil changer.
    val outdated = setOf(safety.advice, safety.copy(sent = 0, sendFailed = 0).advice, SEND_STARTS, SEND_CONTINUES)
    val lines = run?.message?.lines().orEmpty().filter { it.isNotBlank() && it !in outdated }
    Panel {
        Verdict(
            if (safety.complete) "Dernière carte : sauvegardée" else "Dernière carte : incomplète",
            if (safety.complete) Tone.SUCCESS else Tone.WARNING,
        )
        Body(operation.target.intervention)
        Detail(operation.target.source)
        HorizontalDivider(color = EsamColors.grid)
        Body("SSD : ${files(safety.saved)} ${if (safety.saved > 1) "vérifiés" else "vérifié"}")
        // Réussite : la première phrase ne fait que détailler ce nombre. Sinon, elle dit quoi faire.
        if (safety.complete) lines.firstOrNull()?.let { Detail(it) }
        Body("Drive : ${driveText(safety)}")
        lines.drop(if (safety.complete) 1 else 0).forEach { Body(it) }
    }
    Notice(safety.advice, if (safety.copies == 2) Tone.SUCCESS else Tone.WARNING)
}

private fun driveText(safety: CardSafety): String = when {
    safety.toSend == 0 -> "rien d'envoyé avec cette sauvegarde"
    safety.sent == safety.toSend -> "${files(safety.sent)} ${if (safety.sent > 1) "vérifiés" else "vérifié"}"
    safety.sendFailed > 0 -> "${safety.sent} sur ${safety.toSend}, ${safety.sendFailed} en échec à relancer dans l'onglet Envoi"
    else -> "${files(safety.toSend)} à envoyer. Gardez le SSD branché."
}
