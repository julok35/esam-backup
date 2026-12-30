// Sécurité des données à travers les dossiers d'Android : mouchard, débranchements, et contrôle du code source.
package fr.julok.esamsauvegarde

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.os.Process
import android.os.storage.StorageManager
import fr.julok.esamsauvegarde.backup.BackupJob
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.backup.Delivery
import fr.julok.esamsauvegarde.backup.Leftover
import fr.julok.esamsauvegarde.backup.Operation
import fr.julok.esamsauvegarde.backup.PluggedCard
import fr.julok.esamsauvegarde.backup.SdCard
import fr.julok.esamsauvegarde.backup.SsdStore
import fr.julok.esamsauvegarde.backup.noticeGone
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyService
import fr.julok.esamsauvegarde.core.backup.BackupListener
import fr.julok.esamsauvegarde.core.backup.BackupReport
import fr.julok.esamsauvegarde.core.backup.BackupRunner
import fr.julok.esamsauvegarde.core.backup.BackupStatus
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardBook
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.backup.CardSource
import fr.julok.esamsauvegarde.core.backup.CardState
import fr.julok.esamsauvegarde.core.backup.IndexStore
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.backup.isoInstant
import fr.julok.esamsauvegarde.core.card.createCardRecord
import fr.julok.esamsauvegarde.core.copy.CancelSignal
import fr.julok.esamsauvegarde.core.drive.DriveUpload
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.index.INDEX_FILE_NAME
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.QueueBatch
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.ReadableFile
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.VerificationChannel
import fr.julok.esamsauvegarde.run.Overall
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.run.RunSession
import fr.julok.esamsauvegarde.send.QueueStore
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.StorageVolumeBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [ShadowFileCalls::class])
class EngineSafetyTest {
    @get:Rule(order = 0)
    val temporary = TemporaryFolder()

    @get:Rule(order = 1)
    val fresh = FreshApp()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone")
    private val folder = "ESAM/" + target.path.joinToString("/")
    private lateinit var sd: File
    private lateinit var disk: File

    /** Déjà sur le SSD : jamais touchés. */
    private val foreign = mapOf(
        "Autres photos/a.txt" to "intact",
        "$folder/DJI_0001.MP4" to "un autre vol",
        "$folder/Montage.MP4.esam-partiel" to "pas noté par l'appli",
        "ESAM/01 - Secours/2025/2025-05-01 Lili - Vif/x.JPG" to "ancien",
    )
    private val contents = mapOf(
        "DCIM/100MEDIA/DJI_0001.MP4" to bytes(9_000, 1),
        "DCIM/101MEDIA/DJI_0001.MP4" to bytes(9_000, 2),
        "DCIM/101MEDIA/DJI_0002.SRT" to bytes(40, 3),
    )

    private fun bytes(size: Int, seed: Int) = Random(seed).nextBytes(size)

    @Before
    fun plug() {
        setUp(temporary.newFolder())
        // La dernière lecture reste valable une minute : celle du test précédent ne doit pas servir ici.
        watch()
    }

    private fun setUp(root: File) {
        FakeDocuments.install()
        BackupMemory(context).leftovers.forEach(BackupMemory(context)::remove)
        sd = File(root, "carte").apply { mkdirs() }
        disk = File(root, "ssd").apply { mkdirs() }
        contents.forEach { (path, content) -> File(sd, path).apply { parentFile?.mkdirs() }.apply { writeBytes(content) }.setLastModified(1_792_000_000_000) }
        foreign.forEach { (path, text) -> File(disk, path).apply { parentFile?.mkdirs() }.writeText(text) }
        FakeDocuments.volumes[CARD] = sd
        FakeDocuments.volumes[SSD] = disk
    }

    private fun state(root: File) = root.walk().map { Triple(it.relativeTo(root).path, it.length(), it.lastModified()) }.toList()

    private val saved get() = File(disk, folder).listFiles().orEmpty().associateBy { it.name }

    private fun backup(): BackupReport {
        val card = SdCard(context, FakeDocuments.tree(CARD))
        val ssd = SsdStore(context, FakeDocuments.tree(SSD))
        val listener = object : BackupListener {
            override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
            override fun log(event: String, data: Map<String, Any?>) = Unit
        }
        val prepared = PreparedBackup.prepare(card, ssd, System.currentTimeMillis())
        return BackupRunner(card, ssd, target, isoInstant(System.currentTimeMillis()), CancelSignal(), listener).run(prepared)
    }

    private fun assertForeignIntact(moment: String) =
        foreign.forEach { (path, text) -> assertEquals("$moment : $path", text, File(disk, path).takeIf { it.exists() }?.readText()) }

