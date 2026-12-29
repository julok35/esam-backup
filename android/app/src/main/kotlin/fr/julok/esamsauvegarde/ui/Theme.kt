package fr.julok.esamsauvegarde.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.run.RunOutcome

/** Thème sombre unique, à fort contraste. Le vert n'y figure que pour une réussite prouvée. */
object EsamColors {
    val background = Color(0xFF000000)
    val surface = Color(0xFF101418)
    val outline = Color(0xFF474747)
    val grid = Color(0xFF303030)
    val text = Color(0xFFEFEFEF)
    val textSecondary = Color(0xFFB4B4B4)
    val accent = Color(0xFF8CC4FF)

    val success = Color(0xFF53C556)
    val warning = Color(0xFFFFA94D)
    val failure = Color(0xFFFF7B7B)

    /** Voyant « pas présent » : plus franc que [failure], réservé aux textes. */
    val absent = Color(0xFFFF4D4D)
}

/** Couleurs de la courbe : distinctes entre elles pour un daltonien, sans vert ni rouge. */
val Phase.color: Color
    get() = when (this) {
        Phase.COPY -> Color(0xFF3987E5)
        Phase.VERIFY -> Color(0xFFD55181)
        Phase.HASH -> Color(0xFFC98500)
        Phase.UPLOAD -> Color(0xFF9085E9)
        Phase.WAITING -> Color(0xFF9C9C9C)
    }

fun outcomeColor(outcome: RunOutcome?): Color = when (outcome) {
    RunOutcome.VERIFIED -> EsamColors.success
    RunOutcome.MATCH_UNPROVEN, RunOutcome.SENT_UNVERIFIED, RunOutcome.PARTIAL, RunOutcome.INTERRUPTED ->
        EsamColors.warning
    RunOutcome.FAILED -> EsamColors.failure
    RunOutcome.CANCELLED, null -> EsamColors.text
}

/** Plus c'est chaud, plus c'est clair : une seule teinte, doublée du texte de l'état. */
fun thermalColor(status: Int?): Color = when (status) {
    null -> EsamColors.surface
    0 -> Color(0xFF383838)
    1 -> Color(0xFF7A3B1D)
    2 -> Color(0xFFB5531F)
    3 -> Color(0xFFE76624)
    else -> Color(0xFFFFB48F)
}

@Composable
fun EsamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = EsamColors.accent,
            onPrimary = Color(0xFF00213D),
            background = EsamColors.background,
            onBackground = EsamColors.text,
            surface = EsamColors.background,
            onSurface = EsamColors.text,
            surfaceVariant = EsamColors.surface,
            onSurfaceVariant = EsamColors.textSecondary,
            surfaceContainerHigh = Color(0xFF20262C),
            outline = EsamColors.outline,
            error = EsamColors.failure,
        ),
        content = content,
    )
}
