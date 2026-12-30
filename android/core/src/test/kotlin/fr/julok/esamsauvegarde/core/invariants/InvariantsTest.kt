/*
 * Essais aléatoires des promesses de l'appli : « Sauvegarde terminée », « deux copies », rien d'effacé, rien en double.
 * Chaque graine fabrique une histoire complète (voir Scenario) et contrôle les invariants après chaque étape.
 *
 * En jouer davantage, ou rejouer la graine affichée par un échec (depuis android/) :
 *   ./gradlew :core:test --tests '*InvariantsTest*' --rerun -Pesam.graine=1000000 -Pesam.scenarios=20000
 *   ./gradlew :core:test --tests '*InvariantsTest*' --rerun -Pesam.graine=<graine> -Pesam.scenarios=1
 * Les scénarios avec envoi, bien plus lents, sont dix fois moins nombreux.
 */
package fr.julok.esamsauvegarde.core.invariants

import fr.julok.esamsauvegarde.core.drive.DriveClient
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import org.junit.Assert.fail
import org.junit.Test

class InvariantsTest {
    private val first: Long = System.getProperty("esam.graine")?.toLong() ?: 20_261_230
    private val count: Int = System.getProperty("esam.scenarios")?.toInt() ?: 2_000

    private fun play(count: Int, withDrive: Boolean) {
        val next = AtomicLong(first)
        val failures = ConcurrentLinkedQueue<Triple<Long, Throwable, List<String>>>()
        List(Runtime.getRuntime().availableProcessors().coerceIn(1, 8)) {
            thread {
                val http = if (withDrive) DriveClient.newHttpClient() else null
                while (true) {
                    val seed = next.getAndIncrement()
                    if (seed >= first + count) break
                    val scenario = Scenario(seed, withDrive, http)
                    var error: Throwable? = null
                    val playing = thread(isDaemon = true) {
                        try {
                            scenario.play()
                        } catch (e: Throwable) {
                            error = e
                        }
                    }
                    playing.join(FROZEN_MS)
                    if (playing.isAlive) error = AssertionError("histoire figée depuis ${FROZEN_MS / 1000} s")
                    error?.let { failures += Triple(seed, it, scenario.story.toList()) }
                    scenario.close()
                }
                http?.dispatcher?.executorService?.shutdown()
            }
        }.forEach { it.join() }
        if (failures.isEmpty()) return
        // Le récit le plus court de chaque sorte est le plus facile à comprendre.
        val kinds = failures.groupBy { (_, e, _) -> if (e is Broken) e.message.orEmpty().take(24) else e.toString() }.values.joinToString("\n\n") { same ->
            val (seed, error, story) = same.minBy { it.third.size }
            val trace = if (error is Broken) "" else error.stackTrace.take(6).joinToString("") { "    $it\n" }
            "=== ${same.size} fois, graines ${same.map { it.first }.sorted().take(6)}. Graine $seed : $error\n$trace${story.joinToString("\n")}"
        }
        fail("${failures.size} scénarios sur $count en échec.\n$kinds")
    }

    private companion object {
        /** Bien plus qu'une histoire normale, de quelques secondes : au-delà, elle ne finira jamais. Sa graine doit être dite. */
        const val FROZEN_MS = 60_000L
    }

    @Test
    fun `sauvegardes au hasard, aucune promesse fausse`() = play(count, withDrive = false)

    @Test
    fun `sauvegardes et envois au hasard, aucune promesse fausse`() = play(maxOf(1, count / 10), withDrive = true)
}
