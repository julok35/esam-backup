/* Historique relu depuis les journaux, comparaison des vitesses, et alerte de batterie. */
package fr.julok.esamsauvegarde

import android.app.NotificationManager
import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import fr.julok.esamsauvegarde.run.BatteryAlert
import fr.julok.esamsauvegarde.run.RunNotifications
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE)
class HistoryScreensTest {
    @get:Rule(order = 0)
    val fresh = FreshApp()

    @get:Rule(order = 1)
    val screen = createAndroidComposeRule<MainActivity>()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `courbe, materiel et reseau d'un travail passe, puis comparaison`() = history("nuit")

    @Test
    @Config(qualifiers = "+notnight")
    fun `historique et comparaison en plein jour`() = history("jour")

    @Test
    @Config(fontScale = 2f)
    fun `historique et comparaison en tres grands caracteres`() = history("police-200")

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port-night-xhdpi")
    fun `historique et comparaison sur une tablette`() = history("large")

    @Test
    fun `comparaison sans rien a comparer`() {
        // Moins de 100 Mo : dans l'historique, mais pas dans la comparaison.
        journal("essai-court", "BACKUP", "COPY", """"usb":null""", source = "Drone M30T", megabytesPerSecond = 1)
        screen.onNodeWithText("Historique").performClick()
        waitFor("Comparer les vitesses")
        screen.onNodeWithText("Comparer les vitesses").performClick()
        waitFor("Pas encore de quoi comparer")
        screen.shot("historique-4-comparaison-vide")
    }

    private fun history(look: String) {
        journal("essai-sauvegarde-1", "BACKUP", "COPY", """"usb":"Lecteur X + SSD Y"""", source = "Drone M30T", megabytesPerSecond = 80)
        journal("essai-sauvegarde-2", "BACKUP", "COPY", """"usb":"Lecteur X + SSD Y"""", source = "Kévin", megabytesPerSecond = 35)
        journal("essai-envoi-1", "QUEUE", "UPLOAD", """"usb":null""", source = null, megabytesPerSecond = 12)
        screen.onNodeWithText("Historique").performClick()
        waitFor("4,8 Go")
        screen.onAllNodes(contains("4,8 Go")).onFirst().performClick()
        waitFor("Appareil : Drone M30T")
        waitFor("Matériel : Lecteur X + SSD Y")
        waitFor("Vitesse moyenne")
        waitFor("dans le temps")
        screen.shot("historique-2-detail-$look")
        screen.onNode(hasScrollToNodeAction()).performScrollToNode(contains("Comparer les vitesses"))
        screen.onNodeWithText("Comparer les vitesses").performClick()
        for (text in listOf("Drone M30T", "Kévin", "Lecteur X + SSD Y", "2 transferts", "Wi-Fi")) waitFor(text)
        screen.shot("historique-3-comparaison-$look")
    }

    @Test
    fun `batterie faible annoncee une fois, retiree au branchement`() {
        RunNotifications.ensureChannels(context)
        val shown = shadowOf(context.getSystemService(NotificationManager::class.java))
        BatteryAlert.check(context, 80, false)
        assertEquals(0, shown.size())
        BatteryAlert.check(context, 12, false)
        assertEquals(1, shown.size())
        assertEquals("Batterie faible", shown.allNotifications.single().extras.getString("android.title"))
        BatteryAlert.check(context, 12, true)
        assertEquals(0, shown.size())
    }

    private fun journal(id: String, kind: String, phase: String, usb: String, source: String?, megabytesPerSecond: Int) {
        val speed = megabytesPerSecond * 1_000_000L
        val lines = mutableListOf(line(0, "start", """"kind":"$kind","title":"Essai $id",$usb"""))
        if (source != null) lines += line(1, "card", """"source":"$source"""")
        for (second in 1..60) {
            val wave = speed + (second % 7 - 3) * speed / 20
            lines += line(second * 1_000L, "sample", """"phase":"$phase","bytes":${speed * second},"speed":$wave,"thermal":0,"network":"Wi-Fi","battery":70""")
        }
        lines += line(61_000, "end", """"outcome":"VERIFIED","message":"Tout est vérifié."""")
        File(context.filesDir, "journaux").apply { mkdirs() }.let { File(it, "$id.jsonl").writeText(lines.joinToString("\n")) }
    }

    private fun line(ms: Long, event: String, data: String) = """{"t":"2026-12-29T10:00:00+01:00","ms":$ms,"event":"$event","data":{$data}}"""

    private fun waitFor(text: String) = screen.waitUntil(20_000) { screen.onAllNodes(contains(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun contains(text: String) = SemanticsMatcher("contient « $text »") { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text.replace('\u00A0', ' ') }
    }
}
