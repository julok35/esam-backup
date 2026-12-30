/* Carte, SSD et Drive vus par l'écran : leur nom, leur choix, leur présence, et la question posée au moindre doute. */
package fr.julok.esamsauvegarde.copy

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.backup.SdCard
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.backup.readableCardName
import fr.julok.esamsauvegarde.core.drive.yearFolderReminder
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.unbreakable
import fr.julok.esamsauvegarde.core.presence.Place
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.files.SupportNames
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.FlushEnd
import fr.julok.esamsauvegarde.ui.FlushStart
import fr.julok.esamsauvegarde.ui.FoldSign
import fr.julok.esamsauvegarde.ui.Folded
import fr.julok.esamsauvegarde.ui.Group
import fr.julok.esamsauvegarde.ui.ICON_GAP
import fr.julok.esamsauvegarde.ui.LINE_INSET
import fr.julok.esamsauvegarde.ui.LeadIcon
import fr.julok.esamsauvegarde.ui.LocalOpenSend
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.QuietAction
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.StatusLine
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.line
import fr.julok.esamsauvegarde.ui.meta
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Ce qui est branché en ce moment. Null : pas encore regardé. */
internal data class Presence(
    val card: Boolean? = null,
    val cardName: String? = null,
    val ssd: Boolean? = null,
    val ssdFreeBytes: Long? = null,
)

/** Ce qu'il reste à brancher parmi ce qui est déjà choisi, ou null. */
internal val Presence.toPlug: String?
    get() = when {
        card == false && ssd == false -> "Branchez la carte et le SSD"
        card == false -> "Branchez la carte"
        ssd == false -> "Branchez le SSD"
        else -> null
    }

/** Regarde toutes les 3 secondes ce qui est branché, tant que l'écran est visible et que rien ne travaille ([active]). */
@Composable
internal fun rememberPresence(active: Boolean): Presence {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val chosen by CopyModel.state.collectAsStateWithLifecycle()
    var presence by remember { mutableStateOf(Presence()) }
    // [checking] : un support qui vient d'être choisi est regardé tout de suite.
    LaunchedEffect(lifecycle, active, chosen.hasCard, chosen.hasSsd, chosen.checking) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                presence = withContext(Dispatchers.IO) {
                    try {
                        look(context, presence)
                    } catch (e: RuntimeException) {
                        if (e is CancellationException) throw e
                        // Support qui répond n'importe quoi : il compte comme absent, et l'appli reste ouverte.
                        Presence(card = false, ssd = false)
                    }
                }
                delay(PERIOD_MS)
            }
        }
    }
    return presence
}

private fun look(context: Context, before: Presence): Presence {
    val memory = CopyMemory(context)
    val chosen = memory.card
    val card = if (memory.card == null) null else BackupModel.presentCard(context, memory)?.let { SdCard(context, it) }
    val ssd = memory.ssd?.let { SsdStore(context, it) }?.takeIf { it.isReachable() }
    // Le nom d'un support se lit quand il est branché, et la carte branchée peut être une autre.
    if (memory.card != chosen || before.card != (card != null) || before.ssd != (ssd != null)) CopyModel.refresh(context)
    return Presence(
        card = card != null,
        cardName = card?.let { orNull { it.label } },
        ssd = ssd != null,
        // La place ne change pas toute seule : mesurée une fois par branchement.
        ssdFreeBytes = ssd?.let { if (before.ssd == true) before.ssdFreeBytes else orNull { it.freeBytes() } },
    )
}

/** Un support retiré entre deux lectures n'est pas une erreur ici. */
private fun <T> orNull(read: () -> T): T? = try {
    read()
} catch (_: StorageException) {
    null
}

@Composable
internal fun rememberCardPicker(): () -> Unit {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) CopyModel.pickCard(context, uri)
    }
    return { picker.launch(null) }
}

/** [onPicked] : après un choix, jamais après une annulation. À appeler là où l'écran reste, sinon la réponse d'Android se perd. */
@Composable
internal fun rememberSsdPicker(onPicked: () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            CopyModel.pickSsd(context, uri)
            onPicked()
        }
    }
    return {
        CopyModel.forgetSsdQuestion()
        picker.launch(null)
    }
}

