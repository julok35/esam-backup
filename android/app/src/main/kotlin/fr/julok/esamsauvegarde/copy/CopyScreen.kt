package fr.julok.esamsauvegarde.copy

import android.net.Uri
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.run.RunHub
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val Ink = Color.White
private val Muted = Color(0xFFC8D0D8)
private val Panel = Color(0xFF1B2229)
private val Accent = Color(0xFFFFB300)
private val Danger = Color(0xFF7A1420)
private val Shape = RoundedCornerShape(12.dp)
private const val ONE_GB = 1_000_000_000L
private const val VIDEOS_PER_PAGE = 10

/** Essai B. Ne défile pas de lui-même : à placer dans une page qui défile. */
@Composable
fun CopyScreen() {
    val context = LocalContext.current
    val state by CopyModel.state.collectAsStateWithLifecycle()
    val run by RunHub.state.collectAsStateWithLifecycle()
    val running = run.let { it != null && it.outcome == null }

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
        state.error?.let { Notice(it, Danger) }
        state.pending?.let {
            Notice(CopyMessages.pending(it), Danger)
            SecondaryButton("J'ai compris", enabled = true) { CopyModel.forgetPending(context) }
        }

        Title("1. Carte mémoire")
        Line(if (state.hasCard) "Carte choisie, en lecture seule." else "Rien ne sera écrit sur la carte.")
        if (!state.hasCard) {
            Line("Si Android refuse la carte entière, ouvrez son dossier DCIM et choisissez-le.")
        }
        SecondaryButton(if (state.hasCard) "Changer de carte" else "Choisir la carte", free) { pickCard.launch(null) }

        Title("2. SSD")
        Line(
            if (state.hasSsd) "SSD choisi. Aucun fichier existant ne sera modifié."
            else "Choisissez le SSD lui-même. Si Android le refuse, choisissez son dossier ESAM, ou créez-le.",
        )
        SecondaryButton(if (state.hasSsd) "Changer de SSD" else "Choisir le SSD", free) { pickSsd.launch(null) }

        state.ssdQuestion?.let { (question, tree) ->
            Notice(question, Danger)
            SecondaryButton("Oui, c'est le SSD", free) { CopyModel.pickSsd(context, tree, confirmed = true) }
            SecondaryButton("Non, choisir un autre support", free) {
                CopyModel.forgetSsdQuestion()
                pickSsd.launch(null)
            }
        }

        Title("3. Vidéo à copier")
        Videos(state, free)

        val selected = state.selected
        PrimaryButton(
            "Copier et vérifier",
            enabled = free && state.hasCard && state.hasSsd && selected != null,
        ) { if (selected != null) CopyService.startCopy(context, selected) }

        state.done?.let { done ->
            Title("Contrôle après rebranchement")
            val date = Date(done.dateMs)
            Line(
                "Dernière copie : « ${done.name} », ${Formatter.formatShortFileSize(context, done.size)}, le " +
                    "${DateFormat.getDateFormat(context).format(date)} à ${DateFormat.getTimeFormat(context).format(date)}.",
            )
            Line(
                if (done.unpluggedSince) "Débranchement du SSD constaté. Rebranchez-le, puis lancez le contrôle."
                else "Laissez l'appli ouverte, débranchez le SSD et attendez que cette phrase change avant de le rebrancher.",
            )
            SecondaryButton("Contrôler après rebranchement", free) { CopyService.startRecheck(context) }
        }
    }
}

@Composable
private fun Videos(state: CopyUiState, enabled: Boolean) {
    val context = LocalContext.current
    val videos = state.videos
    var shown by remember(videos) { mutableIntStateOf(VIDEOS_PER_PAGE) }
    when {
        state.checking -> Line("Lecture des dossiers en cours...")
        !state.hasCard -> Line("Choisissez d'abord la carte.")
        videos == null -> SecondaryButton("Chercher les vidéos", enabled) { CopyModel.rescan(context) }
        videos.isEmpty() -> {
            Line("Aucune vidéo trouvée dans le dossier choisi.")
            SecondaryButton("Chercher de nouveau", enabled) { CopyModel.rescan(context) }
        }
        else -> {
            videos.take(shown).forEach { video ->
                VideoRow(video, video == state.selected, enabled) { CopyModel.select(video) }
            }
            if (videos.size > shown) {
                SecondaryButton("Afficher plus de vidéos (${videos.size - shown})", true) { shown += VIDEOS_PER_PAGE }
            }
            if (state.selected != null && state.selected.size <= ONE_GB) {
                Notice("Cette vidéo fait moins de 1 Go. L'essai doit se faire avec un fichier plus gros.", Panel)
            }
        }
    }
}

@Composable
private fun VideoRow(video: CardVideo, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(Panel, Shape)
            .selectable(selected, enabled, Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(
            selected, onClick = null, enabled = enabled,
            colors = RadioButtonDefaults.colors(selectedColor = Accent, unselectedColor = Ink),
        )
        Text(video.name, Modifier.weight(1f), color = Ink, fontSize = 17.sp)
        Text(Formatter.formatShortFileSize(context, video.size), color = Muted, fontSize = 17.sp)
    }
}

@Composable
private fun Title(text: String) = Text(
    text, Modifier.padding(top = 8.dp).semantics { heading() },
    color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold,
)

@Composable
private fun Line(text: String) = Text(text, color = Muted, fontSize = 16.sp)

@Composable
private fun Notice(text: String, background: Color) = Text(
    text,
    Modifier
        .fillMaxWidth()
        .semantics { liveRegion = LiveRegionMode.Polite }
        .background(background, Shape)
        .padding(16.dp),
    color = Ink, fontSize = 17.sp,
)

@Composable
private fun PrimaryButton(text: String, enabled: Boolean, onClick: () -> Unit) = Button(
    onClick, Modifier.fillMaxWidth().heightIn(min = 64.dp), enabled, Shape,
    ButtonDefaults.buttonColors(
        containerColor = Accent, contentColor = Color.Black,
        disabledContainerColor = Color(0xFF3A424A), disabledContentColor = Muted,
    ),
) { Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold) }

@Composable
private fun SecondaryButton(text: String, enabled: Boolean, onClick: () -> Unit) = OutlinedButton(
    onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled, Shape,
    ButtonDefaults.outlinedButtonColors(contentColor = Ink, disabledContentColor = Color(0xFF9AA4AE)),
    border = BorderStroke(2.dp, if (enabled) Ink else Color(0xFF5A646E)),
) { Text(text, fontSize = 18.sp) }
