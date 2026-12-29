package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * Éléments communs aux écrans : cibles de 56 dp au moins, fort contraste.
 */

@Composable
internal fun ScreenTitle(text: String) =
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)

@Composable
internal fun Body(text: String, color: Color = EsamColors.text) =
    Text(text, color = color, style = MaterialTheme.typography.bodyLarge)

/** Problème ou consigne importante, lu à voix haute par TalkBack dès son apparition. */
@Composable
internal fun Alert(text: String, color: Color = EsamColors.failure) = Text(
    text,
    Modifier.fillMaxWidth().background(EsamColors.surface).padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
    color = color, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge,
)

@Composable
internal fun MainAction(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 64.dp), enabled = enabled) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }

@Composable
internal fun SecondaryAction(text: String, enabled: Boolean = true, onClick: () -> Unit) = SecondaryAction(text, enabled, Modifier, onClick)

@Composable
internal fun SecondaryAction(text: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }

@Composable
internal fun RadioLine(label: String, selected: Boolean, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, onClick = null)
    Text(label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
}

@Composable
internal fun CheckLine(label: String, detail: String?, checked: Boolean, onChange: () -> Unit, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked, role = Role.Checkbox, onValueChange = { onChange() }),
    verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(checked, onCheckedChange = null)
    Text(label, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyLarge)
    if (detail != null) Text(detail, color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = {
        Button({ onDismiss(); onConfirm() }, Modifier.heightIn(min = 56.dp)) { Text(confirm) }
    },
    dismissButton = { TextButton(onDismiss, Modifier.heightIn(min = 56.dp)) { Text("Annuler") } },
)

/** « 1 fichier », « 12 fichiers ». */
internal fun files(count: Int) = "$count ${if (count > 1) "fichiers" else "fichier"}"
