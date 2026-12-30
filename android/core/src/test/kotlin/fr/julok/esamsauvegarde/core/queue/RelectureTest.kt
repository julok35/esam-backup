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
class RelectureTest {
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

        /** Comme l'appli : ce qui a quitté Drive n'est plus retenu. */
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

    /** T1 : A coupé à moitié, session gardée ; pendant son attente, B (même contenu, empreinte connue) part. */
    @Test fun t01SessionEnAttenteEtJumeau() {
        val c = Random(1).nextBytes(200_000)
        add(hashed("ssd:A", "A.MP4", c), hashed("ssd:B", "B.MP4", c))
        fun bStarted() = "B.MP4" in started
        drive.onData += { s, b -> s.received.write(b, 0, 50_000); error(503, "backendError") }
        repeat(400) { drive.onQuestion += { _ -> if (bStarted()) null else error(503, "backendError") } }
        println(runner().run()); dump("t01"); noDouble()
    }

    /** T2 : A arrivé, vérification sans réponse ; B part. */
    @Test fun t02VerificationEnAttenteEtJumeau() {
        val c = Random(1).nextBytes(20_000)
        add(hashed("ssd:A", "A.MP4", c), hashed("ssd:B", "B.MP4", c))
        drive.onData += { s, b -> s.received.write(b); drive.finish(s); drive.getFailure = { error(503, "backendError") }; drive.status(s) }
        val t = Thread { while ("B.MP4" !in started) Thread.sleep(1); drive.getFailure = null }.apply { isDaemon = true; start() }
        println(runner().run()); dump("t02"); noDouble(); t.interrupt()
    }

    /** T3 : A reprend sa session après un redémarrage ; B, même contenu, empreinte encore inconnue. */
    @Test fun t03RepriseEtJumeauInconnu() {
        val c = Random(1).nextBytes(40_000)
        add(hashed("ssd:A", "A.MP4", c), plain("ssd:B", "B.MP4", c))
        queue.remove(setOf(2L)).single().let { b ->
            lateinit var running: QueueRunner
            drive.onData += { s, x -> s.received.write(x, 0, 10_000); running.stop(); drive.status(s) }
            running = runner(); running.run(); queue.restore(b)
        }
        slowUris += "ssd:A"
        println(runner().run()); dump("t03"); noDouble()
    }

    /** T4 : la ligne qui part apporte un fichier abîmé à une ligne en cours d'envoi. */
    @Test fun t04AbimeOublieParLaLigneRejointe() {
        val f = hashed("ssd:A", "A.MP4", Random(1).nextBytes(20_000))
        add(f)
        lateinit var running: QueueRunner
        drive.renameFailure = { running.stop(); error(403, "insufficientFilePermissions") }
        drive.onData += { s, b -> s.received.write(b.copyOf().also { it[0]++ }); drive.finish(s); drive.status(s) }
        running = runner(); println(running.run())
        println("abime connu : " + queue.state.value.items.map { it.upload.damaged.size })
        queue.add(SendPlan("Dolly", listOf(f)), elsewhere, 2)
        val once = java.util.concurrent.atomic.AtomicBoolean()
        hook = { item -> if (item.id == 2L && once.compareAndSet(false, true)) queue.retarget(root(), elsewhere) }
        val out = runner().run(); println(out); dump("t04")
        assertTrue(out.message, "abîmé" in out.message || drive.files.values.none { it.parent == ROOT && "abîmé" !in it.name })
    }

    /** Témoin de T4 : même histoire, changement de dossier avant l'envoi. */
    @Test fun t04TemoinSansEnvoiEnCours() {
        val f = hashed("ssd:A", "A.MP4", Random(1).nextBytes(20_000))
        add(f)
        lateinit var running: QueueRunner
        drive.renameFailure = { running.stop(); error(403, "insufficientFilePermissions") }
        drive.onData += { s, b -> s.received.write(b.copyOf().also { it[0]++ }); drive.finish(s); drive.status(s) }
        running = runner(); running.run()
        queue.add(SendPlan("Dolly", listOf(f)), elsewhere, 2)
        queue.retarget(root(), elsewhere)
        val out = runner().run(); println(out)
        assertTrue(out.message, "abîmé" in out.message)
    }

