package fr.julok.esamsauvegarde.copy

import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.Group
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.RadioLine
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.SectionTitle
import fr.julok.esamsauvegarde.ui.Tone
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val ONE_GB = 1_000_000_000L
private const val VIDEOS_PER_PAGE = 10

/** Essai B. Ne défile pas de lui-même : à placer dans une page qui défile. */
@Composable
fun CopyScreen() {
    val context = LocalContext.current
    val state by CopyModel.state.collectAsStateWithLifecycle()
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    val running = runs.active.isNotEmpty()

    LaunchedEffect(Unit) { UnplugWatcher.start(context) }
    // Les nouvelles d'Android peuvent manquer : tant que l'écran est ouvert, regarder aussi soi-même.
    LaunchedEffect(state.done, running) {
        while (state.done?.unpluggedSince == false && !running) {
            withContext(Dispatchers.IO) { UnplugWatcher.check(context) }
            delay(2_000)
        }
    }
    LifecycleResumeEffect(running) {
        CopyModel.refresh(context)
        onPauseOrDispose { }
    }

    val pickCard = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) CopyModel.pickCard(context, uri)
    }
    val pickSsd = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) CopyModel.pickSsd(context, uri)
    }
    val free = !running && !state.checking

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.error?.let { Notice(it) }
        state.pending?.let {
            Notice(CopyMessages.pending(it), Tone.WARNING)
            SecondaryAction("J'ai compris") { CopyModel.forgetPending(context) }
        }

        SectionTitle("1. Carte mémoire")
        Detail(if (state.hasCard) "Carte choisie, en lecture seule." else "Rien ne sera écrit sur la carte.")
        if (!state.hasCard) {
            Detail("Si Android refuse la carte entière, ouvrez son dossier DCIM et choisissez-le.")
        }
        SecondaryAction(if (state.hasCard) "Changer de carte" else "Choisir la carte", free) { pickCard.launch(null) }

        SectionTitle("2. SSD")
        Detail(
            if (state.hasSsd) "SSD choisi. Aucun fichier ne sera modifié."
            else "Choisissez le SSD lui-même. Si Android le refuse, choisissez son dossier ESAM, ou créez-le.",
        )
        SecondaryAction(if (state.hasSsd) "Changer de SSD" else "Choisir le SSD", free) { pickSsd.launch(null) }

        state.ssdQuestion?.let { (question, tree) ->
            Notice(question, Tone.WARNING)
            SecondaryAction("Choisir un autre support", free) {
                CopyModel.forgetSsdQuestion()
                pickSsd.launch(null)
            }
            SecondaryAction("C'est le SSD, écrire dessus", free) { CopyModel.pickSsd(context, tree, confirmed = true) }
        }

        SectionTitle("3. Vidéo à copier")
        Videos(state, free)

        state.done?.let { done ->
            SectionTitle("Contrôle après rebranchement")
            val date = Date(done.dateMs)
            Detail(
                "Dernière copie : « ${done.name} », ${formatBytes(done.size)}, le " +
                    "${DateFormat.getDateFormat(context).format(date)} à ${DateFormat.getTimeFormat(context).format(date)}.",
            )
            Detail(
                if (done.unpluggedSince) "Débranchement du SSD constaté. Rebranchez-le, puis lancez le contrôle."
                else "Laissez l'appli ouverte, débranchez le SSD et attendez que cette phrase change avant de le rebrancher.",
            )
            SecondaryAction("Contrôler après rebranchement", free) { CopyService.startRecheck(context) }
        }
    }
}

/** L'action de l'essai B, fixe en bas, avec ce qui manque encore. */
@Composable
internal fun CopyAction() {
    val context = LocalContext.current
    val state by CopyModel.state.collectAsStateWithLifecycle()
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    val running = runs.active.isNotEmpty()
    val selected = state.selected
    val missing = when {
        running -> "Attendez la fin du travail en cours."
        !state.hasCard -> "Il manque la carte : voir le point 1."
        !state.hasSsd -> "Il manque le SSD : voir le point 2."
        selected == null -> "Il manque la vidéo : voir le point 3."
        else -> null
    }
    if (missing != null) Detail(missing)
    MainAction("Copier et vérifier", enabled = missing == null && !state.checking) { if (selected != null) CopyService.startCopy(context, selected) }
}

@Composable
private fun Videos(state: CopyUiState, enabled: Boolean) {
    val context = LocalContext.current
    val videos = state.videos
    var shown by remember(videos) { mutableIntStateOf(VIDEOS_PER_PAGE) }
    when {
        state.checking -> Detail("Lecture des dossiers en cours...")
        !state.hasCard -> Detail("Choisissez d'abord la carte.")
        videos == null -> SecondaryAction("Chercher les vidéos", enabled) { CopyModel.rescan(context) }
        videos.isEmpty() -> {
            Detail("Aucune vidéo trouvée dans le dossier choisi.")
            SecondaryAction("Chercher de nouveau", enabled) { CopyModel.rescan(context) }
        }
        else -> {
            Group(gap = 4.dp) {
                videos.take(shown).forEach { video ->
                    RadioLine(video.name, video == state.selected, formatBytes(video.size)) { if (enabled) CopyModel.select(video) }
                }
            }
            if (videos.size > shown) {
                SecondaryAction("Afficher plus de vidéos (${videos.size - shown})", true) { shown += VIDEOS_PER_PAGE }
            }
            if (state.selected != null && state.selected.size <= ONE_GB) {
                Notice("Cette vidéo fait moins de 1 Go. L'essai doit se faire avec un fichier plus gros.", Tone.INFO)
            }
        }
    }
}
