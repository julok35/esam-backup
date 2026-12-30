package fr.julok.esamsauvegarde

import android.content.Intent
import android.widget.Button
import fr.julok.esamsauvegarde.crash.CrashActivity
import fr.julok.esamsauvegarde.crash.CrashReport
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Une panne laisse un rapport, et ce rapport passe avant l'appli à l'ouverture suivante. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CrashReportTest {
    @get:Rule
    val fresh = FreshApp()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun write(text: String) = File(app.filesDir, "panne.txt").writeText(text)

    @Test
    fun `le rapport dit la version, le fil et la cause d'origine`() {
        val report = CrashReport.describe("DefaultDispatcher-worker-1", IllegalStateException("bilan", IllegalArgumentException("Not a tree")))
        assertTrue(report, report.startsWith("ESAM Sauvegarde ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"))
        assertTrue(report, "Fil : DefaultDispatcher-worker-1" in report)
        assertTrue(report, "java.lang.IllegalStateException: bilan" in report)
        assertTrue(report, "Caused by: java.lang.IllegalArgumentException: Not a tree" in report)
    }

    @Test
    fun `sans panne, rien n'attend`() {
        assertNull(CrashReport.pending(app))
        write("  \n")
        assertNull(CrashReport.pending(app))
    }

    @Test
    fun `une panne en attente passe avant l'appli`() {
        write("rapport")
        val main = Robolectric.buildActivity(MainActivity::class.java).create().get()
        assertEquals(CrashActivity::class.java.name, shadowOf(main).nextStartedActivity.component?.className)
        assertTrue(main.isFinishing)
    }

    @Test
    fun `rouvrir l'appli efface le rapport et relance l'ecran principal`() {
        write("rapport")
        val screen = Robolectric.buildActivity(CrashActivity::class.java).setup().get()
        val buttons = ArrayList<Button>().also { found -> collect(screen.window.decorView, found) }
        assertEquals(listOf("Copier le rapport", "Rouvrir l'appli"), buttons.map { it.text.toString() })
        buttons.last().performClick()
        assertNull(CrashReport.pending(app))
        val next: Intent = shadowOf(screen).nextStartedActivity
        assertEquals(MainActivity::class.java.name, next.component?.className)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = PHONE)
    fun `l'ecran de panne s'ouvre sur ses boutons, pas au milieu du rapport`() {
        write("ligne\n".repeat(400))
        val screen = Robolectric.buildActivity(CrashActivity::class.java).setup().get()
        val buttons = ArrayList<Button>().also { found -> collect(screen.window.decorView, found) }
        val place = IntArray(2)
        for (button in buttons) {
            button.getLocationInWindow(place)
            assertTrue("${button.text} hors de vue : ${place[1]}", place[1] >= 0 && place[1] + button.height <= screen.window.decorView.height)
        }
    }

    private fun collect(view: android.view.View, found: MutableList<Button>) {
        if (view is Button) found += view
        if (view is android.view.ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i), found)
    }
}
