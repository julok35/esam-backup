package fr.julok.esamsauvegarde

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import fr.julok.esamsauvegarde.backup.BackupScreen
import fr.julok.esamsauvegarde.copy.CopyEssay
import fr.julok.esamsauvegarde.copy.CopyScreen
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
        // Le bandeau bleu glacier est le même de jour et de nuit : les signes de la barre d'état restent noirs dessus.
        enableEdgeToEdge(SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT), SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
        setContent {
            EsamRoot(
                Screens(
                    backup = { BackupScreen() }, send = { SendScreen() }, files = { FilesScreen() },
                    copyEssay = { CopyScreen() }, driveEssay = { DriveScreen() },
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
