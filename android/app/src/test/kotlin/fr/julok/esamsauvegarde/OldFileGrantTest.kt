package fr.julok.esamsauvegarde

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.copy.CopyMemory
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Panne vue sur le téléphone de Julok le 30 décembre 2026 : l'appli se fermait à l'ouverture, carte débranchée, parce
 * qu'un fichier choisi autrefois pour l'essai d'envoi gardait une autorisation en lecture seule et passait pour une carte.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OldFileGrantTest {
    @get:Rule(order = 0)
    val fresh = FreshApp()

    @get:Rule(order = 1)
    val screen = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()

    /** Carte choisie puis débranchée, et un fichier du SSD choisi pour l'essai d'envoi. */
    private fun cardAwayAndOldFile() {
        val card = FakeDocuments.tree("1234-ABCD")
        val file = Uri.parse("content://com.android.externalstorage.documents/document/5678-EF00%3AESAM%2Ffilm.MP4")
        listOf(card, file).forEach { app.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        CopyMemory(app).card = card
    }

    @Test
    fun `un fichier autorise en lecture seule n'est pas pris pour une carte`() {
        cardAwayAndOldFile()
        assertNull(BackupModel.presentCard(app, CopyMemory(app)))
    }

    @Test
    fun `carte debranchee et ancien fichier autorise, l'accueil s'ouvre et dit que la carte n'est pas branchee`() {
        cardAwayAndOldFile()
        ActivityScenario.launch(MainActivity::class.java).use {
            screen.waitUntil(30_000) { screen.onAllNodesWithText("Pas branchée", substring = true).fetchSemanticsNodes().isNotEmpty() }
        }
    }
}
