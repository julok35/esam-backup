package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.FakeDrive
import fr.julok.esamsauvegarde.core.drive.FakeDrive.Companion.error
import fr.julok.esamsauvegarde.core.drive.FakeTokens
import fr.julok.esamsauvegarde.core.drive.MemoryJournal
import fr.julok.esamsauvegarde.core.drive.MemorySource
import fr.julok.esamsauvegarde.core.drive.UploadConfig
import fr.julok.esamsauvegarde.core.drive.UploadSource
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Essais écrits par une relecture indépendante, délais proches de ceux de l'appli : avec un contrôle toutes les 5 ms, ces défauts se cachent. */
class Relecture3Test {
    private val drive = FakeDrive()
    private val tokens = FakeTokens(drive)
    private val journal = MemoryJournal()
    private val http = DriveClient.newHttpClient()
    private val persistence = MemoryPersistence()
    private var queue = UploadQueue(persistence)
    private val sources = ConcurrentHashMap<String, MemorySource>()
    @Volatile private var hook: ((QueueItem) -> Unit)? = null
    @Volatile private var ssdPresent = true
    private val target = TargetFolder(ROOT, "2026")

    /** Fichiers dans l'ordre où leur envoi a commencé. */
    private val started: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val support = object : QueueSupport {
        override fun source(item: QueueItem): UploadSource {
            started += item.name
            hook?.invoke(item)
            val parts = item.parts.map {
                sources[it.uri] ?: throw StorageException(StorageSide.SOURCE, StorageProblem.DISCONNECTED, "absent")
            }
            val one = parts.singleOrNull() ?: return JoinedSource(item.name, parts)
            if (item.parts.single().uri !in slowUris) return one
            return object : UploadSource by one { override fun open(): fr.julok.esamsauvegarde.core.storage.ReadChannel { Thread.sleep(900); return one.open() } }
        }

        override fun isReachable(item: QueueItem) = ssdPresent
        override fun onGone(driveId: String) = queue.lose(queue.state.value.lossUnder(driveId), driveId)
    }
    private var waitMs = 60L
    private val slowUris = Collections.synchronizedSet(mutableSetOf<String>())
    private val config get() = QueueConfig(
        maxAttempts = 3, retryBaseMs = 1, retryMaxMs = 5, maxOfflineMs = 300, bigFileBytes = 50_000, pollMs = 500,
        upload = UploadConfig(
            backoffBaseMs = 1, backoffMaxMs = 5, maxStallMs = 60, checksumWaitMs = waitMs, checksumPollMs = 5,
            searchAttempts = 1, searchPauseMs = 1, bufferSize = 16 * 1024, finalAnswerTimeoutMs = 5_000,
        ),
    )

    @Before
    fun prepare() {
        drive.folders[ROOT] = FakeDrive.Folder(ROOT, "2026", "drive-1")
    }

    @After
    fun close() {
        http.dispatcher.executorService.shutdown()
        drive.close()
    }

    private fun add(vararg files: PlannedFile) = queue.add(SendPlan("Dolly", files.toList()), target, 1)

    private fun runner(coming: () -> Coming? = { null }) = QueueRunner(
        queue, support, tokens, { _, _, _ -> }, journal, config, drive.url, coming = coming,
    ) { http }

    private fun hashed(uri: String, name: String, content: ByteArray, vararg path: String): PlannedFile {
        sources[uri] = MemorySource(content)
        return PlannedFile(path.toList(), name, listOf(SourcePart(uri, content.size.toLong())), content.size.toLong(), 1_000, "video/mp4", FakeDrive.sha256(content))
    }
    private fun dump(t: String) {
        println("== $t")
        queue.state.value.items.forEach { println("  file ${it.id} ${it.name} ${it.status} dossier=${it.folderId} fileId=${it.upload.fileId} sha=${it.upload.sha256?.take(6)} pb=${it.problem}") }
        drive.files.values.forEach { println("  drive ${it.id} ${it.name} parent=${it.parent} ${FakeDrive.sha256(it.content).take(6)}") }
    }
    private fun noDouble() = assertTrue(drive.files.values.groupBy { it.parent to FakeDrive.sha256(it.content) }.values.all { it.size == 1 })

    private val elsewhere get() = TargetFolder(ELSEWHERE, "2026").also { drive.folders.getOrPut(ELSEWHERE) { FakeDrive.Folder(ELSEWHERE, "2026", "drive-1") } }
    private fun plain(uri: String, name: String, c: ByteArray, vararg path: String) = hashed(uri, name, c, *path).copy(sha256 = null)
    private fun root() = queue.state.value.folders.first { it.driveId == ROOT }.id

