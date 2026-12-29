package fr.julok.esamsauvegarde.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.run.label

/** Au-delà, les cinq noms d'onglets ne tiennent plus dans la largeur d'un téléphone. */
private const val LARGEST_FITTING_FONT = 1.15f

/** Onglets. Les essais du lot 1 restent accessibles tant qu'ils ne sont pas tous validés. */
private enum class Screen(val label: String) { BACKUP("Carte"), SEND("Envoi"), FILES("Fichiers"), ESSAYS("Essais"), JOURNALS("Journaux") }

private val RunKind.screen: Screen get() = when (this) {
        RunKind.BACKUP -> Screen.BACKUP
        RunKind.QUEUE -> Screen.SEND
        RunKind.COPY, RunKind.UPLOAD -> Screen.ESSAYS
    }

/** Contenus des onglets. Ceux des essais sont placés dans une zone qui défile déjà. */
class Screens(
    val backup: @Composable () -> Unit,
    val send: @Composable () -> Unit,
    val files: @Composable () -> Unit,
    val copyEssay: @Composable () -> Unit,
    val driveEssay: @Composable () -> Unit,
)

/** Cadre commun : le travail en cours ou terminé en haut, les onglets dessous. */
@Composable
fun EsamRoot(screens: Screens, onCancel: (RunKind) -> Unit) {
    val state by RunHub.state.collectAsStateWithLifecycle()
    AskNotificationsOnce()
    EsamTheme {
        Surface(Modifier.fillMaxSize(), color = EsamColors.background) {
            BoxWithConstraints(Modifier.safeDrawingPadding()) {
                var selected by rememberSaveable { mutableStateOf(Screen.BACKUP) }
                // Un travail terminé ne reste affiché que dans son onglet ; un travail en cours, partout.
                val current = state?.takeIf { it.outcome == null || selected == it.kind.screen }
                val panel: @Composable (Modifier, RunState) -> Unit = { modifier, run ->
                    RunPanel(run, { onCancel(run.kind) }, modifier.verticalScroll(rememberScrollState()))
                }
                if (maxWidth > maxHeight) {
                    Row {
                        if (current != null) panel(Modifier.weight(1f).fillMaxHeight(), current)
                        Tabs(Modifier.weight(1f), screens, state, selected) { selected = it }
                    }
                } else {
                    val panelHeight = maxHeight * 0.5f
                    Column {
                        if (current != null) panel(Modifier.fillMaxWidth().heightIn(max = panelHeight), current)
                        Tabs(Modifier.weight(1f), screens, state, selected) { selected = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tabs(modifier: Modifier, screens: Screens, state: RunState?, selected: Screen, onSelect: (Screen) -> Unit) {
    Column(modifier) {
        val tabs = @Composable {
            Screen.entries.forEach { screen ->
                Tab(
                    selected = screen == selected,
                    onClick = { onSelect(screen) },
                    modifier = Modifier.heightIn(min = 56.dp),
                    selectedContentColor = EsamColors.text,
                    unselectedContentColor = EsamColors.textSecondary,
                ) {
                    // Sans la marge d'origine : cinq onglets doivent tenir sur un téléphone.
                    Text(screen.label, textAlign = TextAlign.Center, maxLines = 1, style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        if (LocalDensity.current.fontScale <= LARGEST_FITTING_FONT) {
            PrimaryTabRow(selected.ordinal, containerColor = EsamColors.background, tabs = tabs)
        } else {
            // Police agrandie : les onglets défilent, plutôt que d'avoir un nom coupé.
            PrimaryScrollableTabRow(selected.ordinal, containerColor = EsamColors.background, edgePadding = 0.dp, tabs = tabs)
        }
        when (selected) {
            Screen.BACKUP -> screens.backup()
            Screen.SEND -> screens.send()
            Screen.FILES -> screens.files()
            Screen.ESSAYS -> Essays(screens)
            Screen.JOURNALS -> JournalsScreen(state)
        }
    }
}

@Composable
private fun Essays(screens: Screens) {
    var drive by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        RadioLine(RunKind.COPY.label, !drive) { drive = false }
        RadioLine(RunKind.UPLOAD.label, drive) { drive = true }
        if (drive) screens.driveEssay() else screens.copyEssay()
    }
}

/** Demandée à l'ouverture : la fin d'un essai doit s'entendre téléphone verrouillé. */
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
