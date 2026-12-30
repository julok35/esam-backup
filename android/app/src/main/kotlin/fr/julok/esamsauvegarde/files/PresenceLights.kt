// Les trois voyants d'un fichier : carte, disque dur et cloud, et leur légende.
package fr.julok.esamsauvegarde.files

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.core.presence.BLINK_MS
import fr.julok.esamsauvegarde.core.presence.Place
import fr.julok.esamsauvegarde.core.presence.Presence
import fr.julok.esamsauvegarde.core.presence.Signal
import fr.julok.esamsauvegarde.core.presence.Tint
import fr.julok.esamsauvegarde.core.presence.lamp
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.EsamPalette
import fr.julok.esamsauvegarde.ui.ICON_GAP
import fr.julok.esamsauvegarde.ui.line

private fun EsamPalette.of(tint: Tint): Color = when (tint) {
    Tint.GREEN -> success
    Tint.RED -> absent
    Tint.ORANGE -> warning
    Tint.GREY -> textSecondary
}

/** Doublé d'un signe : la couleur seule ne suffit pas à tout le monde, ni en plein soleil. */
private val Signal.sign: Sign
    get() = when (this) {
        Signal.CONFORM -> Sign.CHECK
        Signal.NOT_YET -> Sign.DOTS
        Signal.ABSENT -> Sign.CROSS
        Signal.TRANSFERRING -> Sign.UP
        Signal.CHECKING -> Sign.MAGNIFIER
        Signal.UNPROVEN, Signal.DIFFERENT -> Sign.ALERT
        Signal.UNKNOWN -> Sign.QUESTION
    }

private val Signal.meaning: String
    get() = when (this) {
        Signal.CONFORM -> "présent et conforme"
        Signal.NOT_YET -> "pas encore copié"
        Signal.ABSENT -> "absent alors qu'il devrait y être"
        Signal.TRANSFERRING -> "copie ou envoi en cours"
        Signal.CHECKING -> "contrôle de conformité en cours"
        Signal.UNPROVEN -> "présent, conformité jamais contrôlée"
        Signal.DIFFERENT -> "présent mais différent de l'original"
        Signal.UNKNOWN -> "support non lu"
    }

/** Avancement du clignotement, commun à tout l'écran pour que les voyants battent ensemble. */
@Composable
internal fun blinkPhase(moving: Boolean): State<Float> =
    if (moving) {
        rememberInfiniteTransition(label = "voyants").animateFloat(
            0f, 1f, infiniteRepeatable(tween(BLINK_MS, easing = LinearEasing)), label = "phase",
        )
    } else {
        remember { mutableFloatStateOf(1f) }
    }

@Composable
private fun Light(signal: Signal, phase: State<Float>) {
    val palette = EsamColors
    Spacer(
        Modifier.size(24.dp).drawBehind {
            val lamp = lamp(signal, phase.value)
            val color = palette.of(lamp.tint)
            // Le contour reste : un voyant qui clignote ne disparaît jamais tout à fait.
            val line = 2.dp.toPx()
            drawCircle(color, radius = (size.minDimension - line) / 2, style = Stroke(line))
            // Ni résultat ni copie : voyant creux, qui ne peut pas passer pour une coche verte.
            if (signal == Signal.UNKNOWN || signal == Signal.NOT_YET) {
                signal.sign.draw(this, color)
            } else {
                drawCircle(color.copy(alpha = lamp.strength))
                // Fond éteint : le signe prend la couleur du contour, sinon il ne s'y verrait pas.
                signal.sign.draw(this, if (lamp.strength < 0.5f) color else palette.onLamp)
            }
        },
    )
}

@Composable
internal fun PresenceLights(presences: Map<Place, Presence>, phase: State<Float>, modifier: Modifier = Modifier) =
    // Police agrandie : un voyant passe à la ligne en entier, son nom n'est jamais coupé.
    FlowRow(modifier, Arrangement.spacedBy(12.dp), Arrangement.spacedBy(8.dp)) {
        for (place in Place.entries) {
            val signal = presences.getValue(place).signal
            Row(
                Modifier.clearAndSetSemantics { contentDescription = "${place.label} : ${signal.meaning}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Light(signal, phase)
                Text(place.shortLabel, Modifier.padding(start = 4.dp), color = EsamColors.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

@Composable
internal fun Legend() {
    val phase = blinkPhase(moving = true)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (signal in Signal.entries) {
            Row {
                Light(signal, phase)
                Text(signal.meaning.replaceFirstChar { it.uppercase() }, Modifier.padding(start = ICON_GAP), color = EsamColors.text, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