    /** Chaque nom définitif porte un fichier entier de la carte, ou un fichier qui était déjà là. */
    private fun assertNothingTruncated(moment: String) {
        val partial = BackupMemory(context).leftovers.map { it.name }
        for ((name, file) in saved) {
            if ("$folder/$name" in foreign || name in partial) continue
            assertTrue("$moment : $name (${file.length()} octets)", contents.values.any { it.contentEquals(file.readBytes()) })
        }
    }

    private fun assertAllCopiedOnce(moment: String) {
        assertForeignIntact(moment)
        assertNothingTruncated(moment)
        assertEquals("$moment : restes", emptyList<Leftover>(), BackupMemory(context).leftovers)
        val own = saved.filterKeys { "$folder/$it" !in foreign }.values.map { it.readBytes() }
        contents.forEach { (path, content) -> assertEquals("$moment : $path", 1, own.count { it.contentEquals(content) }) }
        assertEquals(moment, contents.size, own.size)
    }

    @Test
    fun `mouchard, la carte n'est que lue et le SSD ne recoit que du neuf`() {
        val card = state(sd)
        val report = backup()
        backup()
        // Sans lecture directe du disque, absente d'Android simulé, l'appli ne note rien dans l'index : écrit à la main.
        val ssd = SsdStore(context, FakeDocuments.tree(SSD))
        repeat(2) { ssd.writeSystem(INDEX_FILE_NAME, "essai $it") }
        assertEquals("essai 1", ssd.readSystem(INDEX_FILE_NAME))
        assertEquals(emptyList<String>(), report.failed.map { it.name + it.reason })
        assertAllCopiedOnce("fin")
        assertEquals("carte modifiée", card, state(sd))

        val created = HashSet<String>()
        for (line in FakeDocuments.log) {
            val (action, id) = line.substringBefore(' ') to line.substringAfter(' ')
            if (id.startsWith("$CARD:")) {
                assertEquals(line, "ouvrir:r", action)
                continue
            }
            val system = id.startsWith("$SSD:ESAM/_systeme/")
            when (action) {
                "créer" -> assertTrue(line, id.startsWith("$SSD:ESAM/") && id.removePrefix("$SSD:") !in foreign && created.add(id))
                "renommer", "effacer" -> assertTrue(line, id in created && id.endsWith(".esam-partiel"))
                "ouvrir:rwt", "ouvrir:w", "ouvrir:wt" -> assertTrue(line, system)
                // « rw » sert aussi à relire : le contenu des fichiers présents est comparé plus haut.
                "ouvrir:rw", "ouvrir:r" -> Unit
                else -> throw AssertionError(line)
            }
        }
        assertEquals("trois copies, le dossier _systeme et l'index", 5, created.size)
    }

    @Test
    fun `SSD debranche a chaque demande faite a Android, puis rebranche`() = sweep(SSD)

    @Test
    fun `carte debranchee a chaque demande faite a Android, puis rebranchee`() = sweep(CARD)

    private fun sweep(volume: String) {
        val steps = mutableListOf<String>()
        FakeDocuments.before = { action, id -> synchronized(steps) { steps += "$action $id" } }
        backup()
        assertTrue(steps.size > 40)
        for (at in steps.indices) {
            val moment = "demande ${at + 1} (${steps[at]})"
            setUp(temporary.newFolder())
            val count = AtomicInteger()
            FakeDocuments.before = { _, _ -> if (count.getAndIncrement() == at) FakeDocuments.unplugged += volume }
            val first = try {
                backup()
            } catch (_: StorageException) {
                null
            }
            assertTrue(moment, first?.status != BackupStatus.COMPLETE)
            assertForeignIntact(moment)
            assertNothingTruncated(moment)
            FakeDocuments.before = { _, _ -> }
            FakeDocuments.unplugged.clear()
            backup()
            assertAllCopiedOnce(moment)
        }
    }

    @Test
    fun `reste impossible a effacer, les autres le sont`() {
        val memory = BackupMemory(context)
        for (name in listOf("a", "b", "c")) {
            val left = "$name.MP4.esam-partiel"
            File(disk, "$folder/$left").writeText(name)
            memory.add(Leftover(SSD, target.path, left))
        }
        FakeDocuments.before = { action, id -> if (action == "effacer" && "b.MP4" in id) throw IllegalStateException("exFAT abîmé") }
        val report = backup()
        assertEquals(emptyList<String>(), report.failed.map { it.name })
        assertEquals(listOf("b.MP4.esam-partiel"), memory.leftovers.map { it.name })
        assertFalse("a.MP4.esam-partiel" in saved || "c.MP4.esam-partiel" in saved)
        assertForeignIntact("fin")
    }

    @Test
    fun `nom presque trop long pour Android, copie sans etre raccourci`() {
        val name = "V".repeat(248) + ".MP4"
        File(sd, "DCIM/$name").writeBytes(bytes(50, 9))
        val report = backup()
        assertEquals(emptyList<String>(), report.failed.map { it.reason })
        assertArrayEquals(bytes(50, 9), saved.getValue(name).readBytes())
    }

