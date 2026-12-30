/* Charte ESAM portée par Material 3 : couleurs, polices, tailles de texte et formes communes à tous les écrans. */
package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome

/** Couleurs de la charte ESAM, les mêmes dans toutes les applis de l'équipe, de jour comme de nuit. */
object EsamBrand {
    val black = Color(0xFF111111)
    val glacier = Color(0xFFAFC8E8)
    val yellow = Color(0xFFFFD400)
}

/**
 * Rôles de couleur d'un thème. Le vert ne sert qu'à une réussite prouvée, l'orange à ce qui demande une action.
 * Contrastes mesurés dans DESIGN.md : 4,5 au moins pour un texte, 3 au moins pour un contour ou un signe.
 */
@Immutable
data class EsamPalette(
    val dark: Boolean,
    /** Bandeau du haut. De nuit, le même bleu assombri : en glacier, ce serait la plus grande surface claire de l'écran. */
    val band: Color,
    val onBand: Color,
    /** Trait sous le bandeau. */
    val bandLine: Color,
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val field: Color,
    /** Contour des boutons et des champs : visible en plein jour. */
    val outline: Color,
    /** Séparation discrète. Ne porte aucun sens à elle seule. */
    val grid: Color,
    val text: Color,
    val textSecondary: Color,
    /** Fond du bouton principal et de l'onglet ouvert, et ce qui s'écrit dessus. */
    val primary: Color,
    val onPrimary: Color,
    /** Ce qui se touche ou avance, posé sur un fond du thème. */
    val accent: Color,
    val onAccent: Color,
    /** Fond de ce qui est choisi. */
    val selected: Color,
    /** Contour du champ en cours de saisie. */
    val focus: Color,
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val failure: Color,
    val failureContainer: Color,
    /** Voyant « pas présent » : plus franc que [failure], réservé aux textes. */
    val absent: Color,
    /** Signe dessiné dans un voyant plein. */
    val onLamp: Color,
    val copy: Color,
    val verify: Color,
    val hash: Color,
    val upload: Color,
    val waiting: Color,
)

private val Night = EsamPalette(
    dark = true,
    band = Color(0xFF24384F), onBand = Color(0xFFF2F4F7), bandLine = EsamBrand.glacier,
    background = Color(0xFF111111), surface = Color(0xFF1B1E23), surfaceHigh = Color(0xFF222831), field = Color(0xFF15181C),
    outline = Color(0xFF8792A1), grid = Color(0xFF3A414B),
    text = Color(0xFFF2F4F7), textSecondary = Color(0xFFB4BDCA),
    primary = EsamBrand.glacier, onPrimary = EsamBrand.black,
    accent = EsamBrand.glacier, onAccent = EsamBrand.black, selected = Color(0xFF24384F), focus = EsamBrand.yellow,
    success = Color(0xFF6FD08C), successContainer = Color(0xFF12301D),
    warning = Color(0xFFFFB35C), warningContainer = Color(0xFF3A2A10),
    failure = Color(0xFFFF8A80), failureContainer = Color(0xFF401B1B),
    absent = Color(0xFFFF5A50), onLamp = EsamBrand.black,
    copy = Color(0xFF3987E5), verify = Color(0xFFD55181), hash = Color(0xFFC98500), upload = Color(0xFF9085E9), waiting = Color(0xFF9C9C9C),
)

private val Day = EsamPalette(
    dark = false,
    band = EsamBrand.glacier, onBand = EsamBrand.black, bandLine = EsamBrand.black,
    background = Color(0xFFF5F7FA), surface = Color.White, surfaceHigh = Color(0xFFEEF3FA), field = Color.White,
    outline = Color(0xFF59636F), grid = Color(0xFFC9D1DC),
    text = EsamBrand.black, textSecondary = Color(0xFF444C58),
    // Le bleu glacier ne se lit pas sur du blanc : même teinte, assombrie.
    primary = EsamBrand.glacier, onPrimary = EsamBrand.black, accent = Color(0xFF1D4F86), onAccent = Color.White, selected = Color(0xFFDCE8F7), focus = EsamBrand.black,
    success = Color(0xFF1F7A3D), successContainer = Color(0xFFE2F3E7),
    warning = Color(0xFF8A4B00), warningContainer = Color(0xFFFFEFD9),
    failure = Color(0xFFB3261E), failureContainer = Color(0xFFFDE9E7),
    absent = Color(0xFFD32A1F), onLamp = Color.White,
    copy = Color(0xFF1F6FCB), verify = Color(0xFFC0356A), hash = Color(0xFF9A6400), upload = Color(0xFF6A55D0), waiting = Color(0xFF6B6B6B),
)

private val LocalPalette = staticCompositionLocalOf { Night }

/** Palette du thème en cours. */
val EsamColors: EsamPalette
    @Composable @ReadOnlyComposable get() = LocalPalette.current

/** Couleurs de la courbe : distinctes entre elles pour un daltonien, sans vert ni rouge. */
fun EsamPalette.of(phase: Phase): Color = when (phase) {
    Phase.COPY -> copy
    Phase.VERIFY -> verify
    Phase.HASH -> hash
    Phase.UPLOAD -> upload
    Phase.WAITING -> waiting
}

/** Ton d'un message : couleur du signe et du fond. */
enum class Tone { INFO, SUCCESS, WARNING, FAILURE }

fun EsamPalette.of(tone: Tone): Color = when (tone) {
    Tone.INFO -> text
    Tone.SUCCESS -> success
    Tone.WARNING -> warning
    Tone.FAILURE -> failure
}

