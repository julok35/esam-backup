/* Navigation : quatre onglets en bas, les réglages à part, et le rappel du travail en cours partout ailleurs. */
package fr.julok.esamsauvegarde.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.desk.DeskScreen
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.Runs
import fr.julok.esamsauvegarde.run.label
import fr.julok.esamsauvegarde.send.SendReminder

private enum class Place(val label: String, @param:DrawableRes val icon: Int) {
    BACKUP("Carte", R.drawable.ic_sd_card),
    SEND("Envoi", R.drawable.ic_cloud_upload),
    FILES("Fichiers", R.drawable.ic_folder),
    HISTORY("Historique", R.drawable.ic_history),

    /** Hors de la barre : ouverts depuis le haut de l'écran, puis depuis les réglages. */
    SETTINGS("Réglages", R.drawable.ic_settings),
    DESK("Ranger dans Drive", R.drawable.ic_folder),
    ESSAYS("Essais techniques", R.drawable.ic_info),
    ;

    val isTab: Boolean get() = this <= HISTORY
}

private val RunKind.place: Place
    get() = when (this) {
        RunKind.BACKUP -> Place.BACKUP
        RunKind.QUEUE -> Place.SEND
        RunKind.COPY, RunKind.UPLOAD -> Place.ESSAYS
    }

/** Contenus des écrans. Ceux des essais sont placés dans une zone qui défile déjà. */
class Screens(
    val backup: @Composable () -> Unit,
    val send: @Composable () -> Unit,
    val files: @Composable () -> Unit,
    val copyEssay: @Composable () -> Unit,
    val copyAction: @Composable () -> Unit,
    val driveEssay: @Composable () -> Unit,
)

/** [onCancelEssay] : arrêt d'un essai technique. Les vrais travaux ont leur bouton dans leur écran. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EsamRoot(screens: Screens, onCancelEssay: (RunKind) -> Unit) {
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    AskNotificationsOnce()
    // Ouverte depuis la notification, l'appli montre d'abord le travail en cours.
    var place by rememberSaveable { mutableStateOf(runs.active.firstOrNull()?.kind?.place ?: Place.BACKUP) }
    var tab by rememberSaveable { mutableStateOf(Place.BACKUP) }
    val go: (Place) -> Unit = {
        if (it.isTab) tab = it
        place = it
    }
    BackHandler(place != Place.BACKUP) {
        go(
            when (place) {
                Place.ESSAYS -> Place.SETTINGS
                Place.SETTINGS, Place.DESK -> tab
                else -> Place.BACKUP
            },
        )
    }
    val reminders = runs.active.filter { it.kind.place != place }

    EsamTheme {
        Surface(Modifier.fillMaxSize(), color = EsamColors.background) {
            Column {
                // Le bandeau se prolonge derrière la barre d'état du téléphone, dont les signes suivent le thème (MainActivity).
                Spacer(Modifier.fillMaxWidth().background(EsamColors.band).windowInsetsTopHeight(WindowInsets.safeDrawing))
                BoxWithConstraints(
                    Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                ) {
                    CompositionLocalProvider(
                        LocalOpenSettings provides { go(Place.SETTINGS) }, LocalOpenBackup provides { go(Place.BACKUP) },
                        LocalOpenSend provides { go(Place.SEND) }, LocalOpenDesk provides { go(Place.DESK) },
                        LocalSnackbar provides remember { SnackbarHostState() },
                    ) {
                        if (maxWidth >= RAIL_WIDTH) {
                            Row(Modifier.navigationBarsPadding().consumeWindowInsets(WindowInsets.navigationBars).imePadding()) {
                                Rail(place, go)
                                Column(Modifier.weight(1f)) {
                                    Box(Modifier.weight(1f)) { Content(place, tab, screens, runs, go, onCancelEssay) }
                                    reminders.forEach { run -> RunReminder(run) { go(run.kind.place) } }
                                    if (place != Place.SEND) SendReminder { go(Place.SEND) }
                                }
                            }
                        } else {
                            Column(Modifier.imePadding()) {
                                Box(Modifier.weight(1f)) { Content(place, tab, screens, runs, go, onCancelEssay) }
                                // Pendant une saisie, toute la hauteur va au formulaire et à son bouton.
                                if (!WindowInsets.isImeVisible) {
                                    reminders.forEach { run -> RunReminder(run) { go(run.kind.place) } }
                                    if (place != Place.SEND) SendReminder { go(Place.SEND) }
                                    Bar(place, go)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Chaque écran garde ses saisies et son défilement pendant qu'on en regarde un autre. */
