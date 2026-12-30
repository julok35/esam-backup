/* Cadre de chaque écran : bandeau ESAM en haut, contenu qui défile, action principale fixe en bas, sous le pouce. */
package fr.julok.esamsauvegarde.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.BuildConfig
import fr.julok.esamsauvegarde.R
import java.util.Locale

/** Ouvre les réglages. Null là où ils n'ont pas de sens. */
internal val LocalOpenSettings = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Ouvrent l'onglet où se trouve la suite. Null hors de la navigation. */
internal val LocalOpenBackup = staticCompositionLocalOf<(() -> Unit)?> { null }
internal val LocalOpenSend = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Confirmations brèves, qui ne demandent rien. Un problème ou une consigne reste écrit dans la page. */
internal val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }

/** Titre d'un onglet, posé en tête de son contenu : le bandeau porte déjà le nom de l'appli. */
private val LocalScreenTitle = compositionLocalOf<String?> { null }

/** Ouvre le rangement du Drive. */
internal val LocalOpenDesk = staticCompositionLocalOf<() -> Unit> { {} }

/** Au-delà, les lignes deviennent trop longues à lire, téléphone couché. */
internal val CONTENT_WIDTH = 640.dp

/** En dessous, un bouton en bas mangerait la moitié de l'écran : il passe à droite, sous le pouce. */
private val LOW_HEIGHT = 440.dp
private val SIDE_WIDTH = 280.dp
private val BAND_HEIGHT = 60.dp

/** Le reste de l'écran s'agrandit sans limite. Ici, au-delà, il n'y aurait plus de place pour le contenu. */
private const val LARGEST_BAND_FONT = 1.2f

/** Les tailles de texte suivent le réglage du téléphone, mais pas au-delà de [largest]. */
@Composable
internal fun LimitedFont(largest: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(largest)), content = content)
}

/** Dernier écran montré, pour savoir dans quel sens arrive le suivant. */
internal class Trail {
    var key: String? = null
    var level = 0
}

/** Null hors de la navigation : rien ne bouge. */
internal val LocalTrail = staticCompositionLocalOf<Trail?> { null }

/**
 * L'arrivée d'un écran. Même niveau (un autre onglet) : fondu. Plus loin ou retour : il glisse du côté où il se trouve.
 * Le bandeau et les onglets ne bougent pas, et l'écran quitté disparaît d'un coup : jamais deux verdicts superposés.
 * Android coupe ce mouvement si les animations sont supprimées.
 */
@Composable
private fun Modifier.arrival(key: String, level: Int): Modifier {
    val trail = LocalTrail.current ?: return this
    val from = remember(key, level) {
        val side = if (trail.key == null || trail.key == key) null else level.compareTo(trail.level)
        trail.key = key
        trail.level = level
        side
    }
    val shown = remember(key, level) { Animatable(if (from == null) 1f else 0f) }
    LaunchedEffect(shown) { shown.animateTo(1f, tween(ARRIVAL_MS)) }
    return graphicsLayer {
        alpha = HALF_SHOWN + (1f - HALF_SHOWN) * shown.value
        translationX = (from ?: 0) * (1f - shown.value) * SLIDE.toPx()
    }
}

private const val ARRIVAL_MS = 200
private const val HALF_SHOWN = 0.4f
private val SLIDE = 48.dp

/** [name] : le titre est un nom choisi par l'utilisateur, à montrer tel quel et non en capitales. */
@Composable
internal fun ScreenFrame(
    title: String,
    onBack: (() -> Unit)? = null,
    name: Boolean = false,
    /** Reste en haut quand le contenu défile, à la place du titre. */
    pinned: (@Composable () -> Unit)? = null,
    /** Profondeur dans l'appli : un onglet, ce qu'il ouvre, et ainsi de suite. */
    level: Int = if (onBack == null) 0 else 1,
    action: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable () -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val arrival = Modifier.arrival(title, level)
    val side = maxHeight < LOW_HEIGHT && maxWidth > SIDE_WIDTH * 2
    Column {
        Band(title, onBack, name, low = side)
        // Téléphone couché, le titre est dans le bandeau : sa ligne revient au contenu.
        CompositionLocalProvider(LocalScreenTitle provides title.takeIf { onBack == null && pinned == null && !side }) {
            if (side) {
                Row(Modifier.weight(1f)) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        pinned?.invoke()
                        Page(Modifier.weight(1f).then(arrival), content)
                    }
                    if (action != null) SideActions(action)
                }
            } else {
                pinned?.invoke()
                Page(Modifier.weight(1f).then(arrival), content)
                if (action != null) BottomActions(action)
            }
        }
    }
}