    private class Session(val onAction: () -> Unit) : RunSession {
        var outcome: RunOutcome? = null
        var text = ""
        override val runId = "essai"
        override fun message(text: String, needsAction: Boolean) {
            if (needsAction) onAction()
        }
        override fun overall(value: Overall) = Unit
        override fun finish(outcome: RunOutcome, message: String) {
            this.outcome = outcome
            text = message
        }
        override fun onProgress(phase: Phase, bytesDone: Long, bytesTotal: Long) = Unit
        override fun log(event: String, data: Map<String, Any?>) = Unit
    }

    /** [readNow] : lit la carte pour noter son empreinte. Faux quand la carte ne se laisse pas lire. */
    private fun startJob(session: Session, send: Boolean = false, readNow: Boolean = true) {
        val (card, ssd) = FakeDocuments.tree(CARD) to FakeDocuments.tree(SSD)
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(card, read)
        context.contentResolver.takePersistableUriPermission(ssd, read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        CopyMemory(context).card = card
        CopyMemory(context).ssd = ssd
        val fingerprint = if (readNow) PreparedBackup.prepare(SdCard(context, card), SsdStore(context, ssd), 0).fingerprint.id else "carte"
        BackupMemory(context).operation = Operation(target, isoInstant(System.currentTimeMillis()), fingerprint, send)
        BackupJob(context, session, CancelSignal()) { false }.run()
    }

    @Test
    fun `fichier qui fait decrocher la carte, la sauvegarde va au bout des autres`() {
        val bad = "$CARD:DCIM/100MEDIA/DJI_0001.MP4"
        FakeDocuments.before = { action, id -> if (action == "ouvrir:r" && id == bad) FakeDocuments.unplugged += CARD }
        val losses = AtomicInteger()
        val session = Session {
            losses.incrementAndGet()
            FakeDocuments.unplugged.clear()
        }
        startJob(session)
        assertEquals(session.text, 3, losses.get())
        assertEquals(session.text, RunOutcome.PARTIAL, session.outcome)
        assertTrue(session.text, "Ne pas formater" in session.text && "Sauvegarde terminée" !in session.text)
        assertTrue("DJI_0002.SRT" in saved)
        assertForeignIntact("fin")
        assertNothingTruncated("fin")
        assertEquals(0, BackupMemory(context).operation?.safety?.copies)
    }

    @Test
    fun `carte qui decroche a chaque lecture de ses dossiers, la sauvegarde finit par s'arreter`() {
        FakeDocuments.before = { action, id -> if (action == "consulter" && id == "$CARD:DCIM/101MEDIA") FakeDocuments.unplugged += CARD }
        val losses = AtomicInteger()
        val session = Session {
            check(losses.incrementAndGet() < 8) { "la sauvegarde tourne sans fin" }
            FakeDocuments.unplugged.clear()
        }
        startJob(session, readNow = false)
        assertEquals(session.text, RunOutcome.INTERRUPTED, session.outcome)
        assertTrue(session.text, "Reprendre" in session.text && "Gardez la carte" in session.text)
        assertEquals(null, BackupMemory(context).operation?.safety)
    }

    @Test
    fun `dossier perdu vu par l'envoi pendant la copie, le bilan de fin le decompte`() {
        chooseSupports()
        val cardId = recordAsSaved(sd)
        val hashes = hashesOf(cardId).toList()
        assertTrue(CardBook(SsdStore(context, FakeDocuments.tree(SSD))).confirmOnDrive(cardId, hashes.toSet(), isoInstant(2)))
        val queue = runBlocking(Dispatchers.IO) {
            QueueStore.get(context).also { queue ->
                queue.add(SendPlan("Avant", listOf(PlannedFile(listOf("Dolly"), "x.MP4", listOf(SourcePart("content://x", 1)), 1, 0, "video/mp4"))), TargetFolder("annee", "2026"), 5)
                queue.modify(queue.state.value.items.single().id) { it.copy(status = ItemStatus.SENT, upload = it.upload.copy(sha256 = hashes[0])) }
            }
        }
        val fresh = File(sd, "DCIM/101MEDIA/DJI_0003.MP4").apply { writeBytes(bytes(500, 4)) }.apply { setLastModified(1_792_000_100_000) }
        val seen = AtomicInteger()
        FakeDocuments.before = { action, id ->
            if (action == "ouvrir:r" && id.endsWith(fresh.name) && id.startsWith(CARD) && seen.getAndIncrement() == 0) noticeGone(context, "annee")
        }
        val session = Session { }
        runBlocking(Dispatchers.IO) { startJob(session, send = true) }
        assertTrue("vu pendant la copie", seen.get() > 0)
        assertTrue(queue.state.value.items.none { it.upload.sha256 == hashes[0] })
        assertEquals(session.text, 1, BackupMemory(context).operation?.safety?.older)
    }

    @Test
    fun `carte changee pendant l'attente, refusee sans rien copier d'elle`() {
        val session = Session {
            File(sd, "DCIM").deleteRecursively()
            File(sd, "DCIM").mkdirs()
            File(sd, "DCIM/Autre.MP4").writeText("autre carte")
            FakeDocuments.before = { _, _ -> }
            FakeDocuments.unplugged.clear()
        }
        FakeDocuments.before = { action, id -> if (action == "ouvrir:r" && id.startsWith(CARD)) FakeDocuments.unplugged += CARD }
        startJob(session)
        assertEquals(RunOutcome.FAILED, session.outcome)
        assertTrue(session.text, "pas la carte de départ" in session.text)
        assertFalse("Autre.MP4" in saved)
    }

    @Test
    fun `carte rechoisie apres l'analyse, demarrage refuse`() {
        fun settle() {
            val end = System.currentTimeMillis() + 20_000
            while (BackupModel.state.value.busy != null && System.currentTimeMillis() < end) {
                ShadowLooper.idleMainLooper()
                Thread.sleep(20)
            }
        }
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        FakeDocuments.volumes["5678-EF00"] = File(temporary.newFolder(), "autre").apply { mkdirs() }
        for (id in listOf(CARD, "5678-EF00")) context.contentResolver.takePersistableUriPermission(FakeDocuments.tree(id), read)
        context.contentResolver.takePersistableUriPermission(FakeDocuments.tree(SSD), read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        CopyMemory(context).card = FakeDocuments.tree(CARD)
        CopyMemory(context).ssd = FakeDocuments.tree(SSD)
        BackupModel.analyse(context)
        settle()
        assertTrue(BackupModel.state.value.toString(), BackupModel.state.value.prepared != null)

        CopyMemory(context).card = FakeDocuments.tree("5678-EF00")
        BackupModel.start(context, null, "Dolly", "Mont Granier", "Drone", send = false, allowMobileData = false)
        settle()
        assertEquals(null, BackupModel.state.value.prepared)
        assertEquals(null, BackupMemory(context).operation)
        assertFalse(CopyService.isBusy)
    }

    private fun proof(cardId: String, batchAtMs: Long, vararg hashes: String) = Delivery(cardId, batchAtMs, hashes.toSet())

    private fun arrived(batchAtMs: Long, vararg hashes: String) = QueueSnapshot(
        batches = listOf(QueueBatch(batchAtMs, "x", batchAtMs)),
        items = hashes.mapIndexed { i, sha -> item(i.toLong(), sha, ItemStatus.SENT, batchAtMs) },
    )

    private fun item(id: Long, sha: String, status: ItemStatus, batchId: Long = 1) = QueueItem(
        id = id, batchId = batchId, folderId = 1, name = "$id.MP4", location = "", parts = listOf(SourcePart("content://$id", 1)), size = 1,
        upload = UploadState(
            runId = "", sourceUri = "content://$id", name = "$id.MP4", mimeType = "video/mp4", parentId = "", startedAtMs = 0, size = 1,
            lastModified = null, sha256 = sha,
        ),
        status = status,
    )

    /** Ce que fait la fin d'une sauvegarde dont la relecture est prouvée, impossible sur Android simulé. */
    private fun recordAsSaved(root: File): String {
        val ssd = SsdStore(context, FakeDocuments.tree(SSD))
        val tree = FakeDocuments.volumes.entries.single { it.value == root }.key
        val print = PreparedBackup.inspect(SdCard(context, FakeDocuments.tree(tree)), ssd, 0).fingerprint
        val entries = root.walk().filter { it.isFile }.map { file ->
            val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            val path = "01 - Secours/2026/essai/${root.name}/${file.name}"
            File(disk, "ESAM/$path").apply { parentFile?.mkdirs() }.writeBytes(file.readBytes())
            IndexEntry(sha, file.length(), file.name, file.lastModified(), path, "x", "essai", isoInstant(0), print.id, cardPath = file.toRelativeString(root))
        }.toList()
        IndexStore(ssd).save(MediaIndex(IndexStore(ssd).peek().entries + entries))
        CardBook(ssd).save(createCardRecord(print, isoInstant(1), root.name).copy(contents = entries.mapTo(HashSet()) { it.sha256 }))
        return print.id
    }

    private fun chooseSupports(card: String = CARD) {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(FakeDocuments.tree(card), read)
        context.contentResolver.takePersistableUriPermission(FakeDocuments.tree(SSD), read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        CopyMemory(context).card = FakeDocuments.tree(card)
        CopyMemory(context).ssd = FakeDocuments.tree(SSD)
    }

    private fun watch(): PluggedCard {
        runBlocking { BackupModel.watchCard(context) }
        return BackupModel.state.value.plugged
    }

    /** Relecture complète, sans attendre que la précédente ait vieilli. */
    private fun replug(): PluggedCard {
        FakeDocuments.unplugged += CARD
        watch()
        FakeDocuments.unplugged.clear()
        return watch()
    }

    private fun hashesOf(cardId: String) = CardBook(SsdStore(context, FakeDocuments.tree(SSD))).load()!!.single { it.id == cardId }.contents!!.toTypedArray()

    /** Deux lecteurs branchés : le contrôle régulier de la carte tombe pendant que l'utilisateur en choisit une autre. */
    @Test
    fun `carte choisie pendant un controle, le choix n'est pas ecrase`() {
        FakeDocuments.volumes[OTHER] = temporary.newFolder().also { File(it, "GOPR0001.MP4").writeBytes(bytes(700, 8)) }
        chooseSupports()
        val memory = CopyMemory(context)
        FakeDocuments.before = { _, id -> if (id.startsWith("$CARD:")) memory.card = FakeDocuments.tree(OTHER) }
        BackupModel.presentCard(context, memory)
        assertEquals(FakeDocuments.tree(OTHER), memory.card)
    }

    /** Retire la carte et en remet une autre de même numéro de volume, entre deux contrôles : Android prévient, l'adresse ne change pas. */
    private fun swapCard() {
        sd.deleteRecursively()
        File(sd, "DCIM").mkdirs()
        File(sd, "DCIM/GOPR0001.MP4").writeBytes(bytes(700, 8))
        val volume = Uri.fromFile(sd)
        for (action in listOf(Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_MOUNTED)) context.sendBroadcast(Intent(action, volume))
        if (Looper.myLooper() == Looper.getMainLooper()) ShadowLooper.idleMainLooper()
    }

    @Test
    fun `carte remplacee entre deux controles par une autre de meme numero, le feu vert disparait`() {
        chooseSupports()
        val cardId = recordAsSaved(sd)
        assertTrue(CardBook(SsdStore(context, FakeDocuments.tree(SSD))).confirmOnDrive(cardId, hashesOf(cardId).toSet(), isoInstant(2)))
        assertTrue((replug() as PluggedCard.Known).balance.canFormat)
        swapCard()
        // Avant même le contrôle suivant, l'ancien bilan n'est plus affiché.
        assertEquals(PluggedCard.Unchecked, BackupModel.state.value.plugged)
        val other = watch() as PluggedCard.Known
        assertFalse("$other", other.balance.canFormat)
        assertEquals(CardState.NEVER_SAVED, other.balance.state)
    }

    @Test
    fun `carte remplacee pendant sa lecture, ce bilan n'est pas affiche`() {
        chooseSupports()
        val cardId = recordAsSaved(sd)
        assertTrue(CardBook(SsdStore(context, FakeDocuments.tree(SSD))).confirmOnDrive(cardId, hashesOf(cardId).toSet(), isoInstant(2)))
        FakeDocuments.unplugged += CARD
        watch()
        FakeDocuments.unplugged.clear()
        // Le contrôle lit le SSD après la carte : c'est là que la carte est remplacée.
        var swapped = false
        FakeDocuments.before = { action, id ->
            if (!swapped && action == "ouvrir:r" && id.startsWith("$SSD:")) {
                swapped = true
                swapCard()
                // Le fil principal, resté libre comme sur le téléphone, reçoit la nouvelle avant la fin de la lecture.
                Thread.sleep(500)
            }
        }
        val reading = thread { runBlocking { BackupModel.watchCard(context) } }
        while (reading.isAlive) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        assertTrue(swapped)
        val seen = BackupModel.state.value.plugged
        assertFalse("$seen", seen is PluggedCard.Known && seen.balance.canFormat)
    }

    @Test
    fun `carte remplacee apres l'analyse par une autre de meme numero, la sauvegarde relit la carte`() {
        fun settle() {
            val end = System.currentTimeMillis() + 20_000
            while (BackupModel.state.value.busy != null && System.currentTimeMillis() < end) {
                ShadowLooper.idleMainLooper()
                Thread.sleep(20)
            }
        }
        chooseSupports()
        watch()
        BackupModel.analyse(context)
        settle()
        assertTrue(BackupModel.state.value.prepared != null)
        swapCard()
        BackupModel.start(context, null, "Dolly", "Mont Granier", "Drone", send = false, allowMobileData = false)
        settle()
        assertEquals("l'analyse de l'autre carte ne sert pas", null, BackupModel.takePrepared())
    }

    @Test
    fun `carte branchee reconnue, le bilan d'une autre carte ne vaut pas pour elle`() {
        val other = File(temporary.newFolder(), "autre").apply { mkdirs() }
        File(other, "GOPR0001.MP4").writeBytes(bytes(700, 8))
        FakeDocuments.volumes[OTHER] = other
        chooseSupports(OTHER)
        chooseSupports()
        assertEquals(CardState.NEVER_SAVED, (watch() as PluggedCard.Known).balance.state)
        assertEquals("Ne pas formater : aucun fichier de cette carte n'est sur ce SSD.", BackupModel.state.value.plugged.advice)

        val cardId = recordAsSaved(sd)
        val hashes = hashesOf(cardId)
        BackupMemory(context).follow(proof(cardId, 7, *hashes))
        BackupMemory(context).operation = Operation(
            target, isoInstant(0), cardId, send = true, cardId = cardId,
            safety = CardSafety(complete = true, saved = 3, toSend = 3), batchAtMs = 7, hashes = hashes.toSet(),
        )
        assertEquals(1, (watch() as PluggedCard.Known).balance.copies)
        BackupMemory(context).conclude(context, arrived(7, *hashes))
        val mine = watch() as PluggedCard.Known
        assertTrue(mine.toString(), mine.isLast && mine.balance.canFormat)
        assertEquals(2, BackupMemory(context).operation?.safety?.copies)

        // Le bilan dit « deux copies », mais c'est l'autre carte qui est branchée.
        CopyMemory(context).card = FakeDocuments.tree(OTHER)
        val unknown = watch() as PluggedCard.Known
        assertFalse(unknown.toString(), unknown.isLast || unknown.balance.canFormat)
        assertEquals(CardState.NEVER_SAVED, unknown.balance.state)

        recordAsSaved(other)
        CopyMemory(context).card = FakeDocuments.tree(CARD)
        watch()
        CopyMemory(context).card = FakeDocuments.tree(OTHER)
        val known = watch() as PluggedCard.Known
        assertFalse(known.toString(), known.isLast || known.balance.canFormat)
        assertEquals(1, known.balance.copies)
        assertEquals(setOf("carte" to 2, "autre" to 1), BackupModel.state.value.cards.map { it.label to it.copies }.toSet())
        assertTrue(BackupModel.state.value.cards.none { it.canFormat })

        FakeDocuments.unplugged += SSD
        assertEquals(PluggedCard.SsdAbsent, watch())
        FakeDocuments.unplugged.clear()
        FakeDocuments.unplugged += OTHER
        FakeDocuments.unplugged += CARD
        assertEquals(PluggedCard.Absent, watch())
        FakeDocuments.unplugged.clear()

        // Un fichier disparaît du SSD : la carte n'a plus ses deux copies.
        CopyMemory(context).card = FakeDocuments.tree(CARD)
        assertTrue((watch() as PluggedCard.Known).balance.canFormat)
        assertTrue(File(disk, "ESAM/01 - Secours/2026/essai/carte/DJI_0002.SRT").delete())
        FakeDocuments.unplugged += CARD
        // L'appli passe à l'autre carte autorisée, seule branchée.
        assertFalse((watch() as PluggedCard.Known).isLast)
        FakeDocuments.unplugged.clear()
        CopyMemory(context).card = FakeDocuments.tree(CARD)
        val lost = (watch() as PluggedCard.Known).balance
        assertEquals("$lost", 1 to 0, lost.missing to lost.copies)
        assertEquals(CardState.INCOMPLETE, BackupModel.state.value.cards.single { it.label == "carte" }.state)
    }

    @Test
    fun `carte suivante lancee avant la fin de l'envoi, le bilan de la premiere se complete quand meme`() {
        chooseSupports()
        val cardId = recordAsSaved(sd)
        val hashes = hashesOf(cardId)
        val memory = BackupMemory(context)
        memory.follow(proof(cardId, 7, *hashes))
        // Une autre sauvegarde a commencé : l'opération n'est plus celle de cette carte.
        memory.operation = Operation(target, isoInstant(0), "carte-autre", send = true)

        // SSD débranché à la fin de l'envoi, puis file vidée : la preuve est gardée.
        FakeDocuments.unplugged += SSD
        assertEquals(null, memory.conclude(context, arrived(7, *hashes)))
        FakeDocuments.unplugged.clear()
        assertEquals(1, memory.deliveries.size)
        memory.settle(context, QueueSnapshot())
        assertEquals(emptyList<Delivery>(), memory.deliveries)
        assertTrue((watch() as PluggedCard.Known).balance.canFormat)
        // Une copie démarre : ce qui a été lu avant elle ne vaut plus.
        BackupModel.resume(context)
        val end = System.currentTimeMillis() + 20_000
        while (BackupModel.state.value.busy != null && System.currentTimeMillis() < end) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(20)
        }
        assertEquals(PluggedCard.Unchecked, BackupModel.state.value.plugged)
    }

    @Test
    fun `dossier renvoye a la main avant la fin, la carte recoit quand meme ses deux copies`() {
        chooseSupports()
        val cardId = recordAsSaved(sd)
        val hashes = hashesOf(cardId)
        val memory = BackupMemory(context)
        memory.follow(proof(cardId, 7, *hashes))
        memory.operation = Operation(
            target, isoInstant(0), cardId, send = true, cardId = cardId,
            safety = CardSafety(complete = true, saved = 3, toSend = 3), batchAtMs = 7, hashes = hashes.toSet(),
        )
        // Un fichier envoyé avec la carte, les deux autres passés dans le lot suivant, comme le fait la file.
        val batches = listOf(QueueBatch(1, "carte", 7), QueueBatch(2, "à la main", 9))
        fun queue(last: ItemStatus) = QueueSnapshot(
            batches,
            items = listOf(
                item(1, hashes[0], ItemStatus.SENT, 1), item(2, hashes[1], ItemStatus.SENT, 2), item(3, hashes[2], last, 2),
                item(4, "autre", ItemStatus.FAILED, 2),
            ),
        )
        memory.conclude(context, queue(ItemStatus.FAILED))
        assertEquals(1 to 2, memory.operation?.safety?.let { it.sendFailed to it.sent })
        assertFalse((replug() as PluggedCard.Known).balance.canFormat)
        memory.conclude(context, queue(ItemStatus.SENT))
        assertEquals(2, memory.operation?.safety?.copies)
        assertTrue((replug() as PluggedCard.Known).balance.canFormat)
        assertEquals(emptyList<Delivery>(), memory.deliveries)
    }

    @Test
    fun `reprise sur un autre SSD sans fiche, les fichiers d'une autre intervention ne sont pas dits en securite`() {
        chooseSupports()
        recordAsSaved(sd)
        // Ce SSD connaît les fichiers, mais pas la carte : rien n'y prouve un envoi.
        for (name in listOf("cartes.json", "cartes.copie.json")) assertTrue(File(disk, "ESAM/_systeme/$name").delete())
        val session = Session { }
        startJob(session)
        assertEquals(session.text, RunOutcome.VERIFIED, session.outcome)
        assertEquals(3, BackupMemory(context).operation?.safety?.older)
    }

    @Test
    fun `envoi d'avant la sauvegarde, il ne prouve rien pour elle`() {
        chooseSupports()
        val cardId = recordAsSaved(sd)
        val hashes = hashesOf(cardId)
        val memory = BackupMemory(context)
        memory.follow(proof(cardId, 7, *hashes))
        memory.settle(context, arrived(5, *hashes))
        assertEquals(1, (replug() as PluggedCard.Known).balance.copies)
        assertEquals(1, memory.deliveries.size)
    }

    @Test
    fun `copie du SSD differente de la carte, elle ne compte plus comme sauvegardee`() {
        chooseSupports()
        val cardId = recordAsSaved(sd)
        assertEquals(1, (replug() as PluggedCard.Known).balance.copies)
        val index = IndexStore(SsdStore(context, FakeDocuments.tree(SSD)))
        val bad = index.peek().entries.single { it.name == "DJI_0002.SRT" }
        // Abîmé sur place, à la même taille : seul l'envoi, qui relit tout, s'en aperçoit.
        val file = File(disk, "ESAM/${bad.path}")
        file.writeBytes(bytes(40, 99))
        fun failed(problem: String) = item(1, bad.sha256, ItemStatus.FAILED).let {
            QueueSnapshot(
                listOf(QueueBatch(1, "x", 7)),
                items = listOf(it.copy(name = bad.name, problem = problem, upload = it.upload.copy(startedAtMs = 10, sha256 = null, expectedSha256 = bad.sha256))),
            )
        }
        BackupMemory(context).settle(context, failed("Pas de réseau."))
        assertEquals("un échec d'envoi ne met pas la copie en cause", 1, (replug() as PluggedCard.Known).balance.copies)

        BackupMemory(context).settle(context, failed(DriveUpload.NOT_THE_CARD_COPY_TEXT))
        val balance = (replug() as PluggedCard.Known).balance
        assertEquals("$balance", CardState.INCOMPLETE to 1, balance.state to balance.missing)
        assertTrue("rien n'est effacé du SSD", file.exists())
        // Une copie refaite après cet échec compte, elle.
        index.save(MediaIndex(index.peek().entries + bad.copy(path = bad.path.replace("carte/", "carte 2/"), importedAt = isoInstant(20))))
        File(disk, "ESAM/${bad.path.replace("carte/", "carte 2/")}").apply { parentFile?.mkdirs() }.writeBytes(contents.getValue("DCIM/101MEDIA/DJI_0002.SRT"))
        BackupMemory(context).settle(context, failed(DriveUpload.NOT_THE_CARD_COPY_TEXT))
        assertEquals(1, (replug() as PluggedCard.Known).balance.copies)
    }

    @Test
    fun `copie abimee datee du futur par une horloge fausse, elle ne compte plus non plus`() {
        chooseSupports()
        recordAsSaved(sd)
        val index = IndexStore(SsdStore(context, FakeDocuments.tree(SSD)))
        val tomorrow = isoInstant(System.currentTimeMillis() + 86_400_000)
        index.save(MediaIndex(index.peek().entries.map { it.copy(importedAt = tomorrow) }))
        val bad = index.peek().entries.single { it.name == "DJI_0002.SRT" }
        val failed = item(1, bad.sha256, ItemStatus.FAILED).let {
            it.copy(
                name = bad.name, problem = DriveUpload.NOT_THE_CARD_COPY_TEXT,
                upload = it.upload.copy(startedAtMs = System.currentTimeMillis(), sha256 = null, expectedSha256 = bad.sha256),
            )
        }
        BackupMemory(context).settle(context, QueueSnapshot(listOf(QueueBatch(1, "x", 7)), items = listOf(failed)))
        val balance = (replug() as PluggedCard.Known).balance
        assertEquals("$balance", CardState.INCOMPLETE to 1, balance.state to balance.missing)
    }

    @Test
    fun `carte vide branchee, rien a sauvegarder et non pas debranchee`() {
        sd.deleteRecursively()
        sd.mkdirs()
        val volumes = shadowOf(context.getSystemService(StorageManager::class.java))
        fun mount(state: String) {
            volumes.resetStorageVolumeList()
            volumes.addStorageVolume(StorageVolumeBuilder(CARD, sd, "Carte", Process.myUserHandle(), state).setIsRemovable(true).setFsUuid(CARD).build())
        }
        chooseSupports()
        assertEquals(PluggedCard.Absent, watch())
        for (state in listOf(Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY)) {
            mount(state)
            val card = watch()
            assertEquals("$state : $card", CardState.EMPTY, (card as PluggedCard.Known).balance.state)
            assertEquals("Rien à sauvegarder : cette carte est vide.", card.advice)
            mount(Environment.MEDIA_UNMOUNTED)
            assertEquals(PluggedCard.Absent, watch())
        }
    }

    @Test
    fun `meme contenu envoye deux fois, ne vaut pas deux copies de tout`() {
        val (a, b) = "a".repeat(64) to "b".repeat(64)
        BackupMemory(context).operation = Operation(
            target, isoInstant(0), "carte-1", send = true,
            safety = CardSafety(complete = true, saved = 2, toSend = 2), batchAtMs = 5, hashes = setOf(a, b),
        )
        val queue = QueueSnapshot(
            batches = listOf(QueueBatch(1, "x", 5)),
            items = listOf(item(1, a, ItemStatus.SENT), item(2, a, ItemStatus.SENT), item(3, b, ItemStatus.FAILED)),
        )
        val text = BackupMemory(context).conclude(context, queue)
        assertEquals(1, BackupMemory(context).operation?.safety?.copies)
        assertTrue(text, "Ne pas formater" in text.orEmpty())
    }

    @Test
    fun `code source, rien ne peut ecrire sur la carte`() {
        for (type in listOf(CardSource::class.java, ReadableFile::class.java, ReadChannel::class.java, VerificationChannel::class.java, SdCard::class.java)) {
            val names = type.methods.map { it.name }
            assertTrue("$type : $names", names.none { Regex("(?i)write|delete|create|rename|save|remove|commit|discard|append").containsMatchIn(it) })
        }
        val sources = File("src/main/kotlin/fr/julok/esamsauvegarde")
        assertTrue(sources.isDirectory)
        val modifying = Regex(
            "createDocument|deleteDocument|renameDocument|moveDocument|copyDocument|removeDocument|openOutputStream|" +
                "[rR]esolver\\.(delete|insert|update|bulkInsert)\\(|\"(rw|w|wt|wa|rwt)\"|RandomAccessFile|MANAGE_EXTERNAL_STORAGE",
        )
        val files = sources.walk().filter { it.extension == "kt" && modifying.containsMatchIn(it.readText()) }.map { it.name }.toSet()
        // Les seuls fichiers qui modifient un support, tous côté SSD. Un ajout ici se relit avec soin.
        assertEquals(setOf("Ssd.kt", "Supports.kt", "DescriptorChannels.kt"), files)
        // « Supports.kt » contient aussi la carte : sa partie ne doit rien modifier.
        val text = File(sources, "backup/Supports.kt").readText()
        val card = text.substringAfter("internal class SdCard").substringBefore("internal class SsdStore")
        assertTrue(card.length > 500)
        assertFalse(modifying.containsMatchIn(card))
        assertFalse(modifying.containsMatchIn(File(sources, "copy/Card.kt").readText()))
    }

    private companion object {
        const val CARD = "1234-ABCD"
        const val SSD = "SSD1-0001"
        const val OTHER = "5678-EF00"
    }
}
