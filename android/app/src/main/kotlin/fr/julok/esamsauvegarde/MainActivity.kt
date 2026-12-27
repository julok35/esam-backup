package fr.julok.esamsauvegarde

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import fr.julok.esamsauvegarde.copy.CopyEssay
import fr.julok.esamsauvegarde.copy.CopyScreen
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveScreen
import fr.julok.esamsauvegarde.ui.EsamRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            EsamRoot(
                copyScreen = { CopyScreen() },
                driveScreen = { DriveScreen() },
                onCancelCopy = { CopyEssay.cancel(this) },
                onCancelUpload = { DriveEssay.cancel(this) },
            )
        }
    }
}