/** Le contenu, et la confirmation posée au-dessus des actions sans jamais les cacher. */
@Composable
private fun Page(modifier: Modifier, content: @Composable () -> Unit) = Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
    content()
    SnackbarHost(LocalSnackbar.current, Modifier.align(Alignment.BottomCenter)) {
        Snackbar(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp), shape = ButtonShape, containerColor = EsamColors.text, contentColor = EsamColors.background,
            // À côté du bouton, il ne resterait que deux ou trois mots par ligne.
            actionOnNewLine = it.visuals.actionLabel != null && LocalDensity.current.fontScale > 1.3f,
            action = it.visuals.actionLabel?.let { label ->
                {
                    // Celui d'Android fait 40 dp : trop petit avec des gants.
                    TextButton(it::performAction, Modifier.heightIn(min = BUTTON_HEIGHT), colors = ButtonDefaults.textButtonColors(contentColor = EsamColors.band)) {
                        Text(label, style = MaterialTheme.typography.titleMedium)
                    }
                }
            },
        ) { Text(it.visuals.message) }
    }
}

/** Bandeau bleu commun aux applis ESAM, assombri la nuit. Dans un onglet : logo, nom et version, ou le titre si la hauteur manque. Plus loin : retour et titre. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Band(title: String, onBack: (() -> Unit)?, name: Boolean, low: Boolean) = LimitedFont(LARGEST_BAND_FONT) {
    val openSettings = LocalOpenSettings.current
    TopAppBar(
        title = { if (onBack != null) BandTitle(title, name) else if (low) LogoTitle(title) else AppName() },
        navigationIcon = {
            if (onBack != null) IconButton(onBack, Modifier.size(56.dp)) { Ico(R.drawable.ic_arrow_back, "Retour", EsamColors.onBand) }
        },
        actions = {
            if (onBack == null && openSettings != null) {
                IconButton(openSettings, Modifier.size(56.dp)) { Ico(R.drawable.ic_settings, "Réglages", EsamColors.onBand) }
            }
        },
        expandedHeight = BAND_HEIGHT,
        windowInsets = WindowInsets(0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = EsamColors.band),
    )
    Box(Modifier.fillMaxWidth().height(if (EsamColors.dark) 2.dp else 3.dp).background(EsamColors.bandLine))
}

@Composable
private fun AppName() = Row(
    Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Image(painterResource(R.drawable.logo_esam), contentDescription = null, Modifier.size(44.dp))
    Column {
        Text(
            stringResource(R.string.app_name).uppercase(Locale.FRENCH), color = EsamColors.onBand,
            style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text("Version ${BuildConfig.VERSION_NAME}", color = EsamColors.onBand, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LogoTitle(title: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Image(painterResource(R.drawable.logo_esam), contentDescription = null, Modifier.size(44.dp))
    BandTitle(title, name = false)
}

@Composable
private fun BandTitle(title: String, name: Boolean) =
    if (name) Text(
        title, Modifier.semantics { heading() }, color = EsamColors.onBand, fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    else Title(title, MaterialTheme.typography.headlineSmall, color = EsamColors.onBand)

/** Séparée du contenu par un seul trait : le même fond que la page. */
@Composable
private fun BottomActions(action: @Composable ColumnScope.() -> Unit) = Surface(color = EsamColors.background) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalDivider(color = EsamColors.grid)
        Column(
            Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = action,
        )
    }
}

@Composable
private fun SideActions(action: @Composable ColumnScope.() -> Unit) = Surface(color = EsamColors.background) {
    Row {
        VerticalDivider(color = EsamColors.grid)
        Column(
            Modifier.width(SIDE_WIDTH).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
            content = action,
        )
    }
}

@Composable
private fun PageTitle() {
    LocalScreenTitle.current?.let { Title(it, MaterialTheme.typography.headlineLarge) }
}

/** Contenu court, d'un seul tenant. */
@Composable
internal fun ScrollBody(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Column(
        Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth().padding(BODY_PADDING),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PageTitle()
        content()
    }
}

/** Longue liste : seules les lignes visibles sont construites. [gap] : plus serré entre des lignes qui se ressemblent. */
@Composable
internal fun ListBody(state: LazyListState = rememberLazyListState(), gap: Dp = 12.dp, content: LazyListScope.() -> Unit) {
    val titled = LocalScreenTitle.current != null
    LazyColumn(
        Modifier.widthIn(max = CONTENT_WIDTH).fillMaxSize(), state,
        contentPadding = BODY_PADDING,
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        if (titled) item(key = "titre") { Box(Modifier.padding(bottom = 12.dp - gap)) { PageTitle() } }
        content()
    }
}

private val BODY_PADDING = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp)
