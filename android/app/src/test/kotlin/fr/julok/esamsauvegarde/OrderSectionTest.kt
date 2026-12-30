// Écran « Par quoi commencer ? » : ce qui est proposé, et ce que donnent les choix.
package fr.julok.esamsauvegarde

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.backup.OrderSection
import fr.julok.esamsauvegarde.core.backup.CopyOrder
import fr.julok.esamsauvegarde.core.backup.MediaType
import fr.julok.esamsauvegarde.core.backup.Sensor
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.ui.EsamTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class OrderSectionTest {
    @get:Rule(order = 0)
    val fresh = FreshApp()

    @get:Rule(order = 1)
    val screen = createComposeRule()

    private fun file(name: String, size: Long) = ImportCandidate(name, size, 1_000, "DCIM/$name")

    @Test
    fun `seuls les choix utiles sont proposes, et se combinent`() {
        val files = listOf(
            file("DJI_20261018140321_0001_W.MP4", 3_000_000_000), file("DJI_20261018140321_0001_T.MP4", 1_000_000_000),
            file("DJI_20261018140321_0001_S.MP4", 2_000_000_000), file("DJI_20261018140521_0002_T.JPG", 1_000_000),
        )
        var order by mutableStateOf(CopyOrder())
        screen.setContent { EsamTheme { OrderSection(order, files) { order = it } } }
        // Aucun fichier « zoom » sur cette carte.
        screen.onNodeWithText("Zoom (Z)").assertDoesNotExist()
        screen.onNodeWithText("Écran (S)").assertIsDisplayed()

        screen.onNodeWithText("Les plus récents d'abord").performClick()
        screen.onNodeWithText("Vidéos").performClick()
        screen.onNodeWithText("Thermique (T)").performClick()
        screen.onNodeWithText("Thermique (T)").assertIsSelected().assertHeightIsAtLeast(56.dp)
        assertEquals(CopyOrder(true, setOf(MediaType.VIDEO), setOf(Sensor.THERMAL)), order)
        screen.onNodeWithText("D'abord 1 fichier", substring = true).assertIsDisplayed()
        screen.onNodeWithText("Thermique (T)").performClick()
        screen.onNodeWithText("D'abord 3 fichiers", substring = true).assertIsDisplayed()
    }
}
