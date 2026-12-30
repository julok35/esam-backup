package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.Arrangement
import fr.julok.esamsauvegarde.core.drive.DamagedCopy
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveOrganizer
import fr.julok.esamsauvegarde.core.drive.FakeDrive
import fr.julok.esamsauvegarde.core.drive.FakeDrive.Companion.error
import fr.julok.esamsauvegarde.core.drive.FakeTokens
import fr.julok.esamsauvegarde.core.drive.MemoryJournal
import fr.julok.esamsauvegarde.core.drive.MemorySource
import fr.julok.esamsauvegarde.core.drive.UploadConfig
import fr.julok.esamsauvegarde.core.drive.UploadControl
import fr.julok.esamsauvegarde.core.drive.UploadSource
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.random.Random
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class QueueRunnerTest {
    private val drive = FakeDrive()
    private val tokens = FakeTokens(drive)
    private val journal = MemoryJournal()
    private val http = DriveClient.newHttpClient()
    private var persistence = MemoryPersistence()
    private var queue = UploadQueue(persistence)
    private val sources = ConcurrentHashMap<String, MemorySource>()
    @Volatile private var ssdPresent = true
    @Volatile private var unwritable = false
    private val target = TargetFolder(ROOT, "2026")

    /** Fichiers dans l'ordre où leur envoi a commencé. */
    private val started: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Appelé quand un envoi commence, avant toute lecture. */
    @Volatile private var onSource: ((QueueItem) -> Unit)? = null

    private val support = object : QueueSupport {
        override fun source(item: QueueItem): UploadSource {
            started += item.name
            onSource?.invoke(item)
            val parts = item.parts.map {
                sources[it.uri] ?: throw StorageException(StorageSide.SOURCE, StorageProblem.DISCONNECTED, "absent")
            }
            return parts.singleOrNull() ?: JoinedSource(item.name, parts)
        }

        override fun isReachable(item: QueueItem) = ssdPresent

        /** L'appli corrige d'abord ses bilans : voir `BackupMemory.goneSeen`. */
        override fun onGone(driveId: String) {
            if (unwritable) throw java.io.IOException("disque plein")
            queue.lose(queue.state.value.lossUnder(driveId), driveId)
        }
    }
    private val config = QueueConfig(
        maxAttempts = 3, retryBaseMs = 1, retryMaxMs = 5, maxOfflineMs = 300, bigFileBytes = 50_000, pollMs = 5,
        upload = UploadConfig(
            backoffBaseMs = 1, backoffMaxMs = 5, maxStallMs = 60, checksumWaitMs = 60, checksumPollMs = 5,
            searchAttempts = 1, searchPauseMs = 1, bufferSize = 16 * 1024, finalAnswerTimeoutMs = 5_000,
        ),
    )

    @Before
    fun prepare() {
        drive.folders[ROOT] = FakeDrive.Folder(ROOT, "2026", "drive-1")
    }

    @After
    fun close() {
        val written = journal.lines.joinToString("\n")
        listOf("jeton", "upload_id", "session-", "fichier-", "ssd:", "MP4", "dossier-", "drive-1", "secret").forEach {
            assertFalse("« $it » dans le journal", written.contains(it))
        }
        http.dispatcher.executorService.shutdown()
        drive.close()
    }

    private fun file(name: String, size: Int, vararg path: String): PlannedFile {
        val uri = "ssd:" + (path.toList() + name).joinToString("/")
        sources.getOrPut(uri) { MemorySource(Random(uri.hashCode()).nextBytes(size)) }
        return PlannedFile(path.toList(), name, listOf(SourcePart(uri, size.toLong())), size.toLong(), 1_000, "video/mp4")
    }

    /** Comme une copie que la carte vient de fournir : son empreinte est déjà connue. */
    private fun hashed(name: String, size: Int, vararg path: String) =
        file(name, size, *path).let { it.copy(sha256 = FakeDrive.sha256(sources.getValue(it.parts.single().uri).content)) }

    private fun add(vararg files: PlannedFile) = queue.add(SendPlan("Dolly", files.toList()), target, 1)

    private fun runner(config: QueueConfig = this.config, coming: () -> Coming? = { null }) = QueueRunner(
        queue, support, tokens, { _, _, _ -> }, journal, config, drive.url, coming = coming,
    ) { http }

    private fun statuses() = queue.state.value.items.map { it.status }

    /** Contenu de Drive sous forme « dossier/fichier ». */
    private fun remote(): Set<String> {
        fun path(id: String): String =
            if (id == ROOT) "" else if (id == ELSEWHERE) "ailleurs/" else drive.folders.getValue(id).let { path(it.parent) + it.name + "/" }
        return drive.files.values.map { path(it.parent) + it.name }.toSet()
    }

    @Test
    fun `arborescence complete envoyee et verifiee, chaque dossier cree une seule fois`() {
        add(
            file("A.MP4", 200_000, "Dolly", "Drone"), file("B.JPG", 900, "Dolly", "Drone"),
            file("C.JPG", 0, "Dolly", "Kevin"), file("D.MP4", 120_000, "Dolly"), file("E.JPG", 10, "Dolly", "Kevin"),
        )
        val outcome = runner().run()
        assertEquals(outcome.message, QueueStatus.FINISHED, outcome.status)
        assertEquals(
            setOf("Dolly/Drone/A.MP4", "Dolly/Drone/B.JPG", "Dolly/Kevin/C.JPG", "Dolly/D.MP4", "Dolly/Kevin/E.JPG"),
            remote(),
        )
        assertEquals("racine comprise", 4, drive.folders.size)
        assertTrue(statuses().all { it == ItemStatus.SENT })
        val totals = QueueTotals.of(queue.state.value.items)
        assertEquals(totals.bytes, totals.bytesArrived)
        assertEquals("100 % - 5 fichiers sur 5 - ${formatBytes(totals.bytes)} sur ${formatBytes(totals.bytes)}", totals.text)
        assertEquals(queue.state.value, persistence.saved)
    }

    @Test
    fun `relancer un dossier deja envoye n'envoie que les nouveaux fichiers`() {
        add(file("A.MP4", 5_000, "Dolly"), file("B.MP4", 6_000, "Dolly"))
        runner().run()
        add(file("A.MP4", 5_000, "Dolly"), file("B.MP4", 6_000, "Dolly"), file("C.MP4", 7_000, "Dolly"))
        runner().run()
        assertEquals(setOf("Dolly/A.MP4", "Dolly/B.MP4", "Dolly/C.MP4"), remote())
        assertEquals(3, drive.sessions.size)
        assertEquals(listOf(ItemStatus.ALREADY_THERE, ItemStatus.ALREADY_THERE, ItemStatus.SENT), statuses().drop(2))
    }

    @Test
    fun `meme contenu venu de deux SSD vers le meme dossier, envoye une seule fois`() {
        // Le premier traîne assez pour que l'autre parte à côté.
        drive.onOpen += { Thread.sleep(200); error(503, "backendError") }
        val content = Random(5).nextBytes(20_000)
        val sha256 = FakeDrive.sha256(content)
        val copies = listOf("A.MP4", "B.MP4").map { name ->
            val uri = "ssd:$name"
            sources[uri] = MemorySource(content)
            PlannedFile(listOf("Dolly"), name, listOf(SourcePart(uri, 20_000)), 20_000, 1_000, "video/mp4", sha256)
        }
        add(*copies.toTypedArray())
        runner().run()
        assertEquals(setOf(ItemStatus.SENT, ItemStatus.ALREADY_THERE), statuses().toSet())
        assertEquals("Drive le garde en double", 1, drive.files.size)
    }

    @Test
    fun `file oubliee puis meme dossier, les dossiers de Drive sont repris`() {
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        queue.clear()
        add(file("A.MP4", 5_000, "Dolly"), file("B.MP4", 10, "Dolly"))
        runner().run()
        assertEquals(2, drive.folders.size)
        assertEquals(setOf("Dolly/A.MP4", "Dolly/B.MP4"), remote())
    }

    @Test
    fun `meme nom et contenu different garde les deux fichiers`() {
        add(file("A.MP4", 5_000))
        runner().run()
        sources.getValue("ssd:A.MP4").content = Random(99).nextBytes(5_000)
        sources.getValue("ssd:A.MP4").modified = 2_000
        add(file("A.MP4", 5_000))
        runner().run()
        assertEquals(setOf("A.MP4", "A_2.MP4"), remote())
    }

    @Test
    fun `liste de Drive en plusieurs pages`() {
        drive.pageSize = 2
        val files = (1..7).map { file("P$it.JPG", 100 + it) }.toTypedArray()
        add(*files)
        runner().run()
        add(*files)
        runner().run()
        assertEquals(7, drive.files.size)
    }

    @Test
    fun `reponse perdue a la creation d'un dossier, pas de doublon`() {
        drive.losesFolderAnswers = 1
        add(file("A.MP4", 5_000, "Dolly"))
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(2, drive.folders.size)
        assertEquals(setOf("Dolly/A.MP4"), remote())
    }

    @Test
    fun `dossier mis a la corbeille entre deux envois, recree`() {
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        drive.folders.values.single { it.name == "Dolly" }.trashed = true
        add(file("B.MP4", 5_000, "Dolly"))
        runner().run()
        assertEquals(2, drive.folders.values.count { it.name == "Dolly" })
        val sent = drive.files.values.last()
        assertFalse(drive.folders.getValue(sent.parent).trashed)
        assertEquals("A n'est plus compté", listOf("B.MP4"), queue.state.value.items.map { it.name })
    }

    @Test
    fun `dossier de l'annee a la corbeille, tout ce qui y etait arrive ne compte plus, a tous les niveaux`() {
        drive.folders[ELSEWHERE] = FakeDrive.Folder(ELSEWHERE, "2025", "drive-1")
        queue.add(SendPlan("Max", listOf(file("Z.MP4", 700, "Max"))), TargetFolder(ELSEWHERE, "2025"), 1)
        add(file("A.MP4", 5_000, "Dolly", "Drone"), file("B.MP4", 5_000))
        runner().run()
        drive.folders.getValue(ROOT).trashed = true
        add(file("C.MP4", 5_000, "Dolly"))
        val outcome = runner().run()
        assertTrue(outcome.message, outcome.message.contains("ne compte plus comme copie. Ne formatez pas sa carte"))
        assertEquals("l'autre dossier garde les siens", listOf("Z.MP4" to ItemStatus.SENT, "C.MP4" to ItemStatus.PENDING), queue.state.value.items.map { it.name to it.status })

        // Sorti de la corbeille, puis renvoyé : reconnu à sa place, compté de nouveau sans transfert.
        drive.folders.getValue(ROOT).trashed = false
        val files = drive.files.size
        queue.updateSettings { it.copy(blockedBy = null) }
        add(file("A.MP4", 5_000, "Dolly", "Drone"))
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals("seul C est transféré", files + 1, drive.files.size)
        assertEquals(ItemStatus.ALREADY_THERE, statuses().last())
    }

    @Test
    fun `dossier ferme, ce qui y est arrive garde son compte, introuvable il ne compte plus`() {
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        add(file("B.MP4", 5_000, "Dolly"))
        drive.folders.getValue(ROOT).open = false
        queue.update(queue.state.value.folders.single { it.parentId != null }.copy(driveId = null))
        assertEquals(QueueStatus.BLOCKED, runner().run().status)
        assertEquals(listOf(ItemStatus.SENT, ItemStatus.PENDING), statuses())
        drive.lost += ROOT
        queue.updateSettings { it.copy(blockedBy = null) }
        assertEquals(QueueStatus.BLOCKED, runner().run().status)
        assertEquals(listOf(ItemStatus.PENDING), statuses())
    }

    @Test
    fun `acces perdu puis rendu, compte de nouveau apres un envoi verifie, sans double`() {
        for (cleared in listOf(false, true)) {
            add(file("A.MP4", 5_000, "Dolly"), file("B.MP4", 6_000, "Dolly"))
            runner().run()
            if (cleared) queue.clear()
            drive.lost += ROOT
            add(file("C$cleared.MP4", 700, "Dolly"))
            assertEquals(QueueStatus.BLOCKED, runner().run().status)
            assertEquals(listOf(ItemStatus.PENDING), statuses())
            assertTrue("rien ne reste retenu", queue.state.value.past.isEmpty())
            drive.lost -= ROOT
            val files = drive.files.size
            queue.updateSettings { it.copy(blockedBy = null) }
            add(file("A.MP4", 5_000, "Dolly"), file("B.MP4", 6_000, "Dolly"))
            assertEquals(QueueStatus.FINISHED, runner().run().status)
            assertEquals("seul C est transféré", files + 1, drive.files.size)
            assertEquals(listOf(ItemStatus.SENT, ItemStatus.ALREADY_THERE, ItemStatus.ALREADY_THERE), statuses())
        }
    }

    @Test
    fun `intervention supprimee, seuls ses fichiers ne comptent plus`() {
        add(file("A.MP4", 5_000, "Dolly", "Drone"), file("B.MP4", 6_000, "Max"))
        runner().run()
        drive.lost += drive.folders.values.single { it.name == "Dolly" }.id
        add(file("C.MP4", 700, "Dolly", "Drone"))
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(listOf("B.MP4", "C.MP4"), queue.state.value.items.map { it.name })
    }

    @Test
    fun `panne, jeton ou droit refuse, rien n'est decompte`() {
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        queue.clear()
        add(file("B.MP4", 5_000, "Dolly"))
        runner().run()
        val before = queue.state.value.lossUnder(ROOT).hashes
        assertEquals(2, before.size)
        for ((code, reason) in listOf(401 to "authError", 403 to "insufficientFilePermissions", 403 to "rateLimitExceeded", 408 to "x", 429 to "x", 500 to "x", 503 to "backendError")) {
            drive.getFailure = { error(code, reason) }
            add(file("C$code$reason.MP4", 700, "Dolly"))
            runner().run()
            assertEquals("$code $reason", before, queue.state.value.lossUnder(ROOT).hashes)
            queue.updateSettings { it.copy(blockedBy = null) }
        }
    }

    @Test
    fun `file videe, ce qui etait arrive est retenu puis decompte avec son dossier, a tous les niveaux`() {
        add(file("A.MP4", 5_000, "Dolly", "Drone"), file("B.MP4", 6_000, "Max"))
        runner().run()
        val hashes = queue.state.value.items.map { it.upload.sha256!! }
        val dolly = drive.folders.values.single { it.name == "Dolly" }.id
        val fileId = queue.state.value.items.last().upload.fileId!!
        queue.clear()
        assertTrue(queue.state.value.items.isEmpty())
        queue = UploadQueue(persistence)
        val state = queue.state.value
        assertEquals("relu après une coupure", hashes.toSet(), state.lossUnder(ROOT).hashes)
        assertEquals(setOf(hashes[0]), state.lossUnder(dolly).hashes)
        assertEquals("le fichier lui-même", setOf(hashes[1]), state.lossUnder(fileId).hashes)
        assertEquals(2, state.arrivedIn(ROOT))
        assertTrue(state.lossUnder(ELSEWHERE).isEmpty)

        drive.folders.getValue(ROOT).trashed = true
        add(file("C.MP4", 700, "Dolly"))
        val outcome = runner().run()
        assertTrue(outcome.message, "2 fichiers y sont déjà arrivés et ne comptent plus comme copie. Ne formatez pas leur carte." in outcome.message)
        assertTrue(queue.state.value.past.isEmpty())
    }

    @Test
    fun `retire, arrive, puis dossier perdu, l'annulation ne le compte pas comme envoye`() {
        add(file("A.MP4", 5_000, "Dolly"))
        val item = queue.remove(setOf(queue.state.value.items.single().id)).single()
        queue.update(queue.state.value.folders.last().copy(driveId = "dolly"))
        queue.modify(item.id) { it.copy(status = ItemStatus.SENT, upload = it.upload.copy(fileId = "a", sha256 = "ab")) }
        support.onGone(ROOT)
        assertTrue(queue.restore(item))
        assertEquals(listOf(ItemStatus.PENDING), statuses())
        assertEquals(null, queue.state.value.items.single().upload.fileId)
    }

    @Test
    fun `dossier perdu ou file videe, l'exemplaire abime et l'arrivee passee sont retenus tous les deux`() {
        fun arrive(id: String) {
            add(file("$id.MP4", 5_000, id))
            queue.update(queue.state.value.folders.last().copy(driveId = "dossier $id"))
            queue.modify(queue.state.value.items.last().id) {
                it.copy(status = ItemStatus.SENT, upload = it.upload.copy(fileId = id, sha256 = id, damaged = listOf(DamagedCopy("faux $id", "$id.MP4"))))
            }
        }
        fun wrong() = queue.state.value.loose.filter { it.isWrong }.mapTo(HashSet()) { it.upload.fileId }
        arrive("Dolly")
        arrive("Rex")
        support.onGone("dossier Dolly")
        assertEquals(setOf<String?>("faux Dolly"), wrong())
        queue.clear()
        assertEquals(setOf<String?>("faux Dolly", "faux Rex"), wrong())
        assertEquals(setOf("Rex"), queue.state.value.past.mapTo(HashSet()) { it.sha256 })
        assertEquals("relu apres fermeture", queue.state.value, UploadQueue(persistence).state.value)
    }

    @Test
    fun `ligne arrivee retiree seule, retenue aussi, et file impossible a vider laissee entiere`() {
        add(file("A.MP4", 5_000, "Dolly"), file("B.MP4", 6_000, "Dolly"))
        runner().run()
        val (first, second) = queue.state.value.items
        queue.remove(setOf(first.id))
        assertEquals(setOf(first.upload.sha256, second.upload.sha256), queue.state.value.lossUnder(ROOT).hashes)
        persistence.broken = true
        assertTrue(runCatching { queue.clear() }.isFailure)
        persistence.broken = false
        assertEquals("rien d'oublié à moitié", listOf(second.id), queue.state.value.items.map { it.id })
        assertEquals(queue.state.value, UploadQueue(persistence).state.value)
    }

    @Test
    fun `corbeille impossible a noter, l'envoi s'arrete sans rien promettre`() {
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        drive.folders.getValue(ROOT).trashed = true
        add(file("B.MP4", 5_000, "Dolly"))
        unwritable = true
        val outcome = runner().run()
        assertEquals(QueueStatus.BLOCKED, outcome.status)
        assertTrue(outcome.message, outcome.message.contains("Libérez de la place"))
    }

    @Test
    fun `dossier d'arrivee a la corbeille, tout s'arrete avec une explication`() {
        drive.folders.getValue(ROOT).trashed = true
        add(file("A.MP4", 5_000), file("B.MP4", 5_000))
        val outcome = runner().run()
        assertEquals(QueueStatus.BLOCKED, outcome.status)
        assertTrue(outcome.message, outcome.message.contains("corbeille"))
        // Un autre dossier ne servirait qu'aux envois suivants : ceux-ci garderaient l'ancien.
        assertFalse(outcome.message, outcome.message.contains("hoisissez-en un autre"))
        assertTrue(statuses().all { it == ItemStatus.PENDING })
    }

    private fun sourceOf(name: String) = sources.entries.single { it.key.endsWith("/$name") }.value

    @Test
    fun `dossier d'arrivee perdu puis change, la file continue dans le nouveau sans doublon`() {
        // Un ancien envoi a déjà créé la même intervention dans le nouveau dossier.
        drive.folders[ELSEWHERE] = FakeDrive.Folder(ELSEWHERE, "2026", "drive-1")
        drive.folders["deja"] = FakeDrive.Folder("deja", "Dolly", ELSEWHERE)
        val files = arrayOf(file("A.MP4", 5_000, "Dolly", "Drone"), file("B.MP4", 200_000, "Dolly", "Drone"), file("C.JPG", 700, "Dolly"))
        val batch = add(files[0])
        runner().run()
        queue.add(SendPlan("Dolly", listOf(files[1])), target, 1, batch)
        lateinit var running: QueueRunner
        drive.onData += { session, body ->
            // Une partie arrive, puis tout s'arrête.
            session.received.write(body, 0, 100_000)
            running.stop()
            drive.status(session)
        }
        running = runner()
        running.run()
        queue.add(SendPlan("Dolly", listOf(files[2])), target, 1, batch)
        drive.folders.getValue(ROOT).trashed = true
        assertEquals(QueueStatus.BLOCKED, runner().run().status)
        queue.updateSettings { it.copy(blockedBy = "Le dossier d'arrivée est introuvable") }
        assertTrue(queue.state.value.settings.needsAnotherFolder)

        val before = queue.state.value
        val left = before.items.filter { !it.status.isArrived }
        assertEquals("A est à la corbeille avec son dossier : plus compté", listOf("B.MP4", "C.JPG"), before.items.map { it.name })
        val root = before.folders.single { it.parentId == null }
        assertEquals(left, before.leftUnder(root.id))
        assertEquals("même dossier, rétabli : rien ne change", emptySet<Long>(), queue.retarget(root.id, target))
        assertEquals(before, queue.state.value)
        assertEquals(left.map { it.id }.toSet(), queue.retarget(root.id, TargetFolder(ELSEWHERE, "2026")))
        assertEquals("enregistré en entier", queue.state.value, persistence.saved)
        queue.state.value.items.filter { it.id in left.map { l -> l.id } }.forEach {
            assertEquals(0L, it.confirmedBytes)
            assertEquals(null, it.upload.sessionUri)
        }
        val opens = sourceOf("B.MP4").opens
        queue = UploadQueue(persistence)
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals("lu pour l'envoi, sans nouvelle empreinte", opens + 1, sourceOf("B.MP4").opens)
        // Commencé dans l'ancien dossier, B n'y est pas fini : il irait à la corbeille.
        assertEquals(setOf("Dolly/Drone/A.MP4", "ailleurs/Dolly/Drone/B.MP4", "ailleurs/Dolly/C.JPG"), remote())
        assertEquals("deja", drive.folders.getValue(drive.files.getValue(queue.state.value.items[0].upload.fileId!!).parent).parent)
        assertEquals(1, drive.folders.values.count { it.parent == ELSEWHERE })
        assertTrue(statuses().all { it == ItemStatus.SENT })
        assertEquals(listOf(batch!!.id), queue.state.value.items.map { it.batchId }.distinct())
        assertTrue(drive.requests.none { it.method == "DELETE" })
    }

    @Test
    fun `dossier change pendant un envoi, l'ancienne session n'est jamais reprise`() {
        drive.folders[ELSEWHERE] = FakeDrive.Folder(ELSEWHERE, "2026", "drive-1")
        add(file("A.MP4", 200_000, "Dolly"))
        drive.onData += { session, body ->
            queue.retarget(queue.state.value.folders.first().id, TargetFolder(ELSEWHERE, "2026"))
            session.received.write(body)
            drive.finish(session)
            drive.status(session)
        }
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        val item = queue.state.value.items.single()
        assertEquals(ItemStatus.SENT, item.status)
        assertTrue("${remote()}", "ailleurs/Dolly/A.MP4" in remote())
        assertEquals("compté là où il est", ELSEWHERE, drive.folders.getValue(drive.files.getValue(item.upload.fileId!!).parent).parent)
    }

    @Test
    fun `ailleurs puis retour au meme dossier pendant un envoi, un seul exemplaire`() {
        drive.folders[ELSEWHERE] = FakeDrive.Folder(ELSEWHERE, "2026", "drive-1")
        add(file("A.MP4", 200_000, "Dolly"))
        drive.onData += { session, body ->
            queue.retarget(queue.state.value.folders.first().id, TargetFolder(ELSEWHERE, "2026"))
            queue.retarget(queue.state.value.folders.first { it.driveId == ELSEWHERE }.id, TargetFolder(ROOT, "2026"))
            session.received.write(body)
            drive.finish(session)
            drive.status(session)
        }
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(setOf("Dolly/A.MP4"), remote())
        assertEquals(1, drive.files.size)
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    @Test
    fun `ailleurs puis retour, l'envoi coupe entre les deux apres son dernier octet, un seul exemplaire`() {
        drive.folders[ELSEWHERE] = FakeDrive.Folder(ELSEWHERE, "2026", "drive-1")
        add(file("A.MP4", 200_000, "Dolly"))
        drive.onData += { session, body ->
            queue.retarget(queue.state.value.folders.first().id, TargetFolder(ELSEWHERE, "2026"))
            // Dix contrôles de la file : l'envoi est coupé, mais Drive finit d'enregistrer ce qu'il a reçu.
            Thread.sleep(50)
            queue.retarget(queue.state.value.folders.first { it.driveId == ELSEWHERE }.id, TargetFolder(ROOT, "2026"))
            session.received.write(body)
            drive.finish(session)
            drive.status(session)
        }
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(setOf("Dolly/A.MP4"), remote())
        assertEquals(1, drive.files.size)
        assertEquals("reconnu, pas renvoyé", listOf(ItemStatus.ALREADY_THERE), statuses())
    }

    @Test
    fun `dossier d'arrivee perdu, le danger des fichiers deja arrives est dit`() {
        add(file("A.MP4", 5_000, "Dolly"), file("B.MP4", 6_000))
        runner().run()
        add(file("C.MP4", 7_000))
        drive.lost += ROOT
        val missing = runner().run().message
        assertTrue(missing, "supprimé, ou votre accès retiré" in missing && "\n2 fichiers y étaient déjà arrivés et ne comptent plus comme copie. Ne formatez pas leur carte.\n" in missing)
        // Rendu, puis jeté : les mêmes fichiers comptent de nouveau après un envoi vérifié.
        drive.lost -= ROOT
        queue.clear()
        add(file("A.MP4", 5_000, "Dolly"), file("B.MP4", 6_000))
        runner().run()
        drive.folders.getValue(ROOT).trashed = true
        add(file("C.MP4", 7_000))
        val trashed = runner().run().message
        assertTrue(trashed, "2 fichiers y sont déjà arrivés et ne comptent plus comme copie. Ne formatez pas leur carte.\nSortez-le de la corbeille avant 30 jours, puis reprenez l'envoi." in trashed)
        // Reprise sans rien changer : ils ne sont plus comptés, mais la consigne reste.
        val again = runner().run().message
        assertTrue(again, "Les fichiers qui y sont déjà arrivés ne comptent plus comme copie. Ne formatez pas leur carte." in again)
        listOf(trashed, missing).forEach { assertTrue(it, QueueSettings(blockedBy = it).needsAnotherFolder) }
    }

    @Test
    fun `droit d'ecriture retire apres un premier envoi, tout s'arrete au lieu d'echouer fichier par fichier`() {
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        drive.folders.getValue(ROOT).open = false
        add(file("B.MP4", 6_000, "Dolly"), file("C.MP4", 7_000, "Dolly"))
        val outcome = runner().run()
        assertEquals(QueueStatus.BLOCKED, outcome.status)
        assertTrue(outcome.message, QueueSettings(blockedBy = outcome.message).needsAnotherFolder)
        assertEquals(listOf(ItemStatus.SENT, ItemStatus.PENDING, ItemStatus.PENDING), statuses())
    }

    @Test
    fun `deux dossiers designes, seul celui qui bloque change`() {
        drive.folders[ELSEWHERE] = FakeDrive.Folder(ELSEWHERE, "2026", "drive-1")
        drive.folders["2025"] = FakeDrive.Folder("2025", "2025", "drive-1")
        add(file("A.MP4", 5_000, "Dolly"))
        queue.add(SendPlan("Max", listOf(file("B.MP4", 6_000, "Max"))), TargetFolder("2025", "2025"), 2)
        queue.retarget(queue.state.value.folders.first { it.driveId == ROOT }.id, TargetFolder(ELSEWHERE, "2026"))
        assertEquals(listOf("2026 / Dolly", "2025 / Max"), queue.state.value.items.map { it.location })
        assertEquals(listOf(ELSEWHERE, "2025"), queue.state.value.items.map { queue.state.value.pathOf(it.folderId).first().driveId })
    }

    /** Un favori peut être l'intervention elle-même, ailleurs que dans le dossier de l'année. */
    @Test
    fun `nouvelle arrivee dans l'intervention elle-meme, elle n'est pas recreee dedans`() {
        drive.folders[ELSEWHERE] = FakeDrive.Folder(ELSEWHERE, "Dolly", "drive-1")
        add(file("A.MP4", 5_000, "Dolly", "Drone"), file("B.MP4", 6_000, "Dolly"))
        queue.retarget(queue.state.value.folders.first().id, TargetFolder(ELSEWHERE, "Dolly"), withoutTop = true)
        assertEquals(listOf("Dolly / Drone", "Dolly"), queue.state.value.items.map { it.location })
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(setOf("ailleurs/Drone/A.MP4", "ailleurs/B.MP4"), remote())
    }

    @Test
    fun `un fichier absent du SSD ne bloque pas les suivants`() {
        add(file("A.MP4", 5_000), file("B.MP4", 5_000), file("C.MP4", 5_000))
        sources.remove("ssd:B.MP4")
        val outcome = runner().run()
        assertEquals(QueueStatus.FINISHED, outcome.status)
        assertEquals(listOf(ItemStatus.SENT, ItemStatus.FAILED, ItemStatus.SENT), statuses())
        assertEquals("Fichier introuvable sur le SSD.", queue.state.value.items[1].problem)
        assertEquals(1, QueueTotals.of(queue.state.value.items).filesFailed)
        // Le fichier revient : un appui suffit.
        file("B.MP4", 5_000)
        queue.retry()
        runner().run()
        assertTrue(statuses().all { it == ItemStatus.SENT })
        assertEquals(3, drive.files.size)
    }

    @Test
    fun `refus passager de Google repris au dernier passage`() {
        val lastPass = { synchronized(journal.lines) { journal.lines.any { it.startsWith("queue_last_pass") } } }
        drive.getFailure = {
            if (lastPass()) drive.getFailure = null
            error(503, "backendError")
        }
        add(file("A.MP4", 5_000))
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(1, drive.files.size)
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    @Test
    fun `essais epuises, un dernier passage puis l'echec est annonce`() {
        drive.describe = { """{"id":"${it.id}","name":"${it.name}","mimeType":"video/mp4","size":"${it.content.size}"}""" }
        add(file("A.MP4", 5_000))
        val outcome = runner().run()
        assertEquals(QueueStatus.FINISHED, outcome.status)
        assertTrue(outcome.message, outcome.message.contains("1 en échec"))
        val item = queue.state.value.items.single()
        assertEquals(ItemStatus.FAILED, item.status)
        assertTrue(item.lastPassDone)
        assertEquals("Un seul envoi, revérifié ensuite", 1, drive.files.size)
    }

    @Test
    fun `vol incomplet dans Drive, la camera manquante est nommee`() {
        val names = listOf("DJI_20261018140321_0012_W.MP4", "DJI_20261018140321_0012_Z.MP4", "DJI_20261018140321_0012_W.SRT")
        add(*names.map { file(it, 5_000) }.toTypedArray())
        sources.remove("ssd:${names[1]}")
        val outcome = runner().run()
        assertEquals(QueueStatus.FINISHED, outcome.status)
        assertTrue(outcome.message, outcome.message.contains("Vol 0012 du 18/10/2026 à 14 h 03 : il manque ${names[1]}"))
        assertFalse(outcome.message, outcome.message.contains(names[0]))
    }

    @Test
    fun `beaucoup de vols incomplets, la phrase reste courte`() {
        add(*(1..5).map { file("DJI_20261018140321_000${it}_W.MP4", 100) }.toTypedArray())
        sources.clear()
        val message = runner().run().message
        assertEquals(message, 3, Regex("il manque").findAll(message).count())
        assertTrue(message, message.contains("2 autre(s) vol(s)"))
    }

    @Test
    fun `SSD debranche, la file s'arrete et reprend sans rien renvoyer de termine`() {
        add(file("A.MP4", 5_000), file("B.MP4", 400_000))
        sources.getValue("ssd:B.MP4").apply {
            unplugAt = 200_000
            beforeUnplug = { ssdPresent = false }
        }
        val outcome = runner().run()
        assertEquals(QueueStatus.SSD_LOST, outcome.status)
        assertFalse(ItemStatus.FAILED in statuses())
        ssdPresent = true
        sources.getValue("ssd:B.MP4").apply {
            unplugAt = null
            unplugged = false
        }
        // L'appli a été fermée entre-temps : tout vient de l'enregistrement.
        queue = UploadQueue(MemoryPersistence(persistence.saved))
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(2, drive.files.size)
        assertArrayEquals(sources.getValue("ssd:B.MP4").content, drive.files.values.single { it.name == "B.MP4" }.content)
    }

    @Test
    fun `Drive plein, la file s'arrete au lieu d'insister`() {
        repeat(9) { drive.onOpen += { error(403, "storageQuotaExceeded") } }
        add(file("A.MP4", 5_000), file("B.MP4", 5_000), file("C.MP4", 5_000))
        val outcome = runner().run()
        assertEquals(QueueStatus.BLOCKED, outcome.status)
        assertTrue(outcome.message, outcome.message.startsWith("Drive plein"))
        assertTrue(statuses().all { it == ItemStatus.PENDING })
        drive.onOpen.clear()
        assertEquals(QueueStatus.FINISHED, runner().run().status)
    }

    @Test
    fun `sans reseau, aucun fichier n'est declare en echec`() {
        add(file("A.MP4", 5_000))
        val url = drive.url
        drive.close()
        val outcome = QueueRunner(queue, support, tokens, { _, _, _ -> }, journal, config, url) { http }.run()
        assertEquals(QueueStatus.OFFLINE, outcome.status)
        assertEquals(0, queue.state.value.items.single().attempts)
        assertEquals(ItemStatus.PENDING, statuses().single())
    }

    @Test
    fun `arret demande puis reprise au dernier octet confirme`() {
        add(file("A.MP4", 400_000))
        val runner = runner()
        drive.onData += { session, body ->
            session.received.write(body, 0, 150_000)
            thread { runner.stop() }
            Thread.sleep(50)
            drive.status(session)
        }
        assertEquals(QueueStatus.STOPPED, runner.run().status)
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(1, drive.sessions.size)
        assertEquals(setOf("A.MP4"), remote())
    }

    @Test
    fun `fichier retire de la file pendant son envoi`() {
        add(file("A.MP4", 400_000), file("B.MP4", 100))
        drive.onData += { session, _ ->
            queue.remove(queue.state.value.items.filter { it.name == session.name }.map { it.id }.toSet())
            Thread.sleep(50)
            drive.status(session)
        }
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(1, queue.state.value.items.size)
        assertEquals(1, drive.files.size)
    }

    /** Arrivé sans que l'appli le sache, puis le dossier part à la corbeille et la session expire. */
    private fun arrivedUnseenThenTrashed(vararg path: String): String {
        add(file("A.MP4", 400_000, *path))
        lateinit var runner: QueueRunner
        drive.onData += { session, body ->
            session.received.write(body)
            drive.finish(session)
            runner.stop()
            FakeDrive.lostAnswer()
        }
        runner = runner()
        assertEquals(QueueStatus.STOPPED, runner.run().status)
        assertEquals(1, drive.files.size)
        val expire: (FakeDrive.Session) -> MockResponse? = { it.expired = true; null }
        drive.onQuestion += expire
        return drive.files.values.single().parent
    }

    @Test
    fun `session perdue et dossier a la corbeille, rien n'est renvoye dans la corbeille`() {
        arrivedUnseenThenTrashed()
        drive.folders.getValue(ROOT).trashed = true
        val outcome = runner().run()
        assertEquals(QueueStatus.BLOCKED, outcome.status)
        assertTrue(outcome.message, "corbeille" in outcome.message)
        assertEquals("aucun double", 1, drive.files.size)
        assertEquals(1, drive.sessions.size)
        assertEquals(listOf(ItemStatus.PENDING), statuses())
    }

    @Test
    fun `session perdue et intervention a la corbeille, elle est recreee et le fichier y arrive`() {
        val old = arrivedUnseenThenTrashed("Dolly")
        drive.folders.getValue(old).trashed = true
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(1, drive.files.values.count { it.parent == old })
        assertEquals(1, drive.files.values.count { it.parent != old })
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    /** Le vrai délai de l'appli : l'arrêt d'un envoi retiré ou déplacé peut attendre jusque-là. */
    private val slow = config.copy(pollMs = 500)

    /** Garde l'exécution ouverte pendant [ms], comme une copie encore en cours. */
    private fun openFor(ms: Long): () -> Coming? {
        val until = System.nanoTime() + ms * 1_000_000
        return { if (System.nanoTime() < until) Coming(1, 1) else null }
    }

    private fun elsewhere() = TargetFolder(ELSEWHERE, "2026").also { drive.folders[ELSEWHERE] = FakeDrive.Folder(ELSEWHERE, "2026", "drive-1") }

    @Test
    fun `retrait pendant la preparation, envoi fini quand meme, puis annule, un seul exemplaire`() {
        add(hashed("A.JPG", 20_000))
        val once = AtomicBoolean()
        onSource = { item ->
            if (once.compareAndSet(false, true)) {
                val gone = queue.remove(setOf(item.id)).single()
                thread { Thread.sleep(1_500); queue.restore(gone) }
            }
        }
        runner(slow, openFor(3_000)).run()
        assertEquals(1, drive.files.size)
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    @Test
    fun `retrait annule pendant la verification, le fichier envoye garde son adresse dans Drive`() {
        add(hashed("A.JPG", 20_000))
        val once = AtomicBoolean()
        val gone = AtomicReference<QueueItem>()
        onSource = { item -> if (once.compareAndSet(false, true)) gone.set(queue.remove(setOf(item.id)).single()) }
        val normal = drive.describe
        drive.describe = { file -> gone.getAndSet(null)?.let(queue::restore); normal(file) }
        runner(slow).run()
        assertEquals(1, drive.files.size)
        assertEquals(listOf(ItemStatus.SENT), statuses())
        assertEquals(drive.files.keys.single(), queue.state.value.items.single().upload.fileId)
    }

    @Test
    fun `dossier change pendant l'envoi d'un fichier abime, l'exemplaire faux perd son nom`() {
        val elsewhere = elsewhere()
        add(hashed("A.MP4", 20_000))
        drive.onData += { session, body ->
            queue.retarget(queue.state.value.folders.first().id, elsewhere)
            session.received.write(body.copyOf().also { it[0]++ })
            drive.finish(session)
            drive.status(session)
        }
        runner(slow).run()
        assertTrue("${remote()}", drive.files.values.filter { it.parent == ROOT }.all { "abîmé" in it.name })
        assertTrue("${remote()}", "ailleurs/A.MP4" in remote())
    }

    @Test
    fun `fichier abime laisse dans un dossier a la corbeille, il perd quand meme son nom`() {
        val elsewhere = elsewhere()
        add(hashed("A.MP4", 20_000))
        drive.onData += { session, body ->
            session.received.write(body.copyOf().also { it[0]++ })
            drive.finish(session)
            drive.folders.getValue(ROOT).trashed = true
            queue.retarget(queue.state.value.folders.first().id, elsewhere)
            drive.status(session)
        }
        runner(slow).run()
        assertTrue("${drive.files.values.map { it.name }}", drive.files.values.filter { it.parent == ROOT }.all { "abîmé" in it.name })
        assertTrue("ailleurs/A.MP4" in remote())
        assertTrue(queue.state.value.loose.isEmpty())
    }

    @Test
    fun `fichier retire pendant un envoi abime que Google refuse de renommer, le message le dit`() {
        add(hashed("A.MP4", 20_000))
        drive.renameFailure = { error(403, "insufficientFilePermissions") }
        drive.onData += { session, body ->
            queue.remove(setOf(queue.state.value.items.single().id))
            session.received.write(body.copyOf().also { it[0]++ })
            drive.finish(session)
            drive.status(session)
        }
        val message = runner(slow).run().message
        assertTrue(message, "« A.MP4 » est abîmé" in message)
    }

    @Test
    fun `ailleurs, la ligne d'un fichier deja prevu la-bas le rejoint, un seul envoi`() {
        val elsewhere = elsewhere()
        val same = file("A.MP4", 20_000, "Dolly")
        add(same)
        queue.add(SendPlan("Dolly", listOf(same)), elsewhere, 2)
        queue.retarget(queue.state.value.folders.first { it.driveId == ROOT }.id, elsewhere)
        assertEquals(queue.state.value, persistence.saved)
        val message = runner().run().message
        assertEquals(setOf("ailleurs/Dolly/A.MP4"), remote())
        assertEquals(1, drive.files.size)
        assertTrue(message, "1 fichier(s)" in message)
        assertEquals("le plus recent des deux envois", 2L, queue.state.value.items.single().batchId)
    }

    /** L'ajout refuse les doubles : ces lignes viennent d'un envoi déjà arrivé, remis en attente. */
    @Test
    fun `ailleurs, trois lignes du meme fichier n'en font qu'une, sans oublier d'exemplaire abime`() {
        val elsewhere = elsewhere()
        val same = file("A.MP4", 20_000, "Dolly")
        fun double(there: Boolean) {
            queue = UploadQueue(MemoryPersistence().also { persistence = it })
            add(same)
            val first = queue.state.value.items.single().id
            queue.modify(first) { it.copy(status = ItemStatus.SENT) }
            queue.add(SendPlan("Dolly", listOf(same)), TargetFolder(ROOT, "2026"), 2)
            if (there) queue.add(SendPlan("Dolly", listOf(same)), elsewhere, 3)
            queue.state.value.items.forEach { item ->
                queue.modify(item.id) { it.copy(status = ItemStatus.PENDING, upload = it.upload.copy(damaged = listOf(DamagedCopy("faux${item.id}", "A.MP4")))) }
            }
            queue.retarget(queue.state.value.folders.first { it.driveId == ROOT }.id, elsewhere)
        }
        for (there in listOf(true, false)) {
            double(there)
            val left = queue.state.value.items.single()
            assertEquals(if (there) setOf("faux1", "faux2", "faux3") else setOf("faux1", "faux2"), left.upload.damaged.map { it.id }.toSet())
            assertEquals(if (there) 3L else 2L, left.batchId)
            assertEquals(queue.state.value, persistence.saved)
        }
    }

    @Test
    fun `retrait, changement de dossier, puis annule, le fichier suit les autres`() {
        val elsewhere = elsewhere()
        add(hashed("A.MP4", 20_000, "Dolly"), hashed("B.MP4", 10_000, "Dolly"))
        val gone = queue.remove(setOf(queue.state.value.items.first().id)).single()
        drive.folders.getValue(ROOT).trashed = true
        queue.retarget(queue.state.value.folders.first().id, elsewhere)
        assertTrue(queue.restore(gone))
        assertEquals(queue.state.value, persistence.saved)
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(setOf("ailleurs/Dolly/A.MP4", "ailleurs/Dolly/B.MP4"), remote())
    }

    @Test
    fun `envoi commence dont le dossier part a la corbeille, il repart dans un dossier vivant`() {
        add(hashed("A.MP4", 200_000, "Dolly"))
        lateinit var running: QueueRunner
        drive.onData += { session, body ->
            session.received.write(body, 0, 50_000)
            running.stop()
            drive.status(session)
        }
        running = runner()
        running.run()
        drive.folders.values.single { it.name == "Dolly" }.trashed = true
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertTrue(drive.files.values.none { drive.folders.getValue(it.parent).trashed })
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    @Test
    fun `dossier mis a la corbeille avant la verification, le fichier est renvoye ailleurs`() {
        add(hashed("A.MP4", 20_000, "Dolly"))
        drive.onData += { session, body ->
            session.received.write(body)
            drive.finish(session)
            drive.folders.getValue(session.parent).trashed = true
            drive.status(session)
        }
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(listOf(ItemStatus.SENT), statuses())
        assertFalse(drive.folders.getValue(drive.files.getValue(queue.state.value.items.single().upload.fileId!!).parent).trashed)
    }

    /**
     * Un envoi commencé trouve son dossier perdu : ce qui y était déjà arrivé ne compte plus non plus. [received] : octets
     * que Drive a reçus à ce moment. Tout reçu, c'est la vérification qui le voit ; sinon, la reprise.
     */
    private fun startedThenFolderGone(lost: Boolean, received: Int) {
        add(hashed("A.MP4", 5_000, "Dolly"))
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        val dolly = drive.folders.values.single { it.name == "Dolly" }
        val first = queue.state.value.items.single().upload
        add(hashed("B.MP4", 200_000, "Dolly"))
        val running = runner()
        drive.onData += { session, body ->
            session.received.write(body, 0, minOf(received, body.size))
            if (received >= body.size) drive.finish(session) else running.stop()
            if (lost) drive.lost += dolly.id else dolly.trashed = true
            drive.status(session)
        }
        running.run()
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertTrue("A.MP4 compte encore", queue.state.value.items.none { it.upload.fileId == first.fileId })
        val b = queue.state.value.items.single()
        assertEquals(b.problem, ItemStatus.SENT, b.status)
        assertFalse(drive.files.getValue(b.upload.fileId!!).parent == dolly.id)
    }

    @Test
    fun `corbeille vue en reprenant un envoi, ce qui y etait arrive ne compte plus`() = startedThenFolderGone(lost = false, 50_000)

    @Test
    fun `dossier introuvable en reprenant un envoi, ce qui y etait arrive ne compte plus`() = startedThenFolderGone(lost = true, 50_000)

    @Test
    fun `corbeille vue a la verification, ce qui y etait arrive ne compte plus`() = startedThenFolderGone(lost = false, 200_000)

    @Test
    fun `dossier introuvable a la verification, ce qui y etait arrive ne compte plus`() = startedThenFolderGone(lost = true, 200_000)

    @Test
    fun `meme dossier de Drive designe directement et par son parent, un seul exemplaire`() {
        drive.folders["dolly"] = FakeDrive.Folder("dolly", "Dolly", ROOT)
        for (known in listOf(true, false)) {
            val name = if (known) "A.MP4" else "B.MP4"
            val same = if (known) hashed(name, 20_000, "Dolly") else file(name, 20_000, "Dolly")
            add(same)
            queue.add(SendPlan("Dolly", listOf(same.copy(path = emptyList()))), TargetFolder("dolly", "Dolly"), 2)
            assertEquals(QueueStatus.FINISHED, runner().run().status)
        }
        assertEquals(setOf("Dolly/A.MP4", "Dolly/B.MP4"), remote())
        assertEquals(2, drive.files.size)
        assertEquals(2, statuses().count { it == ItemStatus.SENT })
        assertEquals(2, statuses().count { it == ItemStatus.ALREADY_THERE })
    }

    @Test
    fun `envoi fini sans reponse et arrete pendant la recherche, rien n'est renvoye dans la corbeille`() {
        add(hashed("A.JPG", 20_000, "Dolly"))
        lateinit var running: QueueRunner
        drive.onData += { session, body -> session.received.write(body); drive.finish(session); FakeDrive.lostAnswer() }
        val stop: (FakeDrive.Session) -> MockResponse? = { it.expired = true; running.stop(); null }
        drive.onQuestion += stop
        running = runner()
        running.run()
        drive.folders.getValue(ROOT).trashed = true
        runner().run()
        assertEquals(1, drive.files.size)
    }

    @Test
    fun `retrait annule pendant l'envoi, repris ou il en etait et sans doublon`() {
        add(file("A.MP4", 400_000), file("B.MP4", 100))
        val before = queue.state.value.items.map { it.name }
        var gone: QueueItem? = null
        fun onA(session: FakeDrive.Session, body: ByteArray): MockResponse? {
            // Le premier morceau reçu n'est pas toujours celui de A : le petit fichier part en même temps.
            if (session.name != "A.MP4") return null.also { drive.onData += ::onA }
            session.received.write(body, 0, 100_000)
            gone = queue.remove(queue.state.value.items.filter { it.name == "A.MP4" }.map { it.id }.toSet()).single()
            Thread.sleep(50)
            return drive.status(session)
        }
        drive.onData += ::onA
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        val item = checkNotNull(gone)
        assertEquals("jamais compte pendant le delai", listOf("B.MP4"), queue.state.value.items.map { it.name })
        assertTrue("retrait deja enregistre", persistence.saved.items.none { it.id == item.id })
        assertTrue(queue.restore(item))
        assertEquals("a sa place", before, queue.state.value.items.map { it.name })
        assertEquals(item, queue.item(item.id))
        assertEquals(queue.state.value, persistence.saved)
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(setOf("A.MP4", "B.MP4"), remote())
        assertEquals(2, drive.files.size)
        assertEquals("la meme session continue", 1, drive.sessions.values.count { it.name == "A.MP4" })
        assertTrue(statuses().all { it.isArrived })
    }

    @Test
    fun `annuler un retrait refuse si la file a ete videe, ou si le fichier y est revenu`() {
        add(file("A.MP4", 100))
        val gone = queue.remove(setOf(queue.state.value.items.single().id)).single()
        add(file("A.MP4", 100))
        assertFalse(queue.restore(gone))
        runner().run()
        assertFalse("deja renvoye et arrive", queue.restore(gone))
        assertEquals(1, queue.state.value.items.size)
        // Un envoi plus ancien du même fichier n'empêche rien.
        add(file("A.MP4", 100))
        val second = queue.remove(setOf(queue.state.value.items.last().id)).single()
        assertTrue(queue.restore(second))
        queue.remove(setOf(second.id))
        queue.clear()
        assertFalse(queue.restore(second))
        assertTrue(queue.state.value.items.isEmpty())
        // Téléphone plein : le retrait reste acquis, et rien n'est montré qui ne soit enregistré.
        add(file("B.MP4", 100))
        val third = queue.remove(setOf(queue.state.value.items.single().id)).single()
        persistence.broken = true
        assertThrows(IOException::class.java) { queue.restore(third) }
        assertTrue(queue.state.value.items.isEmpty())
    }

    @Test
    fun `video decoupee recue entiere`() {
        val parts = listOf("A.MP4.001", "A.MP4.002").map { file(it, 70_000) }
        add(parts.first().copy(name = "A.MP4", parts = parts.flatMap { it.parts }, size = 140_000))
        runner().run()
        val expected = parts.map { sources.getValue(it.key).content }.reduce { a, b -> a + b }
        assertArrayEquals(expected, drive.files.values.single().content)
    }

    @Test
    fun `le meme fichier n'est pas mis deux fois en attente`() {
        add(file("A.MP4", 100))
        val batch = add(file("A.MP4", 100))
        assertEquals(1, queue.state.value.items.size)
        // Il rejoint le nouvel envoi : sinon le bilan de la carte ne le trouverait jamais.
        assertEquals(batch?.id, queue.state.value.items.single().batchId)
        assertEquals(queue.state.value, persistence.saved)
    }

    @Test
    fun `file completee pendant la copie, l'envoi attend la suite sans se terminer`() {
        val batch = add(file("A.MP4", 5_000))
        var coming: Coming? = Coming(1, 6_000)
        val running = runner { coming }
        val outcome = AtomicReference<QueueOutcome>()
        val sending = thread { outcome.set(running.run()) }
        waitUntil { statuses() == listOf(ItemStatus.SENT) }
        Thread.sleep(100)
        assertTrue("La file vide attend le fichier suivant", sending.isAlive)

        assertEquals(batch, queue.add(SendPlan("Dolly", listOf(file("A.MP4", 5_000), file("B.MP4", 6_000))), target, 2, batch))
        coming = null
        sending.join(10_000)
        assertEquals(QueueStatus.FINISHED, outcome.get().status)
        assertEquals(setOf("A.MP4", "B.MP4"), remote())
        assertEquals(1, queue.state.value.batches.size)
        assertEquals(queue.state.value, persistence.saved)
    }

    @Test
    fun `file en attente de la copie, arretee sur demande`() {
        val running = runner { Coming(1, 1) }
        val outcome = AtomicReference<QueueOutcome>()
        val waiting = thread { outcome.set(running.run()) }
        running.stop()
        waiting.join(10_000)
        assertEquals(QueueStatus.STOPPED, outcome.get().status)
    }

    @Test
    fun `lot vide entre-temps, la suite va dans un nouveau lot`() {
        val batch = add(file("A.MP4", 10))
        queue.clear()
        val next = queue.add(SendPlan("Dolly", listOf(file("B.MP4", 10))), target, 2, batch)
        assertEquals(2L, next?.createdAtMs)
        assertEquals(listOf(next), queue.state.value.batches)
    }

    @Test
    fun `numero d'un fichier retire jamais redonne au suivant`() {
        add(file("A.MP4", 10))
        val removed = queue.state.value.items.single().id
        queue.remove(setOf(removed))
        add(file("B.MP4", 10))
        assertTrue(queue.state.value.items.single().id > removed)
    }

    @Test
    fun `l'ordre de la file est suivi, un petit passe a cote d'un gros`() {
        // Deux envois au départ.
        add(file("1.JPG", 100), file("2.JPG", 100), file("3.MP4", 90_000))
        runner().run()
        assertEquals("La vidéo ne passe pas devant les photos", "3.MP4", started.last())
        started.clear()
        add(file("4.MP4", 90_000), file("5.MP4", 90_000), file("6.SRT", 100))
        runner().run()
        assertEquals("5.MP4", started.last())
    }

    @Test
    fun `le total compte les fichiers encore a copier`() {
        add(file("A.MP4", 1_000))
        val totals = QueueTotals.of(queue.state.value.items, coming = Coming(3, 9_000))
        assertEquals(4, totals.files)
        assertEquals(10_000, totals.bytes)
        assertEquals(10_000, totals.bytesToSend)
        assertEquals(0, totals.bytesArrived)
    }

    private fun waitUntil(condition: () -> Boolean) {
        val limit = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            assertTrue("Trop long", System.nanoTime() < limit)
            Thread.sleep(5)
        }
    }

    @Test
    fun `telephone plein, la file s'arrete avec une explication`() {
        add(file("A.MP4", 100))
        persistence.broken = true
        val outcome = runner().run()
        assertEquals(QueueStatus.BLOCKED, outcome.status)
        assertTrue(outcome.message, outcome.message.contains("place dans le téléphone"))
    }

    /** Fichier copié depuis une carte : son empreinte est connue dès la mise en file. */
    private fun fromCard(name: String, size: Int) =
        file(name, size).let { it.copy(sha256 = FakeDrive.sha256(sources.getValue(it.key).content)) }

    private fun alter(name: String) {
        val source = sources.getValue("ssd:$name")
        source.content = source.content.copyOf().also { it[0] = (it[0] + 1).toByte() }
    }

    /** Sans cela, une copie abîmée qui a rejoint un lot déjà ouvert passerait pour plus récente que son envoi. */
    @Test
    fun `fichier ajoute a un lot deja ouvert ou relance, date de son ajout et non du lot`() {
        var clock = 1_000L
        val queue = UploadQueue(MemoryPersistence()) { clock }
        fun add(name: String, into: QueueBatch?) = queue.add(SendPlan("Dolly", listOf(fromCard(name, 10))), target, 1_000, into)
        val batch = add("A.MP4", null)
        clock = 5_000
        assertEquals(batch, add("B.MP4", batch))
        assertEquals(listOf(1_000L, 5_000L), queue.state.value.items.map { it.upload.startedAtMs })
        assertEquals("Le lot garde sa date : elle sert à le retrouver", 1_000, queue.state.value.batches.single().createdAtMs)
        queue.modify(1) { it.copy(status = ItemStatus.FAILED) }
        clock = 9_000
        add("A.MP4", null)
        assertEquals(listOf(9_000L, 5_000L), queue.state.value.items.map { it.upload.startedAtMs })
    }

    @Test
    fun `copie abimee sur le SSD, jamais annoncee envoyee`() {
        add(fromCard("A.MP4", 5_000), fromCard("B.MP4", 5_000))
        // Même taille, même date : seule l'empreinte de Drive peut le montrer.
        alter("A.MP4")
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(listOf(ItemStatus.FAILED, ItemStatus.SENT), statuses())
        val problem = queue.state.value.items.first().problem.orEmpty()
        assertTrue(problem, problem.contains("carte"))
        assertFalse("Le fichier faux ne porte pas le nom du vrai", "A.MP4" in remote())
        // Une relance n'y change rien tant que le SSD contient autre chose.
        queue.retry()
        runner().run()
        assertEquals(ItemStatus.FAILED, statuses().first())
    }

    @Test
    fun `copie abimee puis refaite et arrivee, l'ancien echec ne compte plus`() {
        add(fromCard("DJI_20261018_0001_D.MP4", 5_000))
        val good = sources.getValue("ssd:DJI_20261018_0001_D.MP4").content.copyOf()
        alter("DJI_20261018_0001_D.MP4")
        runner().run()
        assertEquals(1, QueueTotals.of(queue.state.value.items).filesFailed)

        // La carte est recopiée à côté, avec le bon contenu, puis envoyée.
        val again = fromCard("DJI_20261018_0001_D_2.MP4", 5_000)
        sources.getValue("ssd:DJI_20261018_0001_D_2.MP4").content = good
        val sha = queue.state.value.items.single().upload.expectedSha256
        Thread.sleep(5)
        add(again.copy(sha256 = sha))
        // Tant qu'elle n'est pas arrivée, l'échec compte toujours.
        assertEquals(1, QueueTotals.of(queue.state.value.items).filesFailed)
        val outcome = runner().run()
        assertEquals(listOf(ItemStatus.FAILED, ItemStatus.SENT), statuses())
        val totals = QueueTotals.of(queue.state.value.items)
        assertEquals("100 % - 1 fichier sur 1 - ${formatBytes(5_000)} sur ${formatBytes(5_000)}", totals.text)
        assertEquals("Envoi terminé : 1 fichier(s) dans Drive, tous vérifiés.", outcome.message)
    }

    @Test
    fun `fichier remplace sur le SSD depuis la copie de la carte, rien ne part`() {
        add(fromCard("A.MP4", 5_000))
        alter("A.MP4")
        sources.getValue("ssd:A.MP4").modified = 9_000
        runner().run()
        assertEquals(listOf(ItemStatus.FAILED), statuses())
        assertTrue(drive.files.isEmpty())
    }

    @Test
    fun `fichier abime en route, mis de cote et renvoye sous son vrai nom`() {
        drive.onData += { session, body ->
            session.received.write(body.copyOf().also { it[0] = (it[0] + 1).toByte() })
            drive.finish(session)
            drive.status(session)
        }
        add(fromCard("A.MP4", 5_000))
        runner().run()
        assertEquals(listOf(ItemStatus.SENT), statuses())
        assertEquals("Rien n'est supprimé", 2, drive.files.size)
        val good = drive.files.values.single { it.name == "A.MP4" }
        assertArrayEquals(sources.getValue("ssd:A.MP4").content, good.content)
        assertTrue(remote().toString(), remote().any { it.contains("abîmé") && it.endsWith(".MP4") })
    }

    @Test
    fun `renommage du fichier abime refuse, le bon est renvoye quand meme`() {
        drive.renameFailure = { error(403, "insufficientFilePermissions") }
        drive.onData += { session, _ ->
            session.received.write(ByteArray(5_000))
            drive.finish(session)
            drive.status(session)
        }
        add(fromCard("A.MP4", 5_000))
        runner().run()
        assertEquals(listOf(ItemStatus.SENT), statuses())
        assertEquals(setOf("A.MP4", "A_2.MP4"), remote())
    }

    @Test
    fun `renommage du fichier abime toujours refuse, la fin de l'envoi le dit`() {
        drive.renameFailure = { error(403, "insufficientFilePermissions") }
        drive.onData += { session, _ ->
            session.received.write(ByteArray(5_000))
            drive.finish(session)
            drive.status(session)
        }
        add(fromCard("A.MP4", 5_000))
        val outcome = runner().run()
        assertTrue(outcome.message, outcome.message.contains("« A.MP4 » est abîmé"))
        assertTrue(outcome.message, outcome.message.contains("« A_2.MP4 »"))

        // Même après la fermeture de l'appli, l'envoi suivant réessaie, puis n'en parle plus.
        queue = UploadQueue(persistence)
        drive.renameFailure = null
        add(file("B.MP4", 10))
        val next = runner().run()
        assertFalse(next.message, next.message.contains("abîmé"))
        assertEquals(setOf("A (abîmé, ne pas utiliser).MP4", "A_2.MP4", "B.MP4"), remote())
    }

    @Test
    fun `bon contenu sous un nom marque abime, il ne compte pas comme deja la`() {
        // Le nom d'une copie disparue du SSD a servi à un autre fichier : arrivé juste, il a été pris pour faux.
        val good = fromCard("A.MP4", 5_000)
        drive.files["f1"] = FakeDrive.StoredFile("f1", "A (abîmé, ne pas utiliser).MP4", ROOT, null, sources.getValue("ssd:A.MP4").content)
        add(good)
        runner().run()
        assertEquals(listOf(ItemStatus.SENT), statuses())
        assertEquals(setOf("A (abîmé, ne pas utiliser).MP4", "A.MP4"), remote())
    }

    @Test
    fun `bon contenu que l'appli demande de supprimer de Drive, il ne compte pas comme deja la`() {
        drive.renameFailure = { error(403, "insufficientFilePermissions") }
        val good = fromCard("A.MP4", 5_000)
        drive.files["f1"] = FakeDrive.StoredFile("f1", "A.MP4", ROOT, null, sources.getValue("ssd:A.MP4").content)
        add(good)
        queue.modify(1) { it.copy(upload = it.upload.copy(damaged = listOf(DamagedCopy("f1", "A.MP4")))) }
        val outcome = runner().run()
        assertTrue(outcome.message, outcome.message.contains("« A.MP4 » est abîmé"))
        assertEquals(listOf(ItemStatus.SENT), statuses())
        assertEquals(setOf("A.MP4", "A_2.MP4"), remote())
    }

    @Test(timeout = 20_000)
    fun `horloge du telephone reculee, l'envoi ne dort pas jusqu'a l'ancienne heure`() {
        add(file("A.MP4", 5_000))
        queue.modify(queue.state.value.items.single().id) { it.copy(attempts = 1, retryAtMs = System.currentTimeMillis() + 86_400_000) }
        assertEquals(QueueStatus.FINISHED, runner().run().status)
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    @Test
    fun `jeton impossible a renouveler sans reseau, aucun fichier en echec`() {
        add(file("A.MP4", 5_000), file("B.MP4", 5_000))
        val offline = object : AccessTokens {
            override fun current(): String =
                throw DriveException(DriveErrorKind.TEMPORARY, "google7", "Pas de réponse.", noAnswer = true)
            override fun invalidate(rejected: String) = Unit
        }
        val outcome = QueueRunner(queue, support, offline, { _, _, _ -> }, journal, config, drive.url) { http }.run()
        assertEquals(QueueStatus.OFFLINE, outcome.status)
        assertTrue(statuses().all { it == ItemStatus.PENDING })
        assertTrue(queue.state.value.items.all { it.attempts == 0 })
    }

    @Test
    fun `gros fichier souvent interrompu mais qui avance, jamais en echec`() {
        repeat(8) {
            drive.onData += { session, body ->
                session.received.write(body, 0, 10_000)
                error(503, "backendError")
            }
            drive.onQuestion += { error(503, "backendError") }
            drive.onQuestion += { null }
        }
        add(file("A.MP4", 100_000))
        val hurried = config.copy(upload = config.upload.copy(maxStallMs = 0))
        QueueRunner(queue, support, tokens, { _, _, _ -> }, journal, hurried, drive.url) { http }.run()
        assertEquals(listOf(ItemStatus.SENT), statuses())
        assertFalse(journal.lines.any { it.startsWith("queue_last_pass") })
        assertEquals(1, drive.sessions.size)
    }

    @Test
    fun `dossier relance alors qu'un fichier est en echec, pas de doublon`() {
        add(file("A.MP4", 5_000))
        val content = sources.remove("ssd:A.MP4")!!
        runner().run()
        assertEquals(listOf(ItemStatus.FAILED), statuses())
        sources["ssd:A.MP4"] = content
        add(file("A.MP4", 5_000))
        queue.retry()
        runner().run()
        assertEquals(listOf(ItemStatus.SENT), statuses())
        assertEquals(setOf("A.MP4"), remote())
        assertEquals(1, QueueTotals.of(queue.state.value.items).files)
        assertEquals(queue.state.value, persistence.saved)
    }

    @Test
    fun `fichier modifie apres la mise en file, total exact`() {
        add(file("A.MP4", 5_000))
        sources.getValue("ssd:A.MP4").apply {
            content = Random(5).nextBytes(8_000)
            modified = 9_000
        }
        runner().run()
        assertEquals(listOf(ItemStatus.SENT), statuses())
        assertArrayEquals(sources.getValue("ssd:A.MP4").content, drive.files.values.single().content)
        assertEquals(8_000, QueueTotals.of(queue.state.value.items).bytesArrived)
    }

    @Test
    fun `empreinte encore en calcul sur un nom deja decale, pas de second envoi`() {
        val content = file("A.MP4", 5_000).let { sources.getValue(it.key).content }
        drive.files["f1"] = FakeDrive.StoredFile("f1", "A.MP4", ROOT, null, ByteArray(10))
        drive.files["f2"] = FakeDrive.StoredFile("f2", "A_2.MP4", ROOT, null, content)
        val normal = drive.describe
        drive.describe = { if (it.id == "f2") """{"id":"f2","name":"A_2.MP4","size":"5000"}""" else normal(it) }
        add(file("A.MP4", 5_000))
        runner().run()
        assertEquals(2, drive.files.size)
        drive.describe = normal
        queue.retry()
        runner().run()
        assertEquals(listOf(ItemStatus.ALREADY_THERE), statuses())
    }

    @Test
    fun `dossier relance alors que la liste de Drive est en retard, pas de doublon`() {
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        drive.notListedYet += drive.files.keys
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        assertEquals(1, drive.files.size)
        assertEquals(listOf(ItemStatus.SENT, ItemStatus.ALREADY_THERE), statuses())
        // Supprimé de Drive depuis : là, il faut bien le renvoyer.
        drive.files.clear()
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        assertEquals(1, drive.files.size)
        assertEquals(ItemStatus.SENT, statuses().last())
    }

    @Test
    fun `fichier marque abime puis deplace avec l'appli, il ne compte toujours pas comme copie`() {
        add(file("A.MP4", 5_000, "Dolly"), file("B.MP4", 6_000, "Rex"))
        runner().run()
        val marked = drive.files.values.single { it.name == "A.MP4" }.also { it.name = "A (abîmé, ne pas utiliser).MP4" }
        val rex = drive.files.values.single { it.name == "B.MP4" }.parent
        assertEquals(1, organizer().move(listOf(marked.id), DriveClient(tokens, drive.url) { http }.getItem(rex)).done)
        for (folder in listOf("Dolly", "Rex")) {
            add(file("A.MP4", 5_000, folder))
            runner().run()
            assertEquals(folder, ItemStatus.SENT, statuses().last())
        }
        assertEquals(setOf("Dolly/A.MP4", "Rex/A.MP4", "Rex/B.MP4", "Rex/A (abîmé, ne pas utiliser).MP4"), remote())
    }

    private fun organizer() = DriveOrganizer(DriveClient(tokens, drive.url) { http }, tokens, drive.url) { http }

    @Test
    fun `fichier renomme et deplace avec l'appli, renvoye vers son premier dossier, pas de doublon`() {
        for (forgotten in listOf(false, true)) {
            queue.clear()
            drive.files.clear()
            add(file("A.MP4", 5_000, "Dolly"), file("B.MP4", 6_000, "Rex"))
            runner().run()
            val sent = drive.files.values.single { it.name == "A.MP4" }
            val first = sent.parent
            organizer().rename(sent.id, "Treuil")
            val client = DriveClient(tokens, drive.url) { http }
            for (folder in listOf(drive.files.values.single { it.name == "B.MP4" }.parent, ROOT)) {
                assertEquals(1, organizer().move(listOf(sent.id), client.getItem(folder)).done)
            }
            assertEquals("le premier dossier reste noté après deux déplacements", first, sent.origin)
            // Appli réinstallée ou file vidée : la note laissée sur le fichier suffit.
            if (forgotten) queue.clear()
            add(file("A.MP4", 5_000, "Dolly"))
            runner().run()
            assertEquals(ItemStatus.ALREADY_THERE, statuses().last())
            assertEquals(setOf("Treuil.MP4", "Rex/B.MP4"), remote())
        }
    }

    @Test
    fun `fichier deplace avec Google Drive, la file s'en souvient`() {
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        drive.files.values.single().parent = ROOT
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        assertEquals(listOf(ItemStatus.SENT, ItemStatus.ALREADY_THERE), statuses())
        assertEquals(1, drive.files.size)
    }

    @Test
    fun `fichier a la corbeille encore montre par la liste, il n'est pas dit deja la`() {
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        val old = drive.files.values.single()
        val normal = drive.describe
        // La liste retarde : elle le dit encore présent. Interrogé sur lui seul, Drive dit la vérité.
        drive.describe = { file -> normal(file).also { if (file === old) old.trashed = true } }
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        assertEquals("le premier, vu à la corbeille, ne compte plus", listOf(ItemStatus.SENT), statuses())
        assertEquals(2, drive.files.size)
        // Et déplacé puis mis à la corbeille : il faut aussi le renvoyer.
        drive.describe = normal
        val second = drive.files.values.last()
        organizer().move(listOf(second.id), DriveClient(tokens, drive.url) { http }.getItem(ROOT))
        organizer().trash(listOf(second.id)) {}
        add(file("A.MP4", 5_000, "Dolly"))
        runner().run()
        assertEquals(ItemStatus.SENT, statuses().last())
    }

    @Test
    fun `m01 vrai moteur, deja la apres Vider la file, fichier vu a la corbeille`() {
        add(hashed("A.MP4", 5_000, "Dolly")); runner().run()
        val f = queue.state.value.items.single().upload
        queue.clear()
        add(hashed("A.MP4", 5_000, "Dolly")); runner().run()
        val l = queue.state.value.items.single()
        assertEquals(ItemStatus.ALREADY_THERE, l.status)
        assertEquals("ce que perd la carte si le fichier part à la corbeille", setOf(f.sha256), queue.state.value.lossUnder(f.fileId!!).hashes)
    }

    @Test
    fun `m02 dossier vu perdu a la reprise d'un envoi, le signal part tout de suite`() {
        add(hashed("A.MP4", 5_000, "Dolly")); runner().run()
        add(hashed("B.MP4", 200_000, "Dolly"))
        val seen = { journal.lines.any { "folder_gone" in it } }
        drive.onData += { session, body ->
            session.received.write(body, 0, 60_000)
            drive.folders.getValue(session.parent).trashed = true
            error(503, "backendError")
        }
        repeat(400) { drive.onQuestion += { _ -> if (seen()) null else error(503, "backendError") } }
        var report = ""
        repeat(2) { n -> drive.onData += { session, body ->
            if (seen()) report += "M02 envoi n${n + 2} dans dossier jeté=${drive.folders.getValue(session.parent).trashed}, ${body.size} octets, A compte encore=${queue.state.value.items.any { it.name == "A.MP4" && it.status.isArrived }}; "
            null
        } }
        runner().run()
        assertTrue("l'essai doit passer par folder_gone", seen())
        assertFalse(report, "A compte encore=true" in report)
    }

    @Test
    fun `m03 vrai moteur, dossier jete et vu par un autre ecran juste avant la conclusion`() {
        add(hashed("A.MP4", 5_000, "Dolly"))
        val normal = drive.describe
        val once = AtomicBoolean()
        drive.describe = { file -> normal(file).also {
            // Drive vient de répondre « bon ». Le dossier part à la corbeille, et un écran de l'appli le constate avant que l'envoi n'écrive sa ligne.
            if (once.compareAndSet(false, true)) { drive.folders.getValue(ROOT).trashed = true; support.onGone(ROOT) }
        } }
        runner().run()
        assertTrue("compté SENT dans un dossier déjà vu à la corbeille", statuses().none { it.isArrived })
    }

    @Test
    fun `m01 deja la apres Vider la file, la ligne retient quel fichier de Drive a ete reconnu`() {
        add(hashed("A.MP4", 5_000, "Dolly"))
        runner().run()
        val sent = queue.state.value.items.single().upload
        queue.clear()
        add(hashed("A.MP4", 5_000, "Dolly"))
        runner().run()
        val line = queue.state.value.items.single()
        assertEquals(ItemStatus.ALREADY_THERE, line.status)
        assertEquals(sent.fileId, line.upload.fileId)
        assertEquals("gardé après un redémarrage", sent.fileId, UploadQueue(persistence).state.value.items.single().upload.fileId)
    }

    @Test
    fun `fichier reconnu par une autre ligne, jamais renomme`() {
        add(hashed("A.MP4", 5_000, "Dolly"))
        runner().run()
        val sent = queue.state.value.items.single().upload
        queue.clear()
        add(hashed("A.MP4", 5_000, "Dolly"))
        runner().run()
        // Le même exemplaire, attendu avec un autre contenu par une ligne disparue depuis.
        queue.leave(sent.copy(attemptId = "autre", sha256 = "0".repeat(64), expectedSha256 = null))
        add(hashed("B.MP4", 10, "Dolly"))
        assertEquals(QueueStatus.FINISHED, runner(slow).run().status)
        assertEquals(setOf("Dolly/A.MP4", "Dolly/B.MP4"), remote())
        assertTrue(queue.state.value.loose.isEmpty())
    }

    @Test
    fun `fichier refuse dont la ligne n'est plus la, il ne tient toujours pas lieu de copie`() {
        add(hashed("A.MP4", 5_000, "Dolly"))
        runner().run()
        val refused = queue.state.value.items.single().upload
        queue.clear()
        queue.leave(refused, isWrong = true)
        drive.renameFailure = { error(403, "insufficientFilePermissions") }
        add(hashed("A.MP4", 5_000, "Dolly"))
        runner().run()
        val line = queue.state.value.items.single()
        assertEquals(ItemStatus.SENT, line.status)
        assertTrue(line.upload.fileId != refused.fileId)
    }

    @Test
    fun `envoi abime sans reponse, le meme contenu arrive par un autre, l'exemplaire abime perd son nom`() {
        val content = Random(5).nextBytes(20_000)
        val copies = listOf("A.MP4", "B.MP4").map { name ->
            sources["ssd:$name"] = MemorySource(content)
            PlannedFile(listOf("Dolly"), name, listOf(SourcePart("ssd:$name", 20_000)), 20_000, 1_000, "video/mp4", FakeDrive.sha256(content))
        }
        add(*copies.toTypedArray())
        drive.onData += { session, body ->
            session.received.write(body.copyOf().also { it[0]++ })
            drive.finish(session)
            error(503, "backendError")
        }
        repeat(400) { drive.onQuestion += { _ -> if (ItemStatus.SENT in statuses()) null else error(503, "backendError") } }
        assertEquals(QueueStatus.FINISHED, runner(slow).run().status)
        assertEquals(setOf(ItemStatus.SENT, ItemStatus.ALREADY_THERE), statuses().toSet())
        val (good, wrong) = drive.files.values.partition { it.content.contentEquals(content) }
        assertEquals("Drive le garde en double", 1, good.size)
        assertTrue("${wrong.map { it.name }}", wrong.isNotEmpty() && wrong.all { "abîmé" in it.name })
        assertEquals(setOf(good.single().id), queue.state.value.items.map { it.upload.fileId }.toSet())
    }

    /** L'envoi s'arrête dans un dossier qui part à la corbeille, Google en panne, puis reprend dans la même exécution. */
    private fun resumedInLostFolder(lost: (FakeDrive.Session) -> FakeDrive.Folder, received: (FakeDrive.Session, ByteArray) -> Unit): Pair<QueueOutcome, Int> {
        val seen = { journal.lines.any { "folder_gone" in it } }
        add(hashed("B.MP4", 200_000, "Dolly"))
        drive.onData += { session, body ->
            received(session, body)
            lost(session).trashed = true
            error(503, "backendError")
        }
        repeat(400) { drive.onQuestion += { _ -> if (seen()) null else error(503, "backendError") } }
        val wasted = AtomicInteger()
        repeat(2) {
            drive.onData += { session, body ->
                if (seen() && lost(session).trashed) wasted.addAndGet(body.size)
                null
            }
        }
        val outcome = runner().run()
        assertTrue("l'essai doit passer par folder_gone", seen())
        return outcome to wasted.get()
    }

    @Test
    fun `m02 dossier vu perdu a la reprise d'un envoi, aucun octet ne repart dedans`() {
        val (outcome, wasted) = resumedInLostFolder({ drive.folders.getValue(it.parent) }) { session, body -> session.received.write(body, 0, 60_000) }
        assertEquals(QueueStatus.FINISHED, outcome.status)
        assertEquals("octets envoyés dans le dossier jeté, après l'avoir vu", 0, wasted)
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    @Test
    fun `dossier d'arrivee vu perdu a la reprise d'un envoi, tout s'arrete avant le premier octet`() {
        val (outcome, wasted) = resumedInLostFolder({ drive.folders.getValue(ROOT) }) { session, body -> session.received.write(body, 0, 60_000) }
        assertEquals(QueueStatus.BLOCKED, outcome.status)
        assertTrue(outcome.message, "Le dossier d'arrivée est dans la corbeille de Drive." in outcome.message)
        assertEquals(0, wasted)
        assertEquals(listOf(ItemStatus.PENDING), statuses())
        assertTrue(drive.files.isEmpty())
    }

    @Test
    fun `fichier recu abime dans un dossier perdu avant la reponse, il perd son nom`() {
        val (outcome, _) = resumedInLostFolder({ drive.folders.getValue(it.parent) }) { session, body ->
            session.received.write(body.copyOf().also { it[0]++ })
            drive.finish(session)
        }
        assertEquals(QueueStatus.FINISHED, outcome.status)
        val names = drive.files.values.map { it.name }
        assertEquals("$names", 1, names.count { "abîmé" in it })
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    /** Fichiers faux qui portent encore un vrai nom dans Drive. */
    private fun wrongNames(): List<String> {
        val good = sources.values.mapTo(HashSet()) { FakeDrive.sha256(it.content) }
        return drive.files.values.filter { "abîmé" !in it.name && FakeDrive.sha256(it.content) !in good }.map { it.name }
    }

    private fun corrupted(body: ByteArray) = body.copyOf().also { it[0]++ }

    @Test
    fun `ligne retiree, Drive enregistre les derniers octets apres la coupure, l'exemplaire abime perd son nom`() {
        add(hashed("A.MP4", 20_000))
        drive.onData += { session, body ->
            session.received.write(corrupted(body), 0, body.size - 1)
            queue.remove(setOf(queue.state.value.items.single().id))
            thread {
                Thread.sleep(300)
                synchronized(drive) { session.received.write(body, body.size - 1, 1); drive.finish(session) }
            }
            drive.status(session)
        }
        val patient = config.copy(upload = config.upload.copy(checksumWaitMs = 1_500))
        runner(patient).run()
        assertEquals(1, drive.files.size)
        assertTrue("${wrongNames()}", wrongNames().isEmpty())
        assertTrue(queue.state.value.loose.isEmpty())
    }

    @Test
    fun `dossier relu pendant un envoi, le contenu et le nom en route restent reserves`() {
        val leaving = mutableSetOf<Long>()
        val destination = Destination(queue, DriveClient(tokens, drive.url, UploadControl()) { http }, leaving::contains, support)
        add(file("A.MP4", 10))
        val first = queue.state.value.items.single()
        val other = first.copy(id = 99)
        fun state(sha: String) = first.upload.copy(sha256 = sha.repeat(64))
        fun arrange(sha: String) = (destination.arrange(other, state(sha)) as Arrangement.Send).state.name
        leaving += first.id
        destination.arrange(first, state("a"))
        for (forget in listOf({ destination.forget(first.folderId) }, { destination.forgetAll() })) {
            // Un autre fichier vient d'échouer dans ce dossier.
            forget()
            assertEquals(Destination.SAME_CONTENT, assertThrows(DriveException::class.java) { arrange("a") }.reason)
            assertEquals("A_2.MP4", arrange("b"))
        }
        leaving.clear()
        destination.forget(first.folderId)
        assertEquals("envoi fini ou abandonné : plus rien n'est réservé", "A.MP4", arrange("a"))
    }

    @Test
    fun `exemplaire a controler apres un autre, il a son propre delai`() {
        var time = 0L
        val client = DriveClient(tokens, drive.url, UploadControl()) { http }
        val check = LooseCheck(queue, client, Destination(queue, client, { false }, support), journal, waitMs = 100, pollMs = 1) { time }
        fun unknown(name: String) = UploadState(
            runId = "", sourceUri = "", name = name, mimeType = "video/mp4", parentId = ROOT, startedAtMs = 1, size = 10,
            sha256 = "0".repeat(64), sessionUri = "${drive.url}session?upload_id=inconnu",
        )
        queue.leave(unknown("A.MP4"))
        assertFalse(check.isOver())
        time = 90
        queue.leave(unknown("B.MP4"))
        assertFalse(check.isOver())
        time = 110
        assertFalse("B.MP4 vient d'arriver", check.isOver())
        assertEquals(listOf("B.MP4"), queue.state.value.loose.map { it.upload.name })
        time = 190
        assertTrue(check.isOver())
        assertTrue(queue.state.value.loose.isEmpty())
    }

    @Test
    fun `delai franchi pendant la question a Drive, l'exemplaire est oublie avant de dire que c'est fini`() {
        for (known in listOf(true, false)) {
            queue.clear()
            add(hashed("A.MP4", 200_000))
            lateinit var first: QueueRunner
            drive.onData += { session, body ->
                session.received.write(body, 0, 60_000)
                first.stop()
                drive.status(session)
            }
            first = runner()
            first.run()
            queue.clear()
            // Il manque des octets, ou Drive ne connaît plus cet envoi.
            if (!known) drive.sessions.clear()
            var time = 0L
            var answeredAt = 0L
            val slow = http.newBuilder().addInterceptor { chain -> chain.proceed(chain.request()).also { time = maxOf(time, answeredAt) } }.build()
            val client = DriveClient(tokens, drive.url, UploadControl()) { slow }
            val check = LooseCheck(queue, client, Destination(queue, client, { false }, support), journal, waitMs = 100, pollMs = 1) { time }
            assertFalse(check.isOver())
            time = 90
            answeredAt = 110
            assertFalse("connu de Drive : $known, pas encore oublié, donc pas fini", check.isOver())
            assertEquals(110, time)
            assertEquals(1, queue.state.value.loose.size)
            time = 120
            assertTrue(check.isOver())
            assertTrue(queue.state.value.loose.isEmpty())
        }
    }

    @Test
    fun `exemplaire sans empreinte connue, jamais renomme, et dit`() {
        add(hashed("A.MP4", 5_000))
        runner().run()
        queue.leave(queue.state.value.items.single().upload.copy(attemptId = "autre", sha256 = null, expectedSha256 = null))
        queue.modify(queue.state.value.items.single().id) { it.copy(upload = it.upload.copy(fileId = null)) }
        val outcome = runner().run()
        assertEquals(setOf("A.MP4"), remote())
        assertTrue(outcome.message, "n'a pas pu contrôler « A.MP4 »" in outcome.message)
    }

    @Test
    fun `fichier abime que Google refuse de renommer, appli tuee a n'importe quelle ecriture, jamais oublie`() {
        for (writes in 1..12) {
            drive.files.clear()
            drive.onData.clear()
            persistence = MemoryPersistence()
            queue = UploadQueue(persistence)
            add(hashed("A.MP4", 5_000))
            drive.onData += { session, body -> session.received.write(corrupted(body)); drive.finish(session); drive.status(session) }
            drive.renameFailure = { error(403, "insufficientFilePermissions") }
            persistence.writesLeft = writes
            runner().run()
            val wrong = drive.files.values.filter { it.name in wrongNames() }
            val known = persistence.saved.items.single().upload
            wrong.forEach { file ->
                assertTrue("tuée après $writes écritures", known.fileId == file.id || known.attemptId == file.attempt || known.damaged.any { it.id == file.id })
            }
        }
    }

    @Test
    fun `fichier mis a la corbeille avant que son empreinte soit connue, abime, il perd son nom`() {
        add(hashed("A.MP4", 20_000, "Dolly"))
        val normal = drive.describe
        drive.onData += { session, body ->
            session.received.write(corrupted(body))
            val file = drive.finish(session)
            drive.folders.getValue(session.parent).trashed = true
            var hidden = 1
            drive.describe = { if (it.id == file.id && hidden-- > 0) normal(it).replace(Regex(",\"sha256Checksum\":\"[0-9a-f]+\""), "") else normal(it) }
            drive.status(session)
        }
        runner(slow).run()
        assertTrue("${wrongNames()}", wrongNames().isEmpty())
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    @Test
    fun `reponse perdue puis fichier du SSD change, l'exemplaire abime perd son nom`() {
        add(file("A.MP4", 20_000))
        val source = sources.getValue("ssd:A.MP4")
        drive.onData += { session, body ->
            session.received.write(corrupted(body))
            drive.finish(session)
            error(503, "backendError")
        }
        repeat(400) { drive.onQuestion += { _ -> if (source.content.size == 21_000) null else error(503, "backendError") } }
        onSource = { if (drive.files.isNotEmpty() && source.content.size == 20_000) { source.content = Random(9).nextBytes(21_000); source.modified = 2_000 } }
        runner(slow).run()
        assertTrue("${wrongNames()}", wrongNames().isEmpty())
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    @Test
    fun `retrait ou file videe apres un envoi abime sans reponse, le prochain envoi le controle`() {
        for (forget in listOf<() -> Unit>({ queue.remove(setOf(queue.state.value.items.last().id)) }, { queue.clear() })) {
            add(hashed("A.MP4", 20_000))
            lateinit var stopped: QueueRunner
            drive.onData += { session, body ->
                session.received.write(corrupted(body))
                drive.finish(session)
                stopped.stop()
                error(503, "backendError")
            }
            stopped = runner()
            assertEquals(QueueStatus.STOPPED, stopped.run().status)
            assertEquals(listOf("A.MP4"), wrongNames())
            forget()
            // Appli fermée entre-temps.
            queue = UploadQueue(persistence)
            assertTrue(QueueRunner.damagedInDrive(emptyList(), queue.state.value.loose).orEmpty().contains("n'a pas pu contrôler « A.MP4 »"))
            add(hashed("B.MP4", 10))
            runner().run()
            assertTrue("${wrongNames()}", wrongNames().isEmpty())
            queue.clear()
            drive.files.clear()
        }
    }

    @Test(timeout = 60_000)
    fun `fichier qui attend le meme contenu, un seul envoi a la fois, il laisse passer celui qu'il attend`() {
        val content = Random(5).nextBytes(20_000)
        // Le délai des essais, puis celui de l'appli. Celui qui attend est avant ou après l'autre dans la file.
        for (retryMs in listOf(config.retryBaseMs, QueueConfig().retryBaseMs)) for (waitsFirst in listOf(true, false)) {
            queue = UploadQueue(MemoryPersistence())
            listOf(drive.files, drive.sessions).forEach { it.clear() }
            started.clear()
            for (name in listOf("A.MP4", "B.MP4")) {
                sources["ssd:$name"] = MemorySource(content)
                add(PlannedFile(listOf("Dolly"), name, listOf(SourcePart("ssd:$name", 20_000)), 20_000, 1_000, "video/mp4", FakeDrive.sha256(content)))
            }
            // Une horloge qui avance à chaque regard : l'ordre de passage décide, pas la vitesse de l'ordinateur.
            val time = AtomicLong(1_000_000)
            val waiting = queue.state.value.items.let { if (waitsFirst) it.first() else it.last() }
            queue.modify(waiting.id) { it.copy(retryAtMs = 1_000_000 + retryMs) }
            drive.onData += { session, body ->
                session.received.write(body)
                // Sa liste a du retard : le second ne peut pas le reconnaître.
                drive.notListedYet += drive.finish(session).id
                drive.status(session)
            }
            // Vérification impossible, jusqu'à ce que l'attente du second ait eu le temps de se répéter.
            val launches = AtomicInteger()
            drive.getFailure = { error(503, "backendError") }
            onSource = { if (launches.incrementAndGet() >= 8) drive.getFailure = null }
            val runner = QueueRunner(
                queue, support, tokens, { _, _, _ -> }, journal, config.copy(maxAttempts = 50, retryBaseMs = retryMs, retryMaxMs = 40 * retryMs),
                drive.url, now = { time.addAndGet(maxOf(5, retryMs / 20)) },
            ) { http }
            // Téléphone chaud, ou Google qui demande de ralentir : un seul fichier à la fois.
            runner.limit.hot = true
            val watch = thread { try { Thread.sleep(12_000); runner.stop() } catch (_: InterruptedException) { } }
            val outcome = runner.run()
            watch.interrupt()
            assertEquals("délai $retryMs, attend en premier : $waitsFirst, ${started.size} départs", QueueStatus.FINISHED, outcome.status)
            assertEquals(1, drive.files.size)
            assertEquals(ItemStatus.ALREADY_THERE, queue.item(waiting.id)?.status)
        }
    }

    @Test
    fun `recu sans verification et absent de la liste, le meme contenu attend au lieu de partir en double`() {
        val destination = Destination(queue, DriveClient(tokens, drive.url, UploadControl()) { http }, { false }, support)
        add(file("A.MP4", 10))
        val received = queue.modify(queue.state.value.items.single().id) {
            it.copy(upload = it.upload.copy(fileId = "fichier-pas-liste", sha256 = "a".repeat(64), parentId = ROOT))
        }!!
        val other = received.copy(id = 99, name = "B.MP4", upload = received.upload.copy(fileId = null))
        assertEquals(Destination.SAME_CONTENT, assertThrows(DriveException::class.java) { destination.arrange(other, other.upload) }.reason)
        // Un autre contenu n'attend personne.
        assertTrue(destination.arrange(other, other.upload.copy(sha256 = "b".repeat(64))) is Arrangement.Send)
    }

    /** Le fichier est effacé du SSD, puis la carte en apporte un autre : même nom, même taille, même date. */
    private fun replaceOnSsd(name: String, vararg path: String): PlannedFile {
        val source = sources.getValue("ssd:" + (path.toList() + name).joinToString("/"))
        source.content = Random(77).nextBytes(source.content.size)
        return hashed(name, source.content.size, *path)
    }

    private fun assertAllGood(newer: PlannedFile) {
        val line = queue.state.value.items.single { it.parts == newer.parts }
        assertEquals(ItemStatus.SENT, line.status)
        assertEquals(newer.sha256, line.upload.sha256)
        assertEquals(newer.sha256, FakeDrive.sha256(drive.files.getValue(line.upload.fileId!!).content))
        assertTrue("${drive.files.values.map { it.name }}", drive.files.values.none { "abîmé" in it.name })
        assertTrue(queue.state.value.loose.isEmpty())
    }

    @Test
    fun `en attente, puis un autre fichier sous le meme nom sur le SSD, seul le nouveau part et sous son nom`() {
        add(hashed("A.MP4", 9_000, "Kevin"))
        val newer = replaceOnSsd("A.MP4", "Kevin")
        assertTrue("la demande est nouvelle", add(newer) != null)
        val outcome = runner().run()
        assertTrue(outcome.message, "1 fichier(s) dans Drive, tous vérifiés" in outcome.message)
        assertEquals(setOf("Kevin/A.MP4"), remote())
        assertAllGood(newer)
        assertEquals("gardé après un redémarrage", queue.state.value, UploadQueue(persistence).state.value)
    }

    @Test
    fun `en attente dans deux dossiers, un seul remplace sur le SSD, les deux contenus arrivent`() {
        val kept = hashed("A.MP4", 9_000, "Drone")
        sources["ssd:Kevin/A.MP4"] = MemorySource(sources.getValue("ssd:Drone/A.MP4").content)
        add(hashed("A.MP4", 9_000, "Kevin"))
        add(kept)
        val newer = replaceOnSsd("A.MP4", "Kevin")
        add(newer)
        val outcome = runner(slow).run()
        assertTrue(outcome.message, "2 fichier(s) dans Drive, tous vérifiés" in outcome.message)
        assertEquals(setOf("Kevin/A.MP4", "Drone/A.MP4"), remote())
        assertAllGood(newer)
        assertAllGood(kept)
    }

    @Test
    fun `envoi commence puis arrete, un autre fichier sous le meme nom, l'ancien envoi n'est ni repris ni oublie`() {
        for (received in listOf("une partie", "tout", "tout, abîmé")) {
            drive.files.clear()
            queue.clear()
            sources.clear()
            val older = hashed("A.MP4", 200_000)
            add(older)
            lateinit var first: QueueRunner
            drive.onData += { session, body ->
                when (received) {
                    "une partie" -> session.received.write(body, 0, 60_000)
                    "tout" -> { session.received.write(body); drive.finish(session) }
                    else -> { session.received.write(corrupted(body)); drive.finish(session) }
                }
                first.stop()
                drive.status(session)
            }
            first = runner()
            first.run()
            val newer = replaceOnSsd("A.MP4")
            add(newer)
            assertEquals("$received : suivi", 1, queue.state.value.loose.size)
            assertEquals(QueueStatus.FINISHED, runner().run().status)
            val line = queue.state.value.items.single()
            assertEquals(received, ItemStatus.SENT, line.status)
            assertEquals(received, newer.sha256, FakeDrive.sha256(drive.files.getValue(line.upload.fileId!!).content))
            // Le nom « abîmé » va au fichier faux, jamais à un bon.
            val good = setOf(older.sha256, newer.sha256)
            drive.files.values.forEach { assertEquals("$received : ${it.name}", FakeDrive.sha256(it.content) !in good, "abîmé" in it.name) }
            assertTrue(received, queue.state.value.loose.isEmpty())
        }
    }

    @Test
    fun `autre fichier sous le meme nom pendant l'envoi du premier, aucun bon fichier renomme`() {
        val older = hashed("A.MP4", 200_000)
        add(older)
        lateinit var newer: PlannedFile
        drive.onData += { session, body ->
            newer = replaceOnSsd("A.MP4")
            add(newer)
            session.received.write(body)
            drive.finish(session)
            drive.status(session)
        }
        val outcome = runner(slow).run()
        assertEquals(outcome.message, QueueStatus.FINISHED, outcome.status)
        assertAllGood(newer)
        assertEquals("l'ancien était bon et déjà reçu : il reste", setOf(older.sha256, newer.sha256), drive.files.values.map { FakeDrive.sha256(it.content) }.toSet())
    }

    @Test
    fun `meme contenu redemande pendant l'attente, la ligne et son avancement restent`() {
        add(hashed("A.MP4", 9_000))
        val line = queue.state.value.items.single()
        queue.modify(line.id) { it.copy(upload = it.upload.copy(sessionUri = "${drive.url}session?upload_id=1", confirmedBytes = 7)) }
        add(hashed("A.MP4", 9_000))
        val again = queue.state.value.items.single()
        assertEquals(line.id, again.id)
        assertEquals(7, again.upload.confirmedBytes)
        assertTrue(queue.state.value.loose.isEmpty())
    }

    @Test
    fun `Google demande de ralentir pendant la verification`() {
        drive.getFailure = {
            drive.getFailure = null
            error(429, "rateLimitExceeded")
        }
        add(file("A.MP4", 5_000))
        val runner = runner()
        runner.run()
        assertEquals(1, runner.limit.value)
        assertEquals(listOf(ItemStatus.SENT), statuses())
    }

    /**
     * L'appli est tuée juste avant chacun des enregistrements, l'un après l'autre, puis relancée depuis ce qui
     * est sur le disque : toujours le même résultat, sans doublon ni dossier en double.
     */
    @Test
    fun `appli tuee a chaque etape, meme resultat apres relance`() {
        var step = 0
        do {
            val killed = FakeDrive().use { remote ->
                remote.folders[ROOT] = FakeDrive.Folder(ROOT, "2026", "drive-1")
                val disk = MemoryPersistence()
                fun runOn(queue: UploadQueue) = QueueRunner(
                    queue, support, FakeTokens(remote), { _, _, _ -> }, journal, config, remote.url,
                ) { http }.run()
                val first = UploadQueue(disk)
                first.add(SendPlan("Dolly", listOf(file("A.MP4", 60_000, "Dolly"), file("B.JPG", 500, "Dolly"))), target, 1)
                disk.writesLeft = step
                val stopped = runOn(first).status == QueueStatus.BLOCKED
                disk.writesLeft = null
                val second = UploadQueue(MemoryPersistence(disk.saved))
                assertEquals("étape $step", QueueStatus.FINISHED, runOn(second).status)
                assertTrue("étape $step", second.state.value.items.all { it.status.isArrived })
                assertEquals("étape $step", setOf("A.MP4", "B.JPG"), remote.files.values.map { it.name }.toSet())
                assertEquals("étape $step", 2, remote.files.size)
                assertEquals("étape $step", 2, remote.folders.size)
                stopped
            }
            step++
        } while (killed)
        assertTrue("Trop peu d'étapes essayées : $step", step > 8)
    }

    private companion object {
        const val ROOT = "dossier-annee"
        const val ELSEWHERE = "ailleurs"
    }
}