@Composable
internal fun CardLine(presence: Presence, enabled: Boolean, onPick: () -> Unit) {
    val state by CopyModel.state.collectAsStateWithLifecycle()
    SupportLine(
        R.drawable.ic_sd_card, Place.CARD, state.cardName ?: presence.cardName, state.hasCard, presence.card,
        present = "Branchée",
        missing = "Pas branchée", none = "Rien ne sera écrit dessus.",
        enabled = enabled && !state.checking, onPick = onPick,
    )
}

/** [titled] : faux sous un titre de rubrique qui dit déjà « Disque dur ». */
@Composable
internal fun SsdLine(presence: Presence, enabled: Boolean, titled: Boolean = true, onPick: () -> Unit) {
    val state by CopyModel.state.collectAsStateWithLifecycle()
    SupportLine(
        R.drawable.ic_storage, Place.SSD, state.ssdName, state.hasSsd, presence.ssd,
        present = meta("Branché", presence.ssdFreeBytes?.let { "${formatBytes(it)} libres" }),
        missing = "Pas branché", none = "Aucun fichier existant ne sera modifié.",
        enabled = enabled && !state.checking, titled = titled, onPick = onPick,
    )
}

/** Les trois supports. [summed] : en une ligne, qui s'ouvre, quand l'écran a déjà un bilan à montrer.
 *  [otherSsd] : le SSD branché n'a pas la sauvegarde de cette carte. [done] : deux copies, rien à dire de plus sur Drive. */
@Composable
internal fun Supports(presence: Presence, enabled: Boolean, onPickCard: () -> Unit, onPickSsd: () -> Unit, summed: Boolean, otherSsd: Boolean = false, done: Boolean = false) {
    val context = LocalContext.current
    val state by CopyModel.state.collectAsStateWithLifecycle()
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    val lines: @Composable () -> Unit = {
        Group(gap = 16.dp) {
            CardLine(presence, enabled, onPickCard)
            SsdLine(presence, enabled, onPick = onPickSsd)
            DriveLine()
        }
    }
    // Un choix à faire ne se cache pas.
    val toDo = !state.hasCard || !state.hasSsd || drive.folder?.let { yearFolderReminder(it.name, LocalDate.now().year) } != null
    if (!summed || toDo) return lines()
    Row(
        Modifier.line().clickable(role = Role.Button, onClickLabel = if (open) "Fermer" else "Voir ou changer les supports") { open = !open }
            .heightIn(min = 56.dp).padding(horizontal = LINE_INSET, vertical = 12.dp).semantics { stateDescription = if (open) "Ouvert" else "Fermé" },
        horizontalArrangement = Arrangement.spacedBy(ICON_GAP),
    ) {
        val missing = presence.card == false || presence.ssd == false || otherSsd
        LeadIcon(if (missing) R.drawable.ic_warning else R.drawable.ic_storage, if (missing) EsamColors.warning else EsamColors.accent, MaterialTheme.typography.titleMedium)
        Column(Modifier.weight(1f)) {
            SupportName(
                when {
                    presence.card == null || presence.ssd == null -> "Carte et SSD : recherche..."
                    presence.card && presence.ssd && otherSsd -> "Carte branchée, autre SSD"
                    presence.card && presence.ssd -> "Carte et SSD branchés"
                    presence.ssd -> "Carte pas branchée"
                    presence.card -> "SSD pas branché"
                    else -> "Carte et SSD pas branchés"
                },
            )
            Detail(
                meta(
                    presence.ssdFreeBytes?.takeIf { presence.ssd == true }?.let { "${formatBytes(it)} libres" },
                    drive.folder?.let { "Drive : « ${it.name} »" } ?: "Drive pas connecté".takeIf { !done },
                ),
            )
        }
        FoldSign(open)
    }
    Folded(open) { lines() }
}

