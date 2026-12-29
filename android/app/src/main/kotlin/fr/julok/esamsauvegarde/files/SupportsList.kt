// Les trois supports, chacun avec son rôle et le nom de celui que l'utilisateur a choisi.
package fr.julok.esamsauvegarde.files

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.core.presence.Place
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.ui.EsamColors

private val Shape = RoundedCornerShape(12.dp)

/** Nom de chaque support choisi. Absent : pas encore choisi. */
@Composable
internal fun supportNames(): Map<Place, String> {
    val context = LocalContext.current
    val supports by CopyModel.state.collectAsStateWithLifecycle()
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    return buildMap {
        if (supports.hasCard) put(Place.CARD, supports.cardName ?: SupportNames.fallback(Place.CARD))
        if (supports.hasSsd) put(Place.SSD, supports.ssdName ?: SupportNames.fallback(Place.SSD))
        if (drive.folder != null) put(Place.DRIVE, SupportNames.fallback(Place.DRIVE))
    }
}

private fun notChosen(place: Place): String = when (place) {
    Place.CARD -> "Carte pas encore choisie"
    Place.SSD -> "SSD pas encore choisi"
    Place.DRIVE -> "Pas encore connecté"
}

/** Rappel des trois supports, sans rien à toucher : « Stockage temporaire », « SSD Julien ». */
@Composable
internal fun SupportsReminder() {
    val names = supportNames()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (place in Place.entries) SupportText(place, names[place], Modifier.semantics(mergeDescendants = true) {})
    }
}

/** Choix du support à regarder. [note] : précision sous le nom, par exemple « Non lu ». */
@Composable
internal fun SupportsChoice(selected: Place, note: (Place) -> String?, onSelect: (Place) -> Unit) {
    val names = supportNames()
    Column(Modifier.selectableGroup().clip(Shape).background(EsamColors.surface).border(1.dp, EsamColors.outline, Shape)) {
        for (place in Place.entries) {
            val chosen = place == selected
            if (place.ordinal > 0) HorizontalDivider(color = EsamColors.outline)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .background(if (chosen) EsamColors.accent.copy(alpha = 0.16f) else Color.Transparent)
                    .selectable(chosen, role = Role.RadioButton) { onSelect(place) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(chosen, onClick = null)
                SupportText(place, names[place], Modifier.weight(1f).padding(start = 16.dp), names[place]?.let { note(place) })
            }
        }
    }
}

@Composable
private fun SupportText(place: Place, name: String?, modifier: Modifier, note: String? = null) = Column(modifier) {
    Text(if (note == null) place.role else "${place.role} - $note", color = EsamColors.textSecondary, style = MaterialTheme.typography.bodyMedium)
    Text(
        name?.let { "« $it »" } ?: notChosen(place),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = if (name == null) FontWeight.Normal else FontWeight.SemiBold,
    )
}