    /** T5 : ligne retirée, fichier abîmé que Google refuse de renommer, puis pause avant la fin de la file. */
    private fun abimeRetire(pause: Boolean) {
        add(hashed("ssd:A", "A.MP4", Random(1).nextBytes(20_000)))
        lateinit var running: QueueRunner
        drive.renameFailure = { if (pause) running.stop(); error(403, "insufficientFilePermissions") }
        drive.onData += { s, b -> queue.remove(setOf(1L)); s.received.write(b.copyOf().also { it[0]++ }); drive.finish(s); drive.status(s) }
        running = runner(); val first = running.run(); println(first)
        add(hashed("ssd:B", "B.MP4", Random(2).nextBytes(900)))
        val out = runner().run(); println(out); dump("t05 pause=$pause")
        assertTrue(drive.files.values.any { it.name == "A.MP4" })
        assertTrue(first.message + " / " + out.message, "abîmé" in first.message || "abîmé" in out.message)
    }
    @Test fun t05AbimeRetirePuisPause() = abimeRetire(true)
    @Test fun t05TemoinSansPause() = abimeRetire(false)

    private fun slowChecksum(ms: Long) {
        waitMs = 10_000
        val normal = drive.describe
        val seen = ConcurrentHashMap<String, Long>()
        drive.describe = { f ->
            val since = System.nanoTime() - seen.getOrPut(f.id) { System.nanoTime() }
            if (since < ms * 1_000_000) normal(f).replace(Regex(""","sha256Checksum":"[^"]*""""), "") else normal(f)
        }
    }

    /** T6 : comme abimePendantRetarget, mais Drive met 1,5 s à donner l'empreinte. */
    @Test fun t06AbimeRetargetEmpreinteLente() {
        slowChecksum(1_500)
        add(hashed("ssd:A", "A.MP4", Random(1).nextBytes(20_000)))
        drive.onData += { s, b ->
            queue.retarget(root(), elsewhere)
            s.received.write(b.copyOf().also { it[0]++ }); drive.finish(s); drive.status(s)
        }
        val out = runner().run(); println(out); dump("t06")
        assertTrue(out.message, drive.files.values.filter { it.parent == ROOT }.all { "abîmé" in it.name } || "abîmé" in out.message)
    }

    /** T6b : même chose, ligne simplement retirée. */
    @Test fun t06bAbimeRetireEmpreinteLente() {
        slowChecksum(1_500)
        add(hashed("ssd:A", "A.MP4", Random(1).nextBytes(20_000)))
        drive.onData += { s, b ->
            queue.remove(setOf(1L))
            s.received.write(b.copyOf().also { it[0]++ }); drive.finish(s); drive.status(s)
        }
        val out = runner().run(); println(out); dump("t06b")
        assertTrue(out.message, drive.files.values.all { "abîmé" in it.name } || "abîmé" in out.message)
    }

    /** T8 : chaque exemplaire est mis à la corbeille avant sa vérification. */
    @Test fun t08CorbeilleSansFin() {
        add(hashed("ssd:A", "A.MP4", Random(1).nextBytes(20_000)))
        val normal = drive.describe
        drive.describe = { f -> normal(f).replace("\"trashed\":false", "\"trashed\":true") }
        val out = runner().run(); println(out); dump("t08"); println("exemplaires envoyes : ${drive.files.size}")
        assertEquals(ItemStatus.FAILED, queue.state.value.items.single().status)
        assertEquals("un seul nouvel essai", 2, drive.files.size)
    }

    /** T10 : la ligne rejointe est déjà partie sans empreinte de carte ; celle qui la rejoint en a une, différente. */
    @Test fun t10EmpreinteDeCartePerdue() {
        val c = Random(1).nextBytes(20_000)
        val card = hashed("ssd:A", "A.MP4", c)
        add(card)
        sources["ssd:A"] = MemorySource(c.copyOf().also { it[5]++ })
        queue.add(SendPlan("x", listOf(card.copy(sha256 = null))), elsewhere, 2)
        val once = java.util.concurrent.atomic.AtomicBoolean()
        hook = { item -> if (item.id == 2L && once.compareAndSet(false, true)) queue.retarget(root(), elsewhere) }
        val out = runner().run(); println(out); dump("t10")
        val item = queue.state.value.items.single()
        println("attendue=${item.upload.expectedSha256?.take(6)}")
        assertTrue(out.message, item.status == ItemStatus.FAILED)
    }

    private companion object {
        const val ROOT = "dossier-annee"
        const val ELSEWHERE = "ailleurs"
    }
}
