// Places de travail : une copie et un envoi ne vont ensemble que si c'est demandé.
package fr.julok.esamsauvegarde

import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RunHubTest {
    @get:Rule
    val fresh = FreshApp()

    @Test
    fun `envoi a cote de la copie, seulement sur demande`() {
        val app = RuntimeEnvironment.getApplication()
        val copy = checkNotNull(RunHub.start(app, RunKind.BACKUP, "Carte"))
        assertNull(RunHub.start(app, RunKind.COPY, "Autre copie", alongside = true))
        assertNull(RunHub.start(app, RunKind.QUEUE, "File"))
        val send = checkNotNull(RunHub.start(app, RunKind.QUEUE, "File", alongside = true))
        assertEquals(listOf(RunKind.BACKUP, RunKind.QUEUE), RunHub.runs.value.active.map { it.kind })

        // La fin de l'une ne touche pas à l'autre.
        copy.finish(RunOutcome.VERIFIED, "Copie finie")
        assertEquals(listOf(RunKind.QUEUE), RunHub.runs.value.active.map { it.kind })
        assertEquals("Copie finie", RunHub.runs.value.copy?.message)
        assertNull(RunHub.start(app, RunKind.BACKUP, "Carte suivante"))
        send.finish(RunOutcome.VERIFIED, "Envoi fini")
        assertNotNull(RunHub.start(app, RunKind.BACKUP, "Carte suivante")?.also { it.finish(RunOutcome.CANCELLED, "") })
    }
}
