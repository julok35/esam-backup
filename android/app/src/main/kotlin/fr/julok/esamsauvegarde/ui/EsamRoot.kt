package fr.julok.esamsauvegarde.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunState
import fr.julok.esamsauvegarde.run.label

private val TABS = listOf(RunKind.COPY.label, RunKind.UPLOAD.label, "Journaux")

/**
 * Cadre commun : l'essai en cours ou terminé en haut, trois onglets dessous.
 * [copyScreen] et [driveScreen] sont placés dans une zone qui défile déjà.
 */
@Composable
fun EsamRoot(
    copyScreen: @Composable () -> Unit,
    driveScreen: @Composable () -> Unit,
    onCancelCopy: () -> Unit,
    onCancelUpload: () -> Unit,
) {
    val state by RunHub.state.collectAsStateWithLifecycle()
    AskNotificationsOnce()
    EsamTheme {
        Surface(Modifier.fillMaxSize(), color = EsamColors.background) {
            BoxWithConstraints(Modifier.safeDrawingPadding()) {
                var selected by rememberSaveable { mutableIntStateOf(0) }
                // Un essai terminé ne reste affiché que dans son onglet ; un essai en cours, partout.
                val current = state?.takeIf {
                    it.outcome == null || selected == if (it.kind == RunKind.COPY) 0 else 1
                }
                val panel: @Composable (Modifier, RunState) -> Unit = { modifier, run ->
                    RunPanel(
                        state = run,
                        onCancel = if (run.kind == RunKind.COPY) onCancelCopy else onCancelUpload,
                        modifier = modifier.verticalScroll(rememberScrollState()),
                    )
                }
                if (maxWidth > maxHeight) {
                    Row {
                        if (current != null) panel(Modifier.weight(1f).fillMaxHeight(), current)
                        Tabs(Modifier.weight(1f), copyScreen, driveScreen, state, selected) { selected = it }
                    }
                } else {
                    val panelHeight = maxHeight * 0.58f
                    Column {
                        if (current != null) panel(Modifier.fillMaxWidth().heightIn(max = panelHeight), current)
                        Tabs(Modifier.weight(1f), copyScreen, driveScreen, state, selected) { selected = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tabs(
    modifier: Modifier,
    copyScreen: @Composable () -> Unit,
    driveScreen: @Composable () -> Unit,
    state: RunState?,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Column(modifier) {
        PrimaryTabRow(selectedTabIndex = selected, containerColor = EsamColors.background) {
            TABS.forEachIndexed { index, label ->
                Tab(
                    selected = index == selected,
                    onClick = { onSelect(index) },
                    modifier = Modifier.heightIn(min = 56.dp),
                    selectedContentColor = EsamColors.text,
                    unselectedContentColor = EsamColors.textSecondary,
                    text = { Text(label, textAlign = TextAlign.Center, maxLines = 2) },
                )
            }
        }
        if (selected == 2) {
            JournalsScreen(state)
        } else {
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                if (selected == 0) copyScreen() else driveScreen()
            }
        }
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
