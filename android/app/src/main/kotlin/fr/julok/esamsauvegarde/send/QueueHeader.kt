/* Avancement total de la file, fixe en haut de l'onglet Envoi, et cause des échecs. */
package fr.julok.esamsauvegarde.send

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.formatRate
import fr.julok.esamsauvegarde.core.metrics.formatRemaining
import fr.julok.esamsauvegarde.core.metrics.percentDone
import fr.julok.esamsauvegarde.core.metrics.unbreakable
import fr.julok.esamsauvegarde.core.queue.QueueTotals
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.run.timeLeft
import fr.julok.esamsauvegarde.ui.CONTENT_WIDTH
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.Ico
import fr.julok.esamsauvegarde.ui.LimitedFont
import fr.julok.esamsauvegarde.ui.Percent
import fr.julok.esamsauvegarde.ui.ProgressBar
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files
import fr.julok.esamsauvegarde.ui.icon
import fr.julok.esamsauvegarde.ui.notice
import fr.julok.esamsauvegarde.ui.of
import fr.julok.esamsauvegarde.ui.readable
import fr.julok.esamsauvegarde.ui.tabular

/**
 * [word] : état en deux mots quand rien n'avance. [compact] : pourcentage réduit, pour laisser la place à ce qui demande un geste. [held] : rien n'avance, la
 * raison est écrite juste en dessous.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QueueHeader(totals: QueueTotals, sending: RunState?, held: Boolean, word: String?, compact: Boolean) = Surface(color = EsamColors.surface, contentColor = EsamColors.text) {
    // Fixe : trop agrandi, il prendrait la place des échecs.
    LimitedFont(LARGEST_HEADER_FONT) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth().padding(horizontal = 16.dp, vertical = if (compact) 10.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val percent = percentDone(totals.bytesArrived, totals.bytes) ?: 0
                val moving = sending != null && !sending.needsAction && !held
                FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = if (compact) Alignment.CenterVertically else Alignment.Bottom) {
                    if (compact) {
                        Text(unbreakable("$percent %"), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                    } else {
                        Percent(percent)
                    }
                    if (sending != null || word != null) {
                        val left = when {
                            word != null || sending == null -> word.orEmpty()
                            else -> sending.timeLeft?.let { "Reste ${formatRemaining(it)}" } ?: "Calcul du temps restant"
                        }
                        Column(Modifier.padding(bottom = if (compact) 0.dp else 14.dp), horizontalAlignment = Alignment.End) {
                            Text(left, style = MaterialTheme.typography.titleMedium.tabular())
                            if (moving && word == null) Detail(if (sending.phase == Phase.UPLOAD) formatRate(sending.currentSpeed) else step(sending.phase))
                        }
                    }
                }
                ProgressBar(percent, if (sending?.needsAction == true) EsamColors.warning else EsamColors.accent)
                Text(readable(totals.detail), style = MaterialTheme.typography.titleSmall.tabular())
            }
            HorizontalDivider(color = EsamColors.grid)
        }
    }
}

private fun step(phase: Phase) = if (phase == Phase.HASH) "Lecture du SSD" else "Échange avec Drive"

/** Cause entière, puis ce qu'il faut faire : jamais coupées. Les fichiers viennent en dessous. */
@Composable
internal fun FailureNotice(group: FailureGroup) {
    val tone = if (group.settled) Tone.INFO else Tone.FAILURE
    Row(
        Modifier.fillMaxWidth().notice(tone).padding(16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Ico(tone.icon, tint = EsamColors.of(tone))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val count = if (group.items.size > 1) "${files(group.items.size)} : " else ""
            Text(readable(count + group.cause), color = EsamColors.text, style = MaterialTheme.typography.titleMedium)
            Text(readable(group.advice), color = EsamColors.text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private const val LARGEST_HEADER_FONT = 1.3f