fun EsamPalette.containerOf(tone: Tone): Color = when (tone) {
    Tone.INFO -> surfaceHigh
    Tone.SUCCESS -> successContainer
    Tone.WARNING -> warningContainer
    Tone.FAILURE -> failureContainer
}

val RunOutcome.tone: Tone
    get() = when (this) {
        RunOutcome.VERIFIED -> Tone.SUCCESS
        RunOutcome.MATCH_UNPROVEN, RunOutcome.SENT_UNVERIFIED, RunOutcome.PARTIAL, RunOutcome.INTERRUPTED -> Tone.WARNING
        RunOutcome.FAILED -> Tone.FAILURE
        RunOutcome.CANCELLED -> Tone.INFO
    }

/** Une carte copiée sur le SSD n'a encore qu'une copie : pas de vert, réservé à la réponse de l'onglet Carte. */
fun RunOutcome.toneFor(kind: RunKind?): Tone = if (this == RunOutcome.VERIFIED && kind == RunKind.BACKUP) Tone.INFO else tone

/** Plus c'est chaud, plus c'est clair : une seule teinte, doublée du texte de l'état. La même dans les deux thèmes. */
fun thermalColor(status: Int?): Color = when (status) {
    null -> Color(0xFF6B6B6B)
    0 -> Color(0xFF383838)
    1 -> Color(0xFF7A3B1D)
    2 -> Color(0xFFB5531F)
    3 -> Color(0xFFE76624)
    else -> Color(0xFFFFB48F)
}

val PanelShape = RoundedCornerShape(12.dp)
val ButtonShape = RoundedCornerShape(10.dp)

/** Titres et grands chiffres seulement : étroite et haute, elle fatigue dès qu'il y a une phrase à lire. */
private val Anton = FontFamily(Font(R.font.anton))

/** Un seul fichier, dont la graisse se règle. */
@OptIn(ExperimentalTextApi::class)
private val Montserrat = FontFamily(
    listOf(FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
        Font(R.font.montserrat, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)

/** Chiffres de même largeur : une vitesse qui change ne fait pas bouger le reste de la ligne. */
fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

/** Un titre se coupe en lignes de longueur voisine : jamais un dernier mot seul. */
private fun title(size: Int, line: Int) = TextStyle(
    fontFamily = Anton, fontWeight = FontWeight.Normal, fontSize = size.sp, lineHeight = line.sp, letterSpacing = 0.2.sp, lineBreak = LineBreak.Heading,
)

private fun text(size: Int, line: Int, weight: FontWeight) = TextStyle(
    fontFamily = Montserrat, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = 0.sp, lineBreak = LineBreak.Paragraph,
)

/** Un cran au-dessus des tailles de Material : lu à bout de bras, dehors, avec des gants. */
private val typography = Typography(
    // Interlignes multiples de 4 : une icône prend la hauteur exacte de sa ligne.
    // Un nombre seul, sans accent ni jambage : la hauteur de ligne peut serrer les chiffres.
    displayLarge = title(84, 76), displayMedium = title(60, 68), displaySmall = title(44, 52),
    headlineLarge = title(30, 40), headlineMedium = title(26, 36), headlineSmall = title(21, 28),
    titleLarge = text(20, 28, FontWeight.Bold), titleMedium = text(17, 24, FontWeight.Bold), titleSmall = text(16, 24, FontWeight.Bold),
    bodyLarge = text(17, 24, FontWeight.Medium), bodyMedium = text(16, 24, FontWeight.Medium), bodySmall = text(14, 20, FontWeight.Medium),
    labelLarge = text(16, 24, FontWeight.Bold), labelMedium = text(14, 20, FontWeight.SemiBold), labelSmall = text(13, 16, FontWeight.SemiBold),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = ButtonShape, medium = PanelShape,
    large = RoundedCornerShape(12.dp), extraLarge = RoundedCornerShape(16.dp),
)

/** Les composants de Material (calendrier, menus, cases, fenêtres) prennent d'eux-mêmes les couleurs de la charte. */
private fun EsamPalette.scheme(): ColorScheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = accent, onPrimary = onAccent, primaryContainer = this.primary, onPrimaryContainer = this.onPrimary,
    secondary = accent, onSecondary = onAccent, secondaryContainer = selected, onSecondaryContainer = text,
    tertiary = accent, onTertiary = onAccent, tertiaryContainer = selected, onTertiaryContainer = text,
    background = background, onBackground = text, surface = background, onSurface = text,
    surfaceVariant = surface, onSurfaceVariant = textSecondary, surfaceTint = accent,
    surfaceBright = surfaceHigh, surfaceDim = background,
    surfaceContainerLowest = background, surfaceContainerLow = surface, surfaceContainer = surface,
    surfaceContainerHigh = if (dark) surfaceHigh else surface, surfaceContainerHighest = surfaceHigh,
    inverseSurface = text, inverseOnSurface = background, inversePrimary = if (dark) Day.accent else Night.accent,
    outline = outline, outlineVariant = grid,
    error = failure, onError = if (dark) EsamBrand.black else Color.White, errorContainer = failureContainer, onErrorContainer = text,
)

/** Réseau dessiné sous la courbe d'un envoi. Le nom écrit dessus porte le sens ; toujours lu en blanc. */
fun networkColor(network: String?): Color = when (network) {
    "Wi-Fi" -> Color(0xFF0F4A96)
    null -> Color(0xFF6B6B6B)
    else -> Color(0xFF4B4B4B)
}

/** Suit le réglage clair ou sombre du téléphone. */
@Composable
fun EsamTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (dark) Night else Day
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = palette.scheme(), typography = typography, shapes = shapes, content = content)
    }
}
