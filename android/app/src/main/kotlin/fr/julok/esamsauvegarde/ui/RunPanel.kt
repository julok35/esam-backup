/* Avancement et résultat d'un travail : vue complète, détail de la vitesse et rappel en bas d'écran. */
package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.batteryWarning
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.formatDuration
import fr.julok.esamsauvegarde.core.metrics.formatRate
import fr.julok.esamsauvegarde.core.metrics.formatRemaining
import fr.julok.esamsauvegarde.core.metrics.isBatteryLow
import fr.julok.esamsauvegarde.core.metrics.percentDone
import fr.julok.esamsauvegarde.core.metrics.phaseLabel
import fr.julok.esamsauvegarde.core.metrics.thermalLabel
import fr.julok.esamsauvegarde.core.metrics.unbreakable
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.run.label
import fr.julok.esamsauvegarde.run.mainPhase
import fr.julok.esamsauvegarde.run.outcomeGap
import fr.julok.esamsauvegarde.run.outcomeLabel
import fr.julok.esamsauvegarde.run.remaining
import fr.julok.esamsauvegarde.run.withoutFormatPermission

/** Pourcentage de toute l'opération, ou de l'étape quand il n'y a qu'un fichier. */
private val RunState.percent: Int?
    get() = overall?.let { percentDone(it.bytesDone, it.bytesTotal) } ?: percentDone(bytesDone, bytesTotal)

/** Ce qui compte pendant un travail : où il en est, combien de temps encore, et s'il faut agir. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RunProgress(state: RunState) = Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val percent = state.percent
    if (state.needsAction) ToDo(state.message)
    // Police agrandie : le temps restant passe à la ligne au lieu d'être coupé.
    FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.Bottom) {
        Percent(percent)
        Column(Modifier.padding(bottom = 14.dp).semantics(mergeDescendants = true) {}) {
            Detail("Temps restant")
            Text(
                state.remaining?.let(::formatRemaining) ?: if (state.needsAction) "En pause" else "Calcul en cours",
                style = MaterialTheme.typography.titleLarge.tabular(),
            )
        }
    }
    ProgressBar(percent, if (state.needsAction) EsamColors.warning else EsamColors.accent)
    val detail = state.overall?.detail
        ?: if (state.bytesTotal > 0) "${formatBytes(state.bytesDone)} sur ${formatBytes(state.bytesTotal)}" else null
    if (detail != null) Text(readable(detail), style = MaterialTheme.typography.titleMedium.tabular())
    if (!state.needsAction) {
        // Entre deux étapes, sans rien de précis à dire : rien, plutôt qu'un « En attente » qui inquiète.
        val step = if (state.phase == Phase.WAITING) state.message.ifBlank { null }
        else meta(phaseLabel(state.phase), formatRate(state.currentSpeed))
        if (step != null) Detail(step)
    }
    val device = state.samples.lastOrNull()?.device
    val battery = device?.battery
    if (battery != null && isBatteryLow(battery, device.charging)) Notice(batteryWarning(battery), Tone.WARNING)
    val heat = device?.thermalStatus
    if (heat != null && heat >= HOT) Notice("Le téléphone chauffe (${thermalLabel(heat).lowercase()}) : mettez-le à l'ombre, sans coque.", Tone.WARNING)
}

/** « La carte n'est plus branchée. Rebranchez-la... » : ce qui se passe en grand, puis le geste. */
@Composable
private fun ToDo(message: String) {
    val what = message.substringBefore(". ")
    if (what == message || what.length > LONGEST_TITLE) Notice(message, Tone.WARNING)
    else Answer(what, Tone.WARNING, message.substringAfter(". "))
}

/** Lu à bout de bras. Le signe, qui n'apprend rien, est réduit pour laisser la place au nombre. */
@Composable
internal fun Percent(value: Int?) = LimitedFont(LARGEST_PERCENT_FONT) {
    Text(
        buildAnnotatedString {
            append(value?.toString() ?: "...")
            if (value != null) withStyle(SpanStyle(fontSize = 0.5.em)) { append(" %") }
        },
        style = MaterialTheme.typography.displayLarge, maxLines = 1,
    )
}

@Composable
internal fun ProgressBar(percent: Int?, color: Color = EsamColors.accent) {
    val modifier = Modifier.fillMaxWidth().height(14.dp)
    if (percent == null) LinearProgressIndicator(modifier, color = color, trackColor = EsamColors.grid)
    // Le pourcentage est toujours écrit à côté : TalkBack ne le lit pas deux fois.
    else LinearProgressIndicator({ percent / 100f }, modifier.clearAndSetSemantics {}, color = color, trackColor = EsamColors.grid, drawStopIndicator = {})
}