/** Rappel du cloud. Il se connecte dans l'onglet Envoi ou dans les réglages. */
@Composable
internal fun DriveLine() {
    val context = LocalContext.current
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val folder = drive.folder
    val openSend = LocalOpenSend.current.takeIf { folder == null }
    SupportRow(R.drawable.ic_cloud_upload, folder != null, button = openSend?.let { open -> { QuietAction("Se connecter", onClick = open) } }) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            SupportName(Place.DRIVE.label)
            // Pas connecté : le bouton « Se connecter » le dit.
            Detail(unbreakable(meta("« ${SupportNames.fallback(Place.DRIVE)} »", folder?.let { "Dossier « ${it.name} »" })), EsamColors.text)
            // En janvier, tant que le dossier de la nouvelle année n'a pas été choisi.
            folder?.let { yearFolderReminder(it.name, LocalDate.now().year) }?.let {
                StatusLine("$it Changez-le dans les réglages, en haut à droite.", Tone.WARNING, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Icône, texte, et le bouton au bout de la ligne : la même forme pour les trois supports. [icon] null : pas d'icône. */
@Composable
private fun SupportRow(icon: Int?, lit: Boolean, button: (@Composable () -> Unit)?, text: @Composable () -> Unit) {
    // Police agrandie : à côté, le bouton ne laisserait au nom que la moitié d'un mot.
    val below = LocalDensity.current.fontScale > 1.3f
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), horizontalArrangement = Arrangement.spacedBy(ICON_GAP)) {
        Row(Modifier.weight(1f).align(Alignment.CenterVertically), horizontalArrangement = Arrangement.spacedBy(ICON_GAP)) {
            if (icon != null) LeadIcon(icon, if (lit) EsamColors.accent else EsamColors.textSecondary, MaterialTheme.typography.titleMedium)
            Column(Modifier.weight(1f)) {
                text()
                if (below && button != null) Box(FlushStart) { button() }
            }
        }
        if (!below && button != null) Box(FlushEnd) { button() }
    }
}

/** Ce que c'est, en titre : le nom donné au support et son état se lisent dessous. */
@Composable
private fun SupportName(text: String) = Text(unbreakable(text), color = EsamColors.text, style = MaterialTheme.typography.titleMedium)

/** Refus du dernier choix, ou question quand rien ne prouve que le support est bien le SSD. Réponses : [SsdAnswers]. */
@Composable
internal fun SupportQuestion() {
    val state by CopyModel.state.collectAsStateWithLifecycle()
    state.error?.let { Notice(it) }
    state.ssdQuestion?.let { (question) -> Notice(question, Tone.WARNING) }
}

/** Les deux réponses à la question sur le SSD, à la place de l'action de l'écran : rien d'autre ne peut avancer. */
@Composable
internal fun SsdAnswers(enabled: Boolean, onPickSsd: () -> Unit) {
    val context = LocalContext.current
    val state by CopyModel.state.collectAsStateWithLifecycle()
    val (_, tree) = state.ssdQuestion ?: return
    val free = enabled && !state.checking
    // En avant, le choix sans risque : un appui par habitude ne doit pas faire écrire sur une carte.
    MainAction("Choisir un autre support", free, onClick = onPickSsd)
    SecondaryAction("C'est le SSD, écrire dessus", free) { CopyModel.pickSsd(context, tree, confirmed = true) }
}

@Composable
private fun SupportLine(
    icon: Int, place: Place, name: String?, chosen: Boolean, plugged: Boolean?,
    present: String, missing: String, none: String,
    enabled: Boolean, titled: Boolean = true, onPick: () -> Unit,
) {
    val verb = if (chosen) "Changer" else "Choisir"
    val button: @Composable () -> Unit = {
        // Lu seul, « Changer » ne dirait pas quoi.
        QuietAction(verb, enabled, Modifier.semantics { contentDescription = "$verb : ${SupportNames.fallback(place)}" }, onPick)
    }
    SupportRow(icon.takeIf { titled }, chosen && plugged == true, button) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            if (titled) SupportName(place.label)
            val shown = (name.takeIf { chosen } ?: SupportNames.fallback(place)).takeIf { !titled || SupportNames.addsToLabel(place, it) }?.let {
                if (chosen && name != null) readableCardName(it).replaceFirstChar { first -> first.uppercase() } else it
            }
            when {
                // Nom et état sur une ligne ; un support à rebrancher ou à choisir garde la sienne.
                chosen && plugged == true -> Detail(unbreakable(meta(shown, present)), EsamColors.text)
                else -> {
                    if (shown != null) Detail(unbreakable(shown), EsamColors.text)
                    if (!chosen) Detail(none)
                    else if (plugged == null) Detail("Recherche...")
                    else StatusLine(missing, Tone.WARNING, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

private const val PERIOD_MS = 3_000L
