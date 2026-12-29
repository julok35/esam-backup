/* La carte branchée peut-elle être formatée ? Puis le nombre de copies de chaque carte connue. */
package fr.julok.esamsauvegarde.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import fr.julok.esamsauvegarde.core.backup.CardBalance
import fr.julok.esamsauvegarde.core.backup.CardState
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.FoldLine
import fr.julok.esamsauvegarde.ui.Ico
import fr.julok.esamsauvegarde.ui.Panel
import fr.julok.esamsauvegarde.ui.StatusLine
import fr.julok.esamsauvegarde.ui.Title
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.icon
import fr.julok.esamsauvegarde.ui.notice
import fr.julok.esamsauvegarde.ui.of
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlinx.coroutines.delay

/** Tient à jour le bilan de la carte branchée, écran visible seulement. */
@Composable
internal fun WatchPluggedCard() {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                // La carte a pu repartir dans l'appareil pendant que l'écran était caché.
                BackupModel.watchCard(context, fresh = true)
                while (true) {
                    delay(PERIOD_MS)
                    BackupModel.watchCard(context)
                }
            } finally {
                BackupModel.stopWatching()
            }
        }
    }
}

/** Seul un bilan calculé carte branchée, et qui l'autorise, est vert. */
internal val PluggedCard.tone: Tone
    get() = when (this) {
        PluggedCard.Absent -> Tone.INFO
        is PluggedCard.Known -> if (balance.canFormat) Tone.SUCCESS else if (balance.state == CardState.EMPTY) Tone.INFO else Tone.WARNING
        PluggedCard.Unchecked, PluggedCard.SsdAbsent, is PluggedCard.Unreadable -> Tone.WARNING
    }

/** La phrase du moteur, mot pour mot : ce qui précède les deux points en grand, la raison dessous. */
@Composable
internal fun CardVerdict(plugged: PluggedCard) {
    val tone = plugged.tone
    val answer = plugged.advice.substringBefore(" : ")
    val reason = plugged.advice.substringAfter(" : ", "")
    val label = (plugged as? PluggedCard.Known)?.balance?.label
    Row(
        Modifier.fillMaxWidth().notice(tone).padding(16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Ico(tone.icon, tint = EsamColors.of(tone), modifier = Modifier.size(36.dp))
        Column(Modifier.weight(1f)) {
            Title(answer, MaterialTheme.typography.headlineMedium)
            if (reason.isNotEmpty()) Body(reason.replaceFirstChar { it.uppercase() })
            if (label != null) Detail("Carte branchée : $label", EsamColors.text)
        }
    }
}

/** Replié : le titre dit déjà combien de cartes ne doivent pas être formatées. */
@Composable
internal fun KnownCards(cards: List<CardBalance>) {
    if (cards.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    val atRisk = cards.count { it.copies < 2 }
    FoldLine("Cartes connues : ${cards.size}" + if (atRisk > 0) ", dont $atRisk à ne pas formater" else "", open) { open = !open }
    if (!open) return
    Panel {
        cards.forEachIndexed { i, card ->
            if (i > 0) HorizontalDivider(color = EsamColors.grid)
            KnownCard(card)
        }
    }
}

@Composable
private fun KnownCard(card: CardBalance) = Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) {
    Text(card.label ?: "Carte sans nom", color = EsamColors.text, style = MaterialTheme.typography.titleMedium)
    cardDate(card.lastImportAt)?.let { Detail("Sauvegardée le $it") }
    val copies = when (card.copies) {
        2 -> "Deux copies vérifiées"
        1 -> "Une copie vérifiée"
        else -> "Sauvegarde incomplète"
    }
    StatusLine(copies, if (card.copies == 2) Tone.SUCCESS else Tone.WARNING)
    // La phrase du moteur, sans répéter la ligne du dessus.
    Detail(card.advice.removePrefix("Deux copies vérifiées, SSD et Drive. "))
}

private fun cardDate(iso: String?): String? = try {
    iso?.let { Instant.parse(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) }
} catch (_: DateTimeParseException) {
    null
}

private const val PERIOD_MS = 3_000L
