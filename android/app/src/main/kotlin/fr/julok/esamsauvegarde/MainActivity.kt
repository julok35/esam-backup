package fr.julok.esamsauvegarde

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import fr.julok.esamsauvegarde.ui.EsamRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        // Écrans provisoires, remplacés à l'assemblage par ceux de la copie et de l'envoi.
        setContent { EsamRoot(copyScreen = {}, driveScreen = {}, onCancelCopy = {}, onCancelUpload = {}) }
    }
}
