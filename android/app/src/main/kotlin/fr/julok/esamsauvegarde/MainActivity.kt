package fr.julok.esamsauvegarde

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import fr.julok.esamsauvegarde.backup.BackupScreen
import fr.julok.esamsauvegarde.copy.CopyAction
import fr.julok.esamsauvegarde.copy.CopyEssay
import fr.julok.esamsauvegarde.copy.CopyScreen
import fr.julok.esamsauvegarde.crash.CrashActivity
import fr.julok.esamsauvegarde.crash.CrashReport
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveScreen
import fr.julok.esamsauvegarde.files.FilesScreen
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.send.SendModel
import fr.julok.esamsauvegarde.send.SendScreen
import fr.julok.esamsauvegarde.ui.EsamRoot
import fr.julok.esamsauvegarde.ui.Screens

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Une panne survenue écran éteint n'a pas pu se montrer : elle passe avant tout le reste.
        if (CrashReport.pending(this) != null) {
            startActivity(Intent(this, CrashActivity::class.java))
            finish()
            return
        }
        // Le bandeau est derrière la barre d'état : signes noirs sur le glacier le jour, blancs sur le bleu nuit.
        enableEdgeToEdge(SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT), SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
        setContent {
            EsamRoot(
                Screens(
                    backup = { BackupScreen() }, send = { SendScreen() }, files = { FilesScreen() },
                    copyEssay = { CopyScreen() }, copyAction = { CopyAction() }, driveEssay = { DriveScreen() },
                ),
                onCancelEssay = { kind ->
                    when (kind) {
                        RunKind.COPY, RunKind.BACKUP -> CopyEssay.cancel(this)
                        RunKind.UPLOAD -> DriveEssay.cancel(this)
                        RunKind.QUEUE -> SendModel.pause(this)
                    }
                },
            )
        }
    }
}
