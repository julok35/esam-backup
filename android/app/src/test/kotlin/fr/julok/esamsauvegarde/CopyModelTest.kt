/* Choix de la carte et du SSD relus par deux fils à la fois : la minuterie de l'écran, et un nouveau choix. */
package fr.julok.esamsauvegarde

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [ShadowFileCalls::class])
class CopyModelTest {
    @get:Rule
    val fresh = FreshApp()

    @Test
    fun `lecture lente commencee avant le choix du SSD, elle ne l'efface pas de l'ecran`() {
        FakeDocuments.install()
        val context: Context = RuntimeEnvironment.getApplication()
        val memory = CopyMemory(context)
        val card = FakeDocuments.tree("1234-ABCD")
        val ssd = FakeDocuments.tree("SSD1-0001")
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(card, read)
        context.contentResolver.takePersistableUriPermission(ssd, read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        memory.card = card

        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        // Le nom de la carte se lit après les deux choix : à cet instant, « pas de SSD » est déjà lu.
        val slow = object : ContextWrapper(context) {
            override fun getApplicationContext() = this
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(name, mode).also {
                if (name == "noms-supports") {
                    started.countDown()
                    resume.await(20, TimeUnit.SECONDS)
                }
            }
        }
        val before = thread { CopyModel.refresh(slow) }
        assertTrue(started.await(20, TimeUnit.SECONDS))
        memory.ssd = ssd
        val after = thread { CopyModel.refresh(context) }
        // Le fil de l'écran relit aussi : il ne doit jamais attendre une lecture lente.
        after.join(20_000)
        assertFalse("La seconde lecture attend la première", after.isAlive)
        assertTrue(CopyModel.state.value.hasSsd)
        resume.countDown()
        before.join()
        after.join()
        assertTrue("SSD choisi, mais effacé de l'écran", CopyModel.state.value.hasSsd)
    }
}