    private fun bad(b: ByteArray) = b.copyOf().also { it[0]++ }
    /** Faux fichiers gardant un vrai nom : ce que l'appli en sait, et ce qu'elle en dit. */
    private fun silent(): List<String> = drive.files.values.filter { "abîmé" !in it.name && FakeDrive.sha256(it.content) !in ok }.filter { f ->
        val st = queue.state.value
        val known = st.items.any { i -> i.upload.fileId == f.id && !i.status.isArrived || i.upload.attemptId == f.attempt && !i.status.isArrived || i.upload.damaged.any { it.id == f.id } } || st.loose.any { it.upload.fileId == f.id || it.upload.attemptId == f.attempt }
        !known
    }.map { it.name + "/" + it.id }
    private val ok = HashSet<String>()
    private fun show(t: String, out: Any?) { dump(t); println("  loose=" + queue.state.value.loose.map { "faux=${it.isWrong} f=${it.upload.fileId} s=${it.upload.sessionUri != null}" } + "\n  SORTIE " + out) }
    private fun later(ms: Long, what: () -> Unit) = Thread { Thread.sleep(ms); what() }.apply { isDaemon = true; start() }

    /** H1 : ligne retirée pendant l'envoi ; Drive a reçu les derniers octets et les enregistre un instant après la coupure. */
    @Test fun h1ReceptionTardive() {
        val c = Random(1).nextBytes(20_000); ok += FakeDrive.sha256(c)
        waitMs = 3_000
        add(hashed("ssd:A", "A.MP4", c, "Dolly"))
        drive.onData += { s, b ->
            queue.remove(queue.state.value.items.map { it.id }.toSet())
            later(700) { s.received.write(bad(b)); drive.finish(s) }
            Thread.sleep(100) // l'appli coupe cette demande avant toute réponse
            error(503, "backendError")
        }
        val t0 = System.nanoTime(); val out = fastRunner().run(); println("  fini en ms " + (System.nanoTime() - t0) / 1_000_000); show("h1 tout de suite", out)
        Thread.sleep(900); val again = fastRunner().run(); show("h1 second envoi", again)
        assertEquals("un seul envoi de données", 1, drive.requests.count { it.method == "PUT" && it.bodySize > 0 })
        assertEquals(emptyList<String>(), silent())
    }
    /** H2 : reçu en entier, réponse perdue ; le fichier du SSD change de contenu avant la reprise. */
    @Test fun h2SourceChangee() {
        val c = Random(1).nextBytes(20_000); val d = Random(2).nextBytes(20_000); ok += FakeDrive.sha256(c); ok += FakeDrive.sha256(d)
        add(plain("ssd:A", "A.MP4", c, "Dolly"))
        var changed = false
        drive.onData += { s, b -> s.received.write(bad(b)); drive.finish(s); error(503, "backendError") }
        repeat(400) { drive.onQuestion += { _ -> if (changed) null else error(503, "backendError") } }
        hook = { if (started.size >= 2 && !changed) { sources.getValue("ssd:A").let { it.content = d; it.modified = 2_000L }; changed = true } }
        val out = runner().run(); show("h2", out)
        assertEquals(emptyList<String>(), silent())
    }
    /** H3 : dossier jeté après l'envoi, empreinte pas encore calculée par Drive ; dossier rétabli ensuite. */
    @Test fun h3JeteSansEmpreinte() {
        val c = Random(1).nextBytes(20_000); ok += FakeDrive.sha256(c)
        add(hashed("ssd:A", "A.MP4", c, "Dolly"))
        val normal = drive.describe
        drive.describe = { f -> normal(f).let { if (drive.folders.getValue(f.parent).trashed) it.replace(Regex(",\"sha256Checksum\":\"[0-9a-f]+\""), "") else it } }
        drive.onData += { s, b -> s.received.write(bad(b)); drive.finish(s); drive.folders.getValue(s.parent).trashed = true; drive.status(s) }
        val out = runner().run()
        drive.folders.values.forEach { it.trashed = false }
        show("h3", out)
        assertEquals(emptyList<String>(), silent())
    }
    /** H4 : un premier exemplaire a déjà usé le délai ; le second n'a plus droit à aucune attente. */
    @Test fun h4DelaiPartage() {
        val c = Random(1).nextBytes(20_000); val d = Random(2).nextBytes(20_000); ok += FakeDrive.sha256(c); ok += FakeDrive.sha256(d)
        waitMs = 1_000
        add(hashed("ssd:A", "A.MP4", c, "Dolly"))
        val normal = drive.describe
        var hideA = true
        drive.describe = { f -> normal(f).let { if (hideA && f.name == "A.MP4") it.replace(Regex(",\"sha256Checksum\":\"[0-9a-f]+\""), "") else it } }
        drive.onData += { s, b -> s.received.write(b); drive.finish(s); queue.remove(setOf(1L)); drive.status(s) }
        // B ajouté pendant l'attente de A, long à lire ; A est tranché entre-temps.
        later(700) { hideA = false; slowUris += "ssd:B"; add(hashed("ssd:B", "B.MP4", d, "Dolly")) }
        drive.onData += { s, b ->
            Thread.sleep(300)
            queue.remove(queue.state.value.items.map { it.id }.toSet())
            // Session close côté Drive, fichier créé, mais pas encore trouvable pendant 600 ms (bien moins que l'attente prévue).
            s.expired = true
            later(600) { s.received.write(bad(b)); drive.finish(s) }
            error(503, "backendError")
        }
        val out = runner().run(); show("h4 fin", out); Thread.sleep(1_000)
        val again = runner().run(); show("h4 second envoi", again)
        assertEquals(emptyList<String>(), silent())
    }
    /** H5 : appli tuée après chaque écriture possible. */
    private fun killedEverywhere(t: String, scene: () -> Unit) {
        val bads = mutableListOf<String>()
        for (n in 0..40) {
            drive.files.clear(); drive.sessions.clear(); drive.onData.clear(); drive.onQuestion.clear(); drive.renameFailure = null
            drive.folders.clear(); prepare(); sources.clear(); ok.clear(); hook = null
            val p = MemoryPersistence(); queue = UploadQueue(p)
            val c = Random(1).nextBytes(20_000); ok += FakeDrive.sha256(c)
            queue.add(SendPlan("Dolly", listOf(hashed("ssd:A", "A.MP4", c, "Dolly"))), target, 1)
            scene(); p.writesLeft = n
            val first = runCatching { fastRunner().run() }
            val left = p.writesLeft; p.writesLeft = null
            queue = UploadQueue(p)
            val out = runCatching { fastRunner().run() }
            silent().takeIf { it.isNotEmpty() }?.let { bads += "n=$n $it ${out.getOrNull()?.message}" }
            if (left != null && left > 0) break
        }
        println("== $t : " + bads); assertEquals(emptyList<String>(), bads)
    }
    private fun fastRunner() = QueueRunner(queue, support, tokens, { _, _, _ -> }, journal, config.copy(pollMs = 5), drive.url) { http }
    @Test fun h5aTueeRenommageRefuse() = killedEverywhere("h5a mismatch, renommage refusé") {
        drive.renameFailure = { error(403, "insufficientFilePermissions") }
        drive.onData += { s, b -> s.received.write(bad(b)); drive.finish(s); drive.status(s) }
    }
    @Test fun h5bTueeRenommageAccepte() = killedEverywhere("h5b mismatch") {
        drive.onData += { s, b -> s.received.write(bad(b)); drive.finish(s); drive.status(s) }
    }
    @Test fun h5cTueeRetrait() = killedEverywhere("h5c retrait") {
        drive.onData += { s, b -> s.received.write(bad(b)); drive.finish(s); runCatching { queue.remove(setOf(1L)) }; drive.status(s) }
    }
    /** H8 : exemplaire sans aucune empreinte attendue. */
    @Test fun h8SansEmpreinte() {
        val c = Random(1).nextBytes(20_000); ok += FakeDrive.sha256(c)
        add(hashed("ssd:A", "A.MP4", c, "Dolly")); runner().run()
        val u = queue.state.value.items.single().upload; queue.clear()
        queue.leave(u.copy(attemptId = "x", sha256 = null, expectedSha256 = null))
        runner().run(); show("h8", null)
        assertTrue(drive.files.values.none { "abîmé" in it.name })
    }
    /** H9 : pause, puis Vider la file : que dit l'appli ? L'écran montre cette même phrase, voir `SendScreensTest`. */
    @Test fun h9PausePuisVider() {
        val c = Random(1).nextBytes(20_000); ok += FakeDrive.sha256(c)
        add(hashed("ssd:A", "A.MP4", c, "Dolly"))
        lateinit var r: QueueRunner
        drive.onData += { s, b -> s.received.write(bad(b)); drive.finish(s); r.stop(); drive.status(s) }
        r = runner(); val out = r.run(); queue.clear(); show("h9", out)
        println("  hasWork=" + queue.state.value.hasWork)
        assertTrue("l'appli ne dit rien", "n'a pas pu contrôler « A.MP4 »" in QueueRunner.damagedInDrive(emptyList(), queue.state.value.loose).orEmpty())
    }

    companion object {
        const val ROOT = "dossier-annee"
        const val ELSEWHERE = "ailleurs"
    }
}
