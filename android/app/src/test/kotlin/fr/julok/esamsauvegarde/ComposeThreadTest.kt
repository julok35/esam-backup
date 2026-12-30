// Les écrans de test se redessinent sur un seul fil, comme sur le téléphone.
package fr.julok.esamsauvegarde

import android.view.View.MeasureSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * L'ancienne règle Compose reprenait un effet sur le fil qui venait de finir le travail de fond, et y redessinait
 * l'écran pendant que le fil principal le mesurait : « performMeasureAndLayout called during measure layout », de temps
 * en temps, dans n'importe quel test d'écran. La règle « v2 » rend la main au fil du test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComposeThreadTest {
    @get:Rule(order = 0)
    val fresh = FreshApp()

    @get:Rule(order = 1)
    val screen = createComposeRule()

    /** Comme les voyants de la carte et du SSD : un effet lit en arrière-plan, puis change l'écran. */
    @Test
    fun `travail de fond fini pendant une mesure, l'ecran se redessine ensuite et sur le fil du test`() {
        val working = CountDownLatch(1)
        val measuring = CountDownLatch(1)
        val resumed = CountDownLatch(1)
        var text by mutableStateOf("avant")
        var armed = false
        var resumedOn: Thread? = null
        val drawnOn = mutableSetOf<Thread>()
        screen.setContent {
            LaunchedEffect(Unit) {
                val read = withContext(Dispatchers.IO) {
                    working.countDown()
                    measuring.await(20, TimeUnit.SECONDS)
                    "après"
                }
                resumedOn = Thread.currentThread()
                text = read
                resumed.countDown()
            }
            Box(
                Modifier.layout { measurable, constraints ->
                    synchronized(drawnOn) { drawnOn += Thread.currentThread() }
                    val placeable = measurable.measure(constraints)
                    if (armed) {
                        armed = false
                        measuring.countDown()
                        // Laisse à une reprise sur l'autre fil le temps d'entrer dans cette mesure. Sans elle, l'attente expire.
                        resumed.await(500, TimeUnit.MILLISECONDS)
                    }
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                },
            ) { BasicText(text) }
        }
        screen.waitUntil(20_000) { working.count == 0L }
        // Android remesure la fenêtre : hors d'une trame, rien ne retient alors la reprise de l'effet.
        val view = (screen.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        armed = true
        view.measure(MeasureSpec.makeMeasureSpec(view.width - 10, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(view.height, MeasureSpec.EXACTLY))
        assertFalse("La fenêtre n'a pas été mesurée", armed)
        screen.waitUntil(20_000) { resumed.count == 0L }
        screen.onNodeWithText("après").assertExists()
        assertEquals(Thread.currentThread(), resumedOn)
        assertEquals(setOf(Thread.currentThread()), drawnOn)
    }

    @Test
    fun `tous les tests d'ecran prennent la regle v2`() {
        val old = Regex("""ui\.test\.junit4\.(?!v2\.)(create\w*Rule|\*)""")
        val sources = File("src/test/kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue(sources.isNotEmpty())
        assertEquals(emptyList<String>(), sources.filter { old.containsMatchIn(it.readText()) }.map { it.name })
    }
}
