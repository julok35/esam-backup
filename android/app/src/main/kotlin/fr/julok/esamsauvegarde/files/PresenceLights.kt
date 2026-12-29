// Les trois voyants SD, SSD et Cloud d'un fichier, et leur légende.
package fr.julok.esamsauvegarde.files

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
        Signal.ABSENT -> Sign.CROSS
        Signal.TRANSFERRING -> Sign.UP
        Signal.CHECKING -> Sign.MAGNIFIER
        Signal.UNPROVEN, Signal.DIFFERENT -> Sign.ALERT
        Signal.UNKNOWN -> Sign.QUESTION
    }

private val Signal.meaning: String
    get() = when (this) {
        Signal.CONFORM -> "présent et conforme"
        Signal.ABSENT -> "pas présent"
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
            // Un support non lu ne donne aucun résultat : voyant creux, plus discret que les autres.
            if (signal == Signal.UNKNOWN) {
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
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (place in Place.entries) {
            val signal = presences.getValue(place).signal
            Row(
                Modifier.clearAndSetSemantics { contentDescription = "${place.label} : ${signal.meaning}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Light(signal, phase)
                Text(place.label, Modifier.padding(start = 4.dp), color = EsamColors.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

@Composable
internal fun Legend() {
    val phase = blinkPhase(moving = true)
    // Téléphone couché ou police agrandie : la légende dépasse la hauteur de l'écran.
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (signal in Signal.entries) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Light(signal, phase)
                Text(signal.meaning.replaceFirstChar { it.uppercase() }, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
