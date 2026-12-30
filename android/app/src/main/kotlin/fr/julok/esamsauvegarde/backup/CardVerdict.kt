/* La carte branchée peut-elle être formatée ? Puis le nombre de copies de chaque carte connue. */
package fr.julok.esamsauvegarde.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import fr.julok.esamsauvegarde.core.backup.CardBalance
import fr.julok.esamsauvegarde.core.backup.CardState
import fr.julok.esamsauvegarde.ui.Answer
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.FoldLine
import fr.julok.esamsauvegarde.ui.Folded
import fr.julok.esamsauvegarde.ui.MessageLines
import fr.julok.esamsauvegarde.ui.Panel
import fr.julok.esamsauvegarde.ui.StatusLine
import fr.julok.esamsauvegarde.ui.Tone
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

/**
 * La phrase du moteur, mot pour mot, en deux morceaux : la réponse en grand, la raison dessous. La phrase de réussite
 * les donne dans l'autre sens : seul un bilan qui autorise à formater ([Tone.SUCCESS]) la retourne.
 */
internal fun answerOf(advice: String, tone: Tone): Pair<String, String> {
    val before = advice.substringBefore(" : ").removeSuffix(".")
    val after = advice.substringAfter(" : ", "").replaceFirstChar { it.uppercase() }
    return if (tone == Tone.SUCCESS && after.isNotEmpty()) after.removeSuffix(".") to "$before." else before to after
}

/** Réponse à la seule question qui compte : cette carte peut-elle être formatée ? [cardName] : nom du support, pour une carte jamais vue. */
@Composable
internal fun CardVerdict(plugged: PluggedCard, cardName: String? = null, brief: Boolean = false) {
    val tone = plugged.tone
    val (answer, reason) = answerOf(plugged.advice, tone)
    if (brief && tone != Tone.SUCCESS) return StatusLine(listOfNotNull(answer.trimEnd('.'), reason).joinToString(". "), tone, style = MaterialTheme.typography.titleMedium)
    // Le nom du support est lu à part et peut dater de la carte d'avant : jamais à côté d'une autorisation.
    val name = (plugged as? PluggedCard.Known)?.let { it.balance.label ?: if (tone == Tone.SUCCESS) null else cardName?.let(::readableCardName) }
    Answer(
        answer, tone,
        // L'appli n'interroge pas Drive de nouveau : ne pas laisser croire que cette copie vient d'être relue.
        if (tone == Tone.SUCCESS) "$reason La copie dans Drive a été vérifiée au moment de l'envoi." else reason,
        name?.let { "Carte branchée : $it" }, reading = plugged == PluggedCard.Unchecked,
    )
}

/** « 5678-EF00 » est un numéro donné par Android à une carte sans nom : il ne dit rien à personne, mais distingue deux cartes. */
internal fun readableCardName(name: String): String = if (VOLUME_NUMBER.matches(name)) "sans nom ($name)" else "« $name »"

private val VOLUME_NUMBER = Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")

/** Replié : le titre dit déjà combien de cartes ne doivent pas être formatées. */
@Composable
internal fun KnownCards(cards: List<CardBalance>) {
    if (cards.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    val atRisk = cards.count { it.copies < 2 }
    FoldLine("Cartes connues : ${cards.size}" + if (atRisk > 0) ", dont $atRisk à ne pas formater" else "", open) { open = !open }
    Folded(open) {
        Panel {
            cards.forEachIndexed { i, card ->
                if (i > 0) HorizontalDivider(color = EsamColors.grid)
                KnownCard(card)
            }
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
    MessageLines(listOf(card.advice.removePrefix("Deux copies vérifiées, SSD et Drive. ")))
}

private fun cardDate(iso: String?): String? = try {
    iso?.let { Instant.parse(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) }
} catch (_: DateTimeParseException) {
    null
}

private const val PERIOD_MS = 3_000L
