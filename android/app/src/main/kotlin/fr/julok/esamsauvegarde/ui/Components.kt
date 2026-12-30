/* Éléments communs aux écrans : textes, messages, boutons et lignes à choisir, 56 dp de haut au moins. */
package fr.julok.esamsauvegarde.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.metrics.unbreakable
import java.util.Locale

/** Grandit avec la police du téléphone, un peu moins qu'elle : le mot à côté garde la place. */
@Composable
internal fun Ico(@DrawableRes icon: Int, description: String? = null, tint: Color = EsamColors.text, modifier: Modifier = Modifier, size: Dp = 24.dp) =
    Icon(painterResource(icon), description, modifier.size(size * LocalDensity.current.fontScale.coerceIn(1f, LARGEST_ICON)), tint)

/** Icône posée devant un texte, au milieu de sa première ligne quelle que soit la taille de la police. */
@Composable
internal fun LeadIcon(@DrawableRes icon: Int, tint: Color, style: TextStyle = MaterialTheme.typography.bodyLarge, size: Dp = 24.dp) = Box(
    Modifier.heightIn(min = with(LocalDensity.current) { style.lineHeight.toDp() }), contentAlignment = Alignment.Center,
) { Ico(icon, tint = tint, size = size) }

internal const val LARGEST_ICON = 1.6f

/** Entre une icône et son texte, partout. */
internal val ICON_GAP = 8.dp

/** Tous les boutons d'un groupe ont la même hauteur : le fond et le contour disent lequel compte le plus. */
internal val BUTTON_HEIGHT = 60.dp

@Composable
internal fun SectionTitle(text: String) =
    Title(text, MaterialTheme.typography.headlineSmall, Modifier.padding(top = 12.dp))

/** Titre en capitales à l'écran, comme dans les autres applis ESAM. TalkBack garde le texte d'origine : il épellerait des capitales. */
@Composable
internal fun Title(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = EsamColors.text) = Text(
    unbreakable(text).uppercase(Locale.FRENCH),
    modifier.clearAndSetSemantics {
        heading()
        this.text = AnnotatedString(text)
    },
    color = color, style = style,
)

@Composable
internal fun Body(text: String, color: Color = EsamColors.text) =
    Text(readable(text), color = color, style = MaterialTheme.typography.bodyLarge)

/** Précision utile, mais pas indispensable. */
@Composable
internal fun Detail(text: String, color: Color = EsamColors.textSecondary) =
    Text(readable(text), color = color, style = MaterialTheme.typography.bodyMedium)

/** Fond d'un groupe, cerné d'un trait : en plein soleil, la différence de fond ne se voit pas. */
@Composable
internal fun Modifier.panel(selected: Boolean = false): Modifier = this
    .background(if (selected) EsamColors.selected else EsamColors.surface, PanelShape)
    .border(if (selected) 2.dp else 1.dp, if (selected) EsamColors.accent else EsamColors.grid, PanelShape)

/** Regroupe ce qui va ensemble. Ne jamais en mettre un dans un autre. */
@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().panel().padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

/** Retrait du texte dans le fond d'une ligne choisie ou touchée. La ligne déborde d'autant : son texte reste sur la verticale de l'écran. */
internal val LINE_INSET = 12.dp

/** Déborde de [LINE_INSET] de chaque côté, dans la marge de l'écran. */
private fun Modifier.bleed(): Modifier = layout { measurable, constraints ->
    val inset = LINE_INSET.roundToPx()
    val width = constraints.maxWidth + 2 * inset
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-inset, 0) }
}

/** Une ligne qui se touche ou se choisit. Sans boîte au repos : l'espace ou un [Rule] la sépare des autres. */
@Composable
internal fun Modifier.line(selected: Boolean = false): Modifier = this.bleed().clip(PanelShape)
    .then(if (selected) Modifier.background(EsamColors.selected) else Modifier)

/** Filet entre deux lignes d'une même liste. */
@Composable
internal fun Rule() = HorizontalDivider(color = EsamColors.grid)

/** Ce qui va ensemble dans une page : l'espace suffit, sans cadre. */
@Composable
internal fun Group(gap: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(gap), content = content)