/** Vitesses, température et courbe : utiles pour comprendre une lenteur, cachées sinon. */
@Composable
internal fun RunDetails(state: RunState) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    var open by rememberSaveable { mutableStateOf(false) }
    FoldLine("Vitesse et température", open) { open = !open }
    Folded(open) { Measures(state) }
}

@Composable
private fun ColumnScope.Measures(state: RunState) {
    val stats = state.phases.find { it.phase == state.kind.mainPhase }
    Figures(
        "Actuelle" to formatRate(state.currentSpeed),
        "Moyenne" to formatRate(stats?.averageSpeed),
        "Maximum" to formatRate(stats?.maxSpeed),
        "Téléphone" to thermalLabel(state.samples.lastOrNull()?.device?.thermalStatus),
    )
    SpeedChart(state.samples, showNetwork = state.kind.mainPhase == Phase.UPLOAD)
    for (phase in state.phases) {
        Detail(
            "${phaseLabel(phase.phase)} : ${formatBytes(phase.bytes)} en ${formatDuration(phase.activeMs)}, " +
                "moyenne ${formatRate(phase.averageSpeed)}, maximum ${formatRate(phase.maxSpeed)}",
        )
    }
}

/** Résultat d'un travail : le verdict d'abord, puis une phrase par ligne. */
@Composable
internal fun RunVerdict(state: RunState) {
    val outcome = state.outcome ?: return
    Group {
        Verdict(outcomeLabel(outcome, state.kind), outcome.toneFor(state.kind))
        outcomeGap(outcome)?.let { Body(it) }
        MessageLines(withoutFormatPermission(state.message).lines())
    }
}

@Composable
internal fun Verdict(text: String, tone: Tone) =
    Row(horizontalArrangement = Arrangement.spacedBy(ICON_GAP)) {
        LeadIcon(tone.icon, EsamColors.of(tone), MaterialTheme.typography.titleLarge)
        Text(unbreakable(text), Modifier.weight(1f), color = EsamColors.of(tone), style = MaterialTheme.typography.titleLarge)
    }

/** Essai technique en cours ou terminé, avec tout son détail. */
@Composable
internal fun RunPanel(state: RunState, onCancel: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Detail(meta(state.kind.label, state.title))
    if (state.outcome == null) {
        RunProgress(state)
        StopAction("Arrêter", "Le transfert en cours ne sera pas terminé.", onCancel)
    } else {
        RunVerdict(state)
    }
    RunDetails(state)
}

/** Arrêt confirmé : un appui par erreur ne doit pas couper une copie. */
@Composable
internal fun StopAction(text: String, consequence: String, onCancel: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    SecondaryAction(text) { confirming = true }
    if (confirming) {
        ConfirmDialog(
            "Arrêter ?", "$consequence Les fichiers d'origine ne sont pas touchés.",
            "Arrêter", onCancel, { confirming = false }, dismiss = "Continuer",
        )
    }
}

/** Rappel d'un travail en cours, montré dans les autres écrans. Un appui y ramène. */
@Composable
internal fun RunReminder(state: RunState, onOpen: () -> Unit) = Surface(
    color = if (state.needsAction) EsamColors.warningContainer else EsamColors.surfaceHigh,
) {
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Voir le détail", onClick = onOpen).heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ICON_GAP)) {
            if (state.needsAction) Ico(R.drawable.ic_warning, tint = EsamColors.warning)
            Text(
                if (state.needsAction) state.message else state.kind.label, Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(state.percent?.let { "$it %" }.orEmpty(), style = MaterialTheme.typography.titleMedium.tabular())
            Ico(R.drawable.ic_chevron_right, tint = EsamColors.textSecondary)
        }
        ProgressBar(state.percent, if (state.needsAction) EsamColors.warning else EsamColors.accent)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Figures(vararg figures: Pair<String, String>) {
    FlowRow(
        Modifier.fillMaxWidth(),
        maxItemsInEachRow = 2,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((label, value) in figures) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Detail(label)
                Text(value, style = MaterialTheme.typography.titleMedium.tabular())
            }
        }
    }
}

/** À partir de « chauffe modérée », Android ralentit le téléphone. */
private const val HOT = 2
/** Deux lignes de grand titre au plus. */
private const val LONGEST_TITLE = 45
private const val LARGEST_PERCENT_FONT = 1.3f
