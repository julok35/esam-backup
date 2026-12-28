package fr.julok.esamsauvegarde.copy

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.ui.Alert
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.SecondaryAction

/** Choix du SSD, avec la question posée quand rien ne prouve que c'est lui. */
@Composable
internal fun SsdStep(enabled: Boolean) {
    val context = LocalContext.current
    val state by CopyModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) CopyModel.pickSsd(context, uri)
    }
    val free = enabled && !state.checking
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.error?.let { Alert(it) }
        val question = state.ssdQuestion
        when {
            question != null -> {
                Alert(question.first, EsamColors.warning)
                MainAction("Oui, c'est le SSD", free) { CopyModel.pickSsd(context, question.second, confirmed = true) }
                SecondaryAction("Non, choisir un autre support", free) {
                    CopyModel.forgetSsdQuestion()
                    picker.launch(null)
                }
            }
            state.hasSsd -> SecondaryAction("Changer de SSD", free) { picker.launch(null) }
            else -> {
                Body("Branchez le SSD, puis choisissez-le. Aucun fichier existant ne sera modifié.")
                MainAction("Choisir le SSD", free) { picker.launch(null) }
            }
        }
    }
}