/** Précisions courtes, sur une ligne : « 08:12 · 270 Mo ». */
internal fun meta(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")

/** Consigne ou information. Seul un problème est lu dès son apparition par TalkBack, comme [Answer] : plusieurs blocs ne parlent pas à la suite. */
@Composable
internal fun Notice(text: String, tone: Tone = Tone.FAILURE) = Row(
    Modifier.fillMaxWidth().notice(tone).padding(16.dp).semantics(mergeDescendants = true) { if (tone == Tone.FAILURE) liveRegion = LiveRegionMode.Polite },
    horizontalArrangement = Arrangement.spacedBy(ICON_GAP),
) {
    LeadIcon(tone.icon, EsamColors.of(tone))
    Text(unbreakable(text), Modifier.weight(1f), color = EsamColors.text, style = MaterialTheme.typography.bodyLarge)
}

/** La réponse que Julok vient chercher : quelques mots en grand, la raison dessous. Une seule par écran. [reading] : elle peut encore changer. */
@Composable
internal fun Answer(title: String, tone: Tone, reason: String? = null, note: String? = null, reading: Boolean = false) = Row(
    Modifier.fillMaxWidth().notice(tone).padding(16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    horizontalArrangement = Arrangement.spacedBy(ICON_GAP),
) {
    LeadIcon(tone.icon, EsamColors.of(tone), MaterialTheme.typography.headlineMedium, size = 36.dp)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Title(title, MaterialTheme.typography.headlineMedium)
        if (!reason.isNullOrEmpty()) {
            if (reading) Row(horizontalArrangement = Arrangement.spacedBy(ICON_GAP), verticalAlignment = Alignment.CenterVertically) {
                Spinner()
                Body(reason)
            } else Body(reason)
        }
        if (note != null) Detail(note, EsamColors.text)
    }
}

@Composable
internal fun Modifier.notice(tone: Tone): Modifier = this
    .background(EsamColors.containerOf(tone), PanelShape)
    // Le trait est gardé pour ce qui engage les données : en plein soleil, le fond teinté seul s'efface.
    .then(if (tone == Tone.INFO) Modifier else Modifier.border(2.dp, EsamColors.of(tone), PanelShape))

/** Une ligne d'état : le signe et le mot vont toujours avec la couleur. */
@Composable
internal fun StatusLine(text: String, tone: Tone, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyLarge) =
    Row(modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(ICON_GAP)) {
        LeadIcon(tone.icon, EsamColors.of(tone), style)
        Text(unbreakable(text), Modifier.weight(1f), color = EsamColors.of(tone), style = style)
    }

/** Message du moteur, une phrase par ligne. « Ne pas formater » ne doit jamais se perdre au milieu du texte. */
@Composable
internal fun MessageLines(lines: List<String>) = lines.filter { it.isNotBlank() }.forEach { line ->
    if (line.startsWith(DO_NOT_FORMAT) || KEEP_ALL_CARDS in line) StatusLine(line, Tone.WARNING, style = MaterialTheme.typography.titleMedium) else Body(line)
}

private const val DO_NOT_FORMAT = "Ne pas formater"

/** Consigne du moteur quand les fiches des cartes ne se lisent plus. */
internal const val KEEP_ALL_CARDS = "Gardez toutes les cartes"

internal val Tone.icon: Int
    get() = when (this) {
        Tone.INFO -> R.drawable.ic_info
        Tone.SUCCESS -> R.drawable.ic_check_circle
        Tone.WARNING -> R.drawable.ic_warning
        Tone.FAILURE -> R.drawable.ic_error
    }

/** Le bouton de l'écran. [busy] : ce que l'appli est en train de faire, à la place du texte. */
@Composable
internal fun MainAction(text: String, enabled: Boolean = true, busy: String? = null, onClick: () -> Unit) =
    Button(
        onClick, Modifier.fillMaxWidth().heightIn(min = BUTTON_HEIGHT), enabled = enabled && busy == null, shape = ButtonShape,
        // Inactif, il dit souvent quoi faire (« Branchez la carte ») : il doit rester lisible.
        colors = ButtonDefaults.buttonColors(EsamColors.primary, EsamColors.onPrimary, EsamColors.surfaceHigh, EsamColors.text),
        border = BorderStroke(2.dp, if (enabled && busy == null) EsamColors.onPrimary else EsamColors.grid),
        contentPadding = BUTTON_PADDING,
    ) {
        if (busy != null) {
            Spinner()
            Spacer(Modifier.width(ICON_GAP))
        }
        Text(busy ?: text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }

@Composable
internal fun SecondaryAction(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    OutlinedButton(
        onClick, modifier.fillMaxWidth().heightIn(min = BUTTON_HEIGHT), enabled, shape = ButtonShape, contentPadding = BUTTON_PADDING,
        // Le gris par défaut de Material ressemble à un bouton désactivé.
        colors = ButtonDefaults.outlinedButtonColors(contentColor = EsamColors.text, disabledContentColor = EsamColors.textSecondary), border = outline(enabled),
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }

@Composable
internal fun outline(enabled: Boolean) = BorderStroke(2.dp, if (enabled) EsamColors.outline else EsamColors.grid)

private val BUTTON_PADDING = PaddingValues(horizontal = 16.dp, vertical = 10.dp)

/** Action rare ou de repli. */
@Composable
internal fun QuietAction(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    TextButton(onClick, modifier.heightIn(min = BUTTON_HEIGHT), enabled = enabled, shape = ButtonShape, contentPadding = PaddingValues(horizontal = QUIET_PADDING)) {
        // Calé à gauche, il le reste sur deux lignes, en police agrandie.
        Text(text, style = MaterialTheme.typography.titleMedium, textAlign = if (modifier == FlushStart) TextAlign.Start else TextAlign.Center)
    }

private val QUIET_PADDING = 12.dp

/** Pour une [QuietAction] seule sur sa ligne : son texte, et non son fond invisible, s'aligne sur le reste de l'écran. */
internal val FlushStart = Modifier.offset(x = -QUIET_PADDING)

/** Même chose au bout d'une ligne : le texte finit au bord droit, sous les autres. */
internal val FlushEnd = Modifier.offset(x = QUIET_PADDING)

/** Attente dont la durée est inconnue. Le texte à côté dit toujours ce qui se passe. */
@Composable
internal fun Spinner() = CircularProgressIndicator(Modifier.size(22.dp), color = EsamColors.text, strokeWidth = 3.dp)

/** Support ou dossier en cours de lecture : ce que l'appli fait, à la place d'une liste qui semblerait vide. */
@Composable
internal fun Loading(text: String) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ICON_GAP),
) {
    Spinner()
    Body(text)
}

/** Rien à montrer : ce qu'on trouvera ici, et comment l'obtenir. Le geste est le bouton fixe en bas. */
@Composable
internal fun EmptyState(@DrawableRes icon: Int, title: String, text: String?) = Column(
    Modifier.fillMaxWidth().padding(vertical = 16.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Ico(icon, tint = EsamColors.accent, size = 40.dp)
    Text(unbreakable(title), Modifier.padding(top = 4.dp), color = EsamColors.text, style = MaterialTheme.typography.titleLarge)
    if (text != null) Body(text)
}

/** Une ligne qui s'ouvre, dossier ou fichier : la même partout, cernée d'un trait pour qu'on voie où finit chacune. */
@Composable
internal fun Modifier.rowPanel(selected: Boolean = false): Modifier = this.fillMaxWidth().clip(PanelShape).panel(selected)

/** Dossier à ouvrir, ou à créer. */
@Composable
internal fun FolderRow(name: String, @DrawableRes icon: Int = R.drawable.ic_folder, enabled: Boolean = true, onOpen: () -> Unit) = Row(
    Modifier.line().clickable(enabled, onClickLabel = "Ouvrir", role = Role.Button, onClick = onOpen).heightIn(min = 60.dp).padding(horizontal = LINE_INSET, vertical = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(ICON_GAP),
) {
    LeadIcon(icon, EsamColors.accent, MaterialTheme.typography.titleMedium)
    Text(name, Modifier.weight(1f), color = EsamColors.text, style = MaterialTheme.typography.titleMedium)
    Ico(R.drawable.ic_chevron_right, tint = EsamColors.textSecondary)
}

/** Une intervention et son appareil : toujours les deux ensemble, dans le même ordre. */
@Composable
internal fun InterventionName(intervention: String, source: String) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    Text(intervention, color = EsamColors.text, style = MaterialTheme.typography.titleMedium)
    Detail(source)
}

@Composable
internal fun RadioLine(label: String, selected: Boolean, detail: String? = null, onSelect: () -> Unit) = Row(
    Modifier.line(selected).selectable(selected, role = Role.RadioButton, onClick = onSelect).heightIn(min = 56.dp).padding(horizontal = LINE_INSET, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioText(selected) {
        Body(label)
        if (detail != null) Detail(detail)
    }
}

/** Le rond au milieu de la première ligne, même quand le texte en prend trois. */
@Composable
internal fun RadioText(selected: Boolean, text: @Composable ColumnScope.() -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(ICON_GAP)) {
    Box(Modifier.heightIn(min = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }), contentAlignment = Alignment.Center) {
        RadioButton(selected, onClick = null)
    }
    Column(Modifier.weight(1f), content = text)
}

/** Choix court. Choisi, il porte une coche en plus de la couleur. */
@Composable
internal fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) = FilterChip(
    selected, onClick, { Text(label, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleSmall) },
    Modifier.heightIn(min = 56.dp),
    leadingIcon = if (selected) { { Ico(R.drawable.ic_check, tint = EsamColors.accent) } } else null,
    shape = ButtonShape,
    colors = FilterChipDefaults.filterChipColors(
        containerColor = EsamColors.surface, labelColor = EsamColors.text, selectedContainerColor = EsamColors.selected, selectedLabelColor = EsamColors.text,
    ),
    border = BorderStroke(2.dp, if (selected) EsamColors.accent else EsamColors.outline),
)

@Composable
internal fun SwitchLine(label: String, detail: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, onValueChange = onChange).heightIn(min = 64.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Column(Modifier.weight(1f)) {
        Body(label)
        if (detail != null) Detail(detail)
    }
    Switch(checked, onCheckedChange = null, enabled = enabled)
}

@Composable
internal fun CheckLine(label: String, detail: String?, checked: Boolean, onChange: () -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = { onChange() }).heightIn(min = 56.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(ICON_GAP),
) {
    Checkbox(checked, onCheckedChange = null)
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    if (detail != null) Detail(detail)
}

/** Titre à toucher pour montrer ou cacher la suite. */
@Composable
internal fun FoldLine(label: String, open: Boolean, onToggle: () -> Unit) = Row(
    Modifier.line().clickable(role = Role.Button, onClick = onToggle).heightIn(min = 56.dp).padding(horizontal = LINE_INSET, vertical = 12.dp)
        .semantics { stateDescription = if (open) "Ouvert" else "Fermé" },
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    FoldSign(open)
}

/** Le chevron tourne avec la liste qui s'ouvre. Android coupe ce mouvement si l'utilisateur a retiré les animations. */
@Composable
internal fun FoldSign(open: Boolean) {
    val angle by animateFloatAsState(if (open) 180f else 0f, tween(FOLD_MS), label = "chevron")
    Ico(R.drawable.ic_expand_more, tint = EsamColors.textSecondary, modifier = Modifier.rotate(angle))
}

/** Ce que [FoldLine] montre ou cache : la suite de l'écran se déplace au lieu de sauter. */
@Composable
internal fun Folded(open: Boolean, content: @Composable ColumnScope.() -> Unit) = AnimatedVisibility(
    open, enter = expandVertically(tween(FOLD_MS)) + fadeIn(tween(FOLD_MS)), exit = shrinkVertically(tween(FOLD_MS)) + fadeOut(tween(FOLD_MS / 2)),
) { Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }

private const val FOLD_MS = 200

/** Avant un geste sans retour. Le bouton plein ne fait rien perdre : un appui trop rapide, avec des gants, tombe dessus. */
@Composable
internal fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, dismiss: String) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Title(title, MaterialTheme.typography.headlineSmall) },
    text = { Body(text) },
    // Même largeur et même hauteur : côte à côte, ou l'un sur l'autre quand la police agrandie couperait les mots.
    confirmButton = {
        val keep: @Composable (Modifier) -> Unit = {
            Button(
                onDismiss, it.heightIn(min = BUTTON_HEIGHT), shape = ButtonShape, contentPadding = BUTTON_PADDING,
                colors = ButtonDefaults.buttonColors(EsamColors.primary, EsamColors.onPrimary), border = BorderStroke(2.dp, EsamColors.onPrimary),
            ) { Text(dismiss, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
        }
        val go: @Composable (Modifier) -> Unit = { SecondaryAction(confirm, modifier = it) { onDismiss(); onConfirm() } }
        if (LocalDensity.current.fontScale > 1.3f) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            keep(Modifier.fillMaxWidth())
            go(Modifier)
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            go(Modifier.weight(1f))
            keep(Modifier.weight(1f))
        }
    },
)

/** « 1 fichier », « 12 fichiers », « 10 000 fichiers ». */
internal fun files(count: Int) = "${number(count)} ${if (count > 1) "fichiers" else "fichier"}"

/** Milliers séparés par une espace, qui ne se coupe pas en fin de ligne. */
internal fun number(count: Int): String = String.format(Locale.ROOT, "%,d", count).replace(',', '\u00A0')

/** Texte du moteur mis en forme pour l'écran, sans changer un mot : « 10 000 fichiers », et jamais « 0 » séparé de « échec ». */
internal fun readable(text: String): String = unbreakable(text).replace(FAILURES, "$1\u00A0$2").replace(LARGE_COUNT) {
    it.value.toIntOrNull()?.let(::number) ?: it.value
}

private val FAILURES = Regex("(\\d) (échecs?)\\b")

/** Un nombre de fichiers, et rien d'autre : ni une année, ni un numéro dans un nom. */
private val LARGE_COUNT = Regex("(?<![\\w,.-])\\d{4,}(?= fichiers\\b)|(?<=fichiers? sur )\\d{4,}\\b")
