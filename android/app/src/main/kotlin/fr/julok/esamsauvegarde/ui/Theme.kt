/* Couleurs, tailles de texte et formes communes à tous les écrans. */
package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.run.RunOutcome

/** Thème sombre unique, à fort contraste. Le vert n'y figure que pour une réussite prouvée. */
object EsamColors {
    val background = Color(0xFF000000)
    val surface = Color(0xFF181D22)
    val surfaceHigh = Color(0xFF262D34)
    /** Contour des boutons et des champs : visible en plein jour. */
    val outline = Color(0xFF87909A)
    val grid = Color(0xFF363C42)
    val text = Color(0xFFF4F6F8)
    val textSecondary = Color(0xFFC3CAD1)
    val accent = Color(0xFF8CC4FF)
    val onAccent = Color(0xFF00213D)
    val accentContainer = Color(0xFF123A5C)

    val success = Color(0xFF6ADB6D)
    val successContainer = Color(0xFF0E3312)
    val warning = Color(0xFFFFB35C)
    val warningContainer = Color(0xFF3D2700)
    val failure = Color(0xFFFF8F8F)
    val failureContainer = Color(0xFF45161A)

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

/** Ton d'un message : couleur du texte et du fond. */
enum class Tone(val color: Color, val container: Color) {
    INFO(EsamColors.text, EsamColors.surfaceHigh),
    SUCCESS(EsamColors.success, EsamColors.successContainer),
    WARNING(EsamColors.warning, EsamColors.warningContainer),
    FAILURE(EsamColors.failure, EsamColors.failureContainer),
}

val RunOutcome.tone: Tone
    get() = when (this) {
        RunOutcome.VERIFIED -> Tone.SUCCESS
        RunOutcome.MATCH_UNPROVEN, RunOutcome.SENT_UNVERIFIED, RunOutcome.PARTIAL, RunOutcome.INTERRUPTED -> Tone.WARNING
        RunOutcome.FAILED -> Tone.FAILURE
        RunOutcome.CANCELLED -> Tone.INFO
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

val PanelShape = RoundedCornerShape(16.dp)

/** Chiffres de même largeur : un pourcentage qui avance ne fait pas bouger le reste de la ligne. */
fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

/** Un cran au-dessus des tailles de Material : lu à bout de bras, dehors, avec des gants. */
private val typography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontSize = 72.sp, lineHeight = 76.sp, fontWeight = FontWeight.SemiBold).tabular(),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(fontSize = 18.sp, lineHeight = 25.sp, letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
        labelLarge = labelLarge.copy(fontSize = 16.sp, lineHeight = 22.sp),
        labelMedium = labelMedium.copy(fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = 0.sp),
    )
}

@Composable
fun EsamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = EsamColors.accent,
            onPrimary = EsamColors.onAccent,
            secondary = EsamColors.accent,
            onSecondary = EsamColors.onAccent,
            secondaryContainer = EsamColors.accentContainer,
            onSecondaryContainer = EsamColors.text,
            background = EsamColors.background,
            onBackground = EsamColors.text,
            surface = EsamColors.background,
            onSurface = EsamColors.text,
            surfaceVariant = EsamColors.surface,
            onSurfaceVariant = EsamColors.textSecondary,
            surfaceContainer = EsamColors.surface,
            surfaceContainerHigh = EsamColors.surfaceHigh,
            surfaceContainerHighest = EsamColors.surfaceHigh,
            outline = EsamColors.outline,
            outlineVariant = EsamColors.grid,
            error = EsamColors.failure,
        ),
        typography = typography,
        content = content,
    )
}