@Composable
private fun Content(place: Place, tab: Place, screens: Screens, runs: Runs, go: (Place) -> Unit, onCancelEssay: (RunKind) -> Unit) {
    val kept = rememberSaveableStateHolder()
    // Le nouvel écran apparaît en fondu, sans que l'ancien reste dessous : jamais deux verdicts à la fois.
    val opened = remember { booleanArrayOf(false) }
    val shown = remember(place) { Animatable(if (opened[0]) HALF_SHOWN else 1f).also { opened[0] = true } }
    LaunchedEffect(place) { shown.animateTo(1f, tween(FADE_MS)) }
    Box(Modifier.graphicsLayer { alpha = shown.value }) {
        kept.SaveableStateProvider(place) {
            when (place) {
                Place.BACKUP -> screens.backup()
                Place.SEND -> screens.send()
                Place.FILES -> screens.files()
                Place.HISTORY -> HistoryScreen(runs)
                Place.SETTINGS -> SettingsScreen(onBack = { go(tab) }, onEssays = { go(Place.ESSAYS) })
                Place.DESK -> DeskScreen(onClose = { go(tab) })
                Place.ESSAYS -> Essays(screens, runs, onBack = { go(Place.SETTINGS) }, onCancelEssay)
            }
        }
    }
}

private const val FADE_MS = 150
private const val HALF_SHOWN = 0.4f

/** Agrandi moins que le reste : au-delà, « Historique » se couperait en deux dans un quart d'écran. */
@Composable
private fun TabLabel(text: String, largest: Float) = LimitedFont(largest) {
    Text(text, maxLines = 1, style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun Bar(place: Place, go: (Place) -> Unit) = NavigationBar(containerColor = EsamColors.surface) {
    val colors = NavigationBarItemDefaults.colors(
        selectedIconColor = EsamBrand.black, indicatorColor = EsamBrand.glacier, selectedTextColor = EsamColors.text,
        unselectedIconColor = EsamColors.textSecondary, unselectedTextColor = EsamColors.textSecondary,
    )
    Place.entries.filter { it.isTab }.forEach { item ->
        NavigationBarItem(
            selected = item == place,
            onClick = { go(item) },
            icon = { Icon(painterResource(item.icon), contentDescription = null) },
            label = { TabLabel(item.label, LARGEST_TAB_FONT) },
            colors = colors,
        )
    }
}

@Composable
private fun Rail(place: Place, go: (Place) -> Unit) = NavigationRail(containerColor = EsamColors.surface, windowInsets = WindowInsets(0)) {
    val colors = NavigationRailItemDefaults.colors(
        selectedIconColor = EsamBrand.black, indicatorColor = EsamBrand.glacier, selectedTextColor = EsamColors.text,
        unselectedIconColor = EsamColors.textSecondary, unselectedTextColor = EsamColors.textSecondary,
    )
    Place.entries.filter { it.isTab }.forEach { item ->
        NavigationRailItem(
            selected = item == place,
            onClick = { go(item) },
            icon = { Icon(painterResource(item.icon), contentDescription = null) },
            label = { TabLabel(item.label, LARGEST_RAIL_FONT) },
            colors = colors,
        )
    }
}

/** Essais du lot 1, gardés tant qu'ils ne sont pas tous validés. */
@Composable
private fun Essays(screens: Screens, runs: Runs, onBack: () -> Unit, onCancel: (RunKind) -> Unit) {
    var drive by rememberSaveable { mutableStateOf(runs.send?.kind == RunKind.UPLOAD) }
    ScreenFrame(Place.ESSAYS.label, onBack, action = if (drive) null else { { screens.copyAction() } }) {
        ScrollBody {
            runs.all.filter { it.kind.place == Place.ESSAYS }.forEach { run -> key(run.runId) { RunPanel(run) { onCancel(run.kind) } } }
            Body("Mesure de vitesse, avec un gros fichier. Pour une intervention : onglet Carte.")
            RadioLine(RunKind.UPLOAD.label, drive, "Envoie un fichier du SSD vers Drive.") { drive = true }
            RadioLine(RunKind.COPY.label, !drive, "Copie de la carte vers le SSD.") { drive = false }
            if (drive) screens.driveEssay() else screens.copyEssay()
        }
    }
}

/** Demandée à l'ouverture : la fin d'un travail doit s'entendre téléphone verrouillé. */
@Composable
private fun AskNotificationsOnce() {
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted && !asked) {
            asked = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/** Largeur d'un téléphone couché : les onglets passent sur le côté. */
private val RAIL_WIDTH = 600.dp
private const val LARGEST_TAB_FONT = 1.15f

/** La colonne du téléphone couché est plus étroite encore. */
private const val LARGEST_RAIL_FONT = 1f
