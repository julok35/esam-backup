// Pannes injectées à chaque opération : aucune ne doit abîmer le SSD ni faire annoncer une réussite à tort.
package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.copy.CopySettings
import fr.julok.esamsauvegarde.core.copy.TEMPORARY_SUFFIX
import fr.julok.esamsauvegarde.core.copy.ioError
import fr.julok.esamsauvegarde.core.index.INDEX_FILE_NAME
import fr.julok.esamsauvegarde.core.index.parseIndex
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class BackupFaultsTest {
    @get:Rule
    val timeout: Timeout = Timeout(120, TimeUnit.SECONDS)

    private val block = 4096
    private val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone M30T")
    private val folder = target.path.joinToString("/")

    /** Présents avant l'appli : jamais touchés. L'un porte le nom d'un fichier de la carte. */
    private val foreign = mapOf(
        "$folder/DJI_0001.MP4" to bytes(777, 50),
        "$folder/Notes.txt" to bytes(20, 51),
        "$folder/Autre.MP4$TEMPORARY_SUFFIX" to bytes(30, 52),
        "01 - Secours/2025/2025-05-01 Lili - Vif/Drone/DJI_0001.MP4" to bytes(99, 53),
    )

    private fun bytes(size: Int, seed: Int = size) = Random(seed).nextBytes(size)

    /** Une carte avec les pièges habituels : même nom dans deux dossiers, même taille, fichier vide. */
    private fun card() = FakeCard().apply {
        put("DCIM/100MEDIA/DJI_0001.MP4", bytes(block * 2 + 5, 1), 1_792_000_000_000)
        put("DCIM/101MEDIA/DJI_0001.MP4", bytes(block * 2 + 5, 2), 1_792_000_000_000)
        put("DCIM/101MEDIA/dji_0001.mp4.SRT", bytes(300, 3), 1_792_000_002_000)
        put("DCIM/101MEDIA/vide.txt", ByteArray(0), 1_792_000_003_000)
    }

    private class Scene(val card: FakeCard, val ssd: SteppedStore) {
        var clock = 1_792_100_000_000
        val operation = isoInstant(clock)
        val cancel = CancelSignal()
    }

    private fun scene() = Scene(card(), SteppedStore().apply { files.putAll(foreign) })

    private fun Scene.run(): BackupReport {
        clock += 1_000
        val prepared = PreparedBackup.prepare(card, ssd, clock)
        val listener = object : BackupListener {
            override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
            override fun log(event: String, data: Map<String, Any?>) = Unit
        }
        return BackupRunner(
            card, ssd, target, operation, cancel, listener,
            // L'index est écrit après chaque fichier : la coupure peut y tomber à chaque fois.
            now = { clock += 40_000; clock }, settings = CopySettings(bufferSize = block, bufferCount = 2, freeSpaceMargin = 0),
        ).run(prepared)
    }

    private fun Scene.checkSsd(moment: String) {
        foreign.forEach { (path, content) -> assertArrayEquals("$moment : $path modifié", content, ssd.files[path]) }
        val originals = card.files.values.map { it.bytes }
        for ((path, content) in ssd.files) {
            if (path in foreign || path.startsWith(SteppedStore.SYSTEM) || path in ssd.noted) continue
            assertTrue("$moment : $path vide, tronqué ou inconnu", originals.any { it.contentEquals(content) })
        }
        // Le mouchard : rien d'autre que du neuf ou l'index n'a été touché.
        val own = HashSet<String>()
        for ((operation, path) in ssd.changes) {
            when (operation) {
                "créer" -> assertTrue("$moment : $path existait", path !in foreign && own.add(path))
                "écrire" -> assertTrue("$moment : écriture dans $path", path in own)
                "effacer" -> assertTrue("$moment : $path effacé", path.endsWith(TEMPORARY_SUFFIX) && own.remove(path))
                "nommer" -> assertTrue("$moment : $path", path !in foreign)
                "système" -> assertTrue(path.startsWith("_systeme/"))
                else -> fail(operation)
            }
        }
    }

    private fun Scene.allSaved() = card.files.values.all { original ->
        ssd.files.any { (path, content) -> path !in foreign && !path.endsWith(TEMPORARY_SUFFIX) && content.contentEquals(original.bytes) }
    }

    private fun Scene.checkComplete(moment: String, report: BackupReport) {
        assertEquals("$moment : ${report.message} ${report.failed.map { it.name + it.reason }}", BackupStatus.COMPLETE, report.status)
        assertTrue("$moment : fichier manquant", allSaved())
        assertTrue("$moment : reste de copie", ssd.noted.isEmpty())
        assertEquals("$moment : doublon", card.files.size, ssd.files.keys.count { it !in foreign && !it.startsWith("_systeme") })
        assertEquals(moment, card.files.size, parseIndex(ssd.files.getValue("_systeme/$INDEX_FILE_NAME").decodeToString()).entries.size)
        checkSsd(moment)
    }

    /** Nombre et nom des opérations d'une sauvegarde sans panne. */
    private val operations: List<String> = scene().let { scene ->
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        scene.ssd.before = { operation, path -> seen += "$operation $path" }
        scene.checkComplete("sans panne", scene.run())
        seen.toList()
    }

    /** Refait la sauvegarde en déclenchant [fault] à chaque opération du SSD, l'une après l'autre. */
    private fun sweep(fault: Scene.() -> Unit, repair: Scene.() -> Unit) {
        assertTrue(operations.size > 50)
        for (at in operations.indices) {
            val moment = "opération ${at + 1} (${operations[at]})"
            val scene = scene()
            val count = java.util.concurrent.atomic.AtomicInteger()
            scene.ssd.before = { _, _ -> if (count.getAndIncrement() == at) scene.fault() }
            val first = try {
                scene.run()
            } catch (_: Killed) {
                null
            } catch (_: StorageException) {
                null
            }
            scene.checkSsd(moment)
            if (first?.status == BackupStatus.COMPLETE) assertTrue("$moment : annoncé à tort", scene.allSaved())
            scene.ssd.before = { _, _ -> }
            scene.repair()
            scene.checkComplete(moment, scene.run())
        }
    }

    @Test
    fun `appli tuee a chaque operation, puis relancee`() = sweep({ ssd.killed = true }, { ssd.killed = false })

    @Test
    fun `SSD debranche a chaque operation, puis rebranche`() = sweep({ ssd.plugged = false }, { ssd.plugged = true })

    @Test
    fun `carte debranchee a chaque operation, puis rebranchee`() = sweep({ card.plugged = false }, { card.plugged = true })

    @Test
    fun `erreur passagere du SSD a chaque operation`() =
        sweep({ throw ioError(StorageSide.DESTINATION, StorageProblem.IO_ERROR) }, {})

    @Test
    fun `SSD plein a chaque operation, puis place faite`() =
        sweep({ throw ioError(StorageSide.DESTINATION, StorageProblem.NO_SPACE) }, {})

    @Test
    fun `deux coupures de suite, la seconde pendant la reprise`() {
        for (first in operations.indices step 3) for (second in 0..60 step 4) {
            val scene = scene()
            for (at in listOf(first, second)) {
                val count = java.util.concurrent.atomic.AtomicInteger()
                scene.ssd.before = { _, _ -> if (count.getAndIncrement() == at) scene.ssd.killed = true }
                try {
                    scene.run()
                } catch (_: Killed) {
                    // Relancée ensuite.
                } catch (_: StorageException) {
                    // De même.
                }
                scene.ssd.before = { _, _ -> }
                scene.ssd.killed = false
                scene.checkSsd("coupures $first et $second")
            }
            scene.checkComplete("coupures $first et $second", scene.run())
        }
    }

    @Test
    fun `erreur de lecture de la carte a chaque tampon`() {
        for (path in card().files.keys) for (position in 0..block * 2 step block) {
            val scene = scene()
            var failures = 1
            scene.card.beforeRead = { read, at -> if (read == path && at >= position && failures-- > 0) throw ioError(StorageSide.SOURCE) }
            val report = scene.run()
            scene.checkComplete("$path à $position", if (report.status == BackupStatus.COMPLETE) report else scene.run())
        }
    }
}
