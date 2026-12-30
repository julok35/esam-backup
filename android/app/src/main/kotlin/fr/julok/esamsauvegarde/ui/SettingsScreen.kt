/* Réglages faits une fois pour toutes : SSD, compte et dossier de Drive, essais techniques. */
package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.BuildConfig
import fr.julok.esamsauvegarde.R
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.SsdAnswers
import fr.julok.esamsauvegarde.copy.SsdLine
import fr.julok.esamsauvegarde.copy.SupportQuestion
import fr.julok.esamsauvegarde.copy.rememberPresence
import fr.julok.esamsauvegarde.copy.rememberSsdPicker
import fr.julok.esamsauvegarde.drive.DriveConnection
import fr.julok.esamsauvegarde.run.RunHub

@Composable
internal fun SettingsScreen(onBack: () -> Unit, onEssays: () -> Unit) {
    val runs by RunHub.runs.collectAsStateWithLifecycle()
    val free = runs.active.isEmpty()
    val pickSsd = rememberSsdPicker()
    val presence = rememberPresence(free)
    val supports by CopyModel.state.collectAsStateWithLifecycle()
    ScreenFrame("Réglages", onBack, action = if (supports.ssdQuestion == null) null else { { SsdAnswers(free, pickSsd) } }) {
        ScrollBody {
            if (!free) Notice("Un travail est en cours : ces réglages se changent une fois qu'il est terminé.", Tone.INFO)
            // En tête : ses réponses sont fixes en bas, elle doit se lire sans défiler.
            SupportQuestion()
            SectionTitle("SSD")
            Panel { SsdLine(presence, free, pickSsd) }
            SectionTitle("Drive")
            DriveConnection(free)
            SectionTitle("Autres")
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onEssays).heightIn(min = 64.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Body("Essais techniques")
                    Detail("Copie et envoi d'un seul gros fichier, pour mesurer la vitesse.")
                }
                Ico(R.drawable.ic_chevron_right, tint = EsamColors.textSecondary)
            }
            Detail("Version ${BuildConfig.VERSION_NAME}")
        }
    }
}
