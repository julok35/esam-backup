/* Éléments communs aux écrans : textes, messages, boutons et lignes à choisir, 56 dp de haut au moins. */
package fr.julok.esamsauvegarde.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.metrics.unbreakable

@Composable
internal fun Ico(@DrawableRes icon: Int, description: String? = null, tint: Color = EsamColors.text, modifier: Modifier = Modifier) =
    Icon(painterResource(icon), description, modifier.size(24.dp), tint)

@Composable
internal fun SectionTitle(text: String) =
    Text(text, Modifier.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)

@Composable
internal fun Body(text: String, color: Color = EsamColors.text) =
    Text(unbreakable(text), color = color, style = MaterialTheme.typography.bodyLarge)

/** Précision utile, mais pas indispensable. */
@Composable
internal fun Detail(text: String, color: Color = EsamColors.textSecondary) =
    Text(unbreakable(text), color = color, style = MaterialTheme.typography.bodyMedium)

/** Regroupe ce qui va ensemble. Ne jamais en mettre un dans un autre. */
@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().background(EsamColors.surface, PanelShape).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

/** Problème, consigne ou résultat important, lu à voix haute par TalkBack dès son apparition. */
@Composable
internal fun Notice(text: String, tone: Tone = Tone.FAILURE) = Row(
    Modifier.fillMaxWidth().background(tone.container, PanelShape).padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Ico(tone.icon, tint = tone.color)
    Text(unbreakable(text), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
}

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
        onClick, Modifier.fillMaxWidth().heightIn(min = 64.dp), enabled = enabled && busy == null,
        // Inactif, il dit souvent quoi faire (« Branchez la carte ») : il doit rester lisible.
        colors = ButtonDefaults.buttonColors(disabledContainerColor = EsamColors.surfaceHigh, disabledContentColor = EsamColors.textSecondary),
    ) {
        if (busy != null) {
            CircularProgressIndicator(Modifier.padding(end = 12.dp).size(22.dp), color = EsamColors.text, strokeWidth = 3.dp)
        }
        Text(busy ?: text, color = if (busy != null) EsamColors.text else Color.Unspecified, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }

@Composable
internal fun SecondaryAction(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    OutlinedButton(
        onClick, modifier.fillMaxWidth().heightIn(min = 56.dp), enabled,
        // Le gris par défaut de Material ressemble à un bouton désactivé.
        colors = ButtonDefaults.outlinedButtonColors(contentColor = EsamColors.text), border = outline(enabled),
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }

internal fun outline(enabled: Boolean) = BorderStroke(1.dp, if (enabled) EsamColors.outline else EsamColors.grid)

/** Action rare ou de repli. */
@Composable
internal fun QuietAction(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    TextButton(onClick, modifier.heightIn(min = 56.dp), enabled = enabled) { Text(text, style = MaterialTheme.typography.titleMedium) }

@Composable
internal fun RadioLine(label: String, selected: Boolean, detail: String? = null, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(PanelShape).background(if (selected) EsamColors.accentContainer else EsamColors.surface)
        .selectable(selected, role = Role.RadioButton, onClick = onSelect).heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    RadioButton(selected, onClick = null)
    Column(Modifier.weight(1f)) {
        Body(label)
        if (detail != null) Detail(detail)
    }
}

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
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Checkbox(checked, onCheckedChange = null)
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    if (detail != null) Detail(detail)
}

/** Titre à toucher pour montrer ou cacher la suite. */
@Composable
internal fun FoldLine(label: String, open: Boolean, onToggle: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle).heightIn(min = 56.dp)
        .semantics { stateDescription = if (open) "Ouvert" else "Fermé" },
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    Ico(R.drawable.ic_expand_more, tint = EsamColors.textSecondary, modifier = Modifier.rotate(if (open) 180f else 0f))
}

@Composable
internal fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
    confirmButton = {
        Button({ onDismiss(); onConfirm() }, Modifier.heightIn(min = 56.dp)) { Text(confirm) }
    },
    dismissButton = { TextButton(onDismiss, Modifier.heightIn(min = 56.dp)) { Text("Annuler") } },
)

/** « 1 fichier », « 12 fichiers ». */
internal fun files(count: Int) = "$count ${if (count > 1) "fichiers" else "fichier"}"
