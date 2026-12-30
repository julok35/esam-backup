// Carte, disque dur et cloud, chacun avec le nom de celui que l'utilisateur a choisi.
package fr.julok.esamsauvegarde.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.core.metrics.unbreakable
import fr.julok.esamsauvegarde.core.presence.Place
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.PanelShape
import fr.julok.esamsauvegarde.ui.panel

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
    Place.CARD -> "Pas encore choisie"
    Place.SSD -> "SSD pas encore choisi"
    Place.DRIVE -> "Pas encore connecté"
}

/** Choix du support à regarder. [note] : précision sous le nom, par exemple « Non lu ». */
@Composable
internal fun SupportsChoice(selected: Place, note: (Place) -> String?, onSelect: (Place) -> Unit) {
    val names = supportNames()
    Column(Modifier.selectableGroup().clip(PanelShape).panel()) {
        for (place in Place.entries) {
            val chosen = place == selected
            if (place.ordinal > 0) HorizontalDivider(color = EsamColors.grid)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .background(if (chosen) EsamColors.selected else Color.Transparent)
                    .selectable(chosen, role = Role.RadioButton) { onSelect(place) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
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
    Text(place.label, style = MaterialTheme.typography.titleMedium)
    if (name == null) Detail(notChosen(place))
    else if (SupportNames.addsToLabel(place, name)) Detail(if (name == SupportNames.fallback(Place.SSD)) name else unbreakable("« $name »"), EsamColors.text)
    if (note != null) Detail(note)
}
