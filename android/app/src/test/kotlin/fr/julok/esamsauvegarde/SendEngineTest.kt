// Envoi côté Android : base relue, réseau choisi, attente de la copie, confidentialité. Google est absent ici.
package fr.julok.esamsauvegarde

import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.DocumentsContract
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import fr.julok.esamsauvegarde.backup.BackupMemory
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.backup.Operation
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SendReadiness.Level
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.drive.DriveFolder
import fr.julok.esamsauvegarde.drive.DriveSettings
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.GoogleAuth
import fr.julok.esamsauvegarde.drive.JobNetwork
import fr.julok.esamsauvegarde.run.JournalStore
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.send.QueueFeed
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendCheck
import fr.julok.esamsauvegarde.send.SendJobService
import fr.julok.esamsauvegarde.send.SendModel
import fr.julok.esamsauvegarde.send.failureGroups
import fr.julok.esamsauvegarde.send.openPersistence
import java.io.File
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SendEngineTest {
    @get:Rule(order = 0)
    val temporary = TemporaryFolder()

    @get:Rule(order = 1)
    val fresh = FreshApp()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val worker = Executors.newSingleThreadExecutor()

    @After
    fun stop() {
        worker.shutdown()
    }

    /** Room refuse de travailler sur le fil de l'écran. */
    private fun <T> onWorker(action: () -> T): T = worker.submit(Callable { action() }).get()

    private fun plan(vararg names: String) = SendPlan(
        "Dolly",
        names.map { PlannedFile(listOf("Dolly"), it, listOf(SourcePart("content://ssd/$it", 10)), 10, 1, "video/mp4", "ab".repeat(32)) },
    )

    @Test
    fun `file relue a l'identique apres fermeture, fichiers rejoints compris`() = onWorker {
        val file = File(temporary.root, "envoi.db")
        val queue = UploadQueue(openPersistence(context, file))
        val target = TargetFolder("annee", "2026")
        queue.add(plan("A.MP4", "B.MP4"), target, 1)
        val (a, b) = queue.state.value.items
        queue.modify(a.id) {
            it.copy(upload = it.upload.copy(sessionUri = "https://www.googleapis.com/x?upload_id=1", confirmedBytes = 7))
        }
        queue.modify(b.id) { it.copy(status = ItemStatus.FAILED, attempts = 4, problem = "Drive plein") }
        val second = queue.add(plan("A.MP4", "B.MP4", "C.MP4"), target, 2)
        val reopened = UploadQueue(openPersistence(context, file)).state.value
        assertEquals(queue.state.value, reopened)
        assertEquals(3, reopened.items.size)
        assertTrue(reopened.items.all { it.batchId == second?.id && it.status == ItemStatus.PENDING })
        assertEquals("L'avancement est gardé", 7, reopened.items.first().upload.confirmedBytes)
        assertTrue(reopened.items.all { it.upload.expectedSha256 == "ab".repeat(32) })
    }

    /** Base de la version installée : mêmes tables, aucune ligne pour ces exemplaires. */
    @Test
    fun `exemplaire sans ligne garde apres un retrait, une file videe et un redemarrage`() = onWorker {
        val file = File(temporary.root, "envoi.db")
        fun open() = UploadQueue(openPersistence(context, file))
        val queue = open()
        queue.add(plan("A.MP4", "B.MP4"), TargetFolder("annee", "2026"), 1)
        queue.updateSettings { it.copy(paused = true) }
        assertEquals(queue.state.value, open().state.value)
        queue.state.value.items.forEach { item -> queue.modify(item.id) { it.copy(upload = it.upload.copy(sessionUri = "https://exemple/${item.id}")) } }
        queue.remove(setOf(queue.state.value.items.first().id))
        assertEquals(1, queue.state.value.loose.size)
        assertEquals(queue.state.value, open().state.value)
        queue.clear()
        assertEquals(2, queue.state.value.loose.size)
        assertEquals(queue.state.value, open().state.value)
        assertFalse("les réglages repartent de zéro", open().state.value.settings.paused)
    }

    @Test
    fun `dossier change, deux lignes du meme fichier reunies, puis relues a l'identique`() = onWorker {
        val file = File(temporary.root, "envoi.db")
        val queue = UploadQueue(openPersistence(context, file))
        val next = TargetFolder("neuf", "2026")
        queue.add(plan("A.MP4", "B.MP4"), TargetFolder("annee", "2026"), 1)
        queue.add(plan("A.MP4"), next, 2)
        queue.retarget(queue.state.value.folders.first { it.driveId == "annee" }.id, next)
        assertEquals(listOf("A.MP4", "B.MP4"), queue.state.value.items.map { it.name }.sorted())
        assertEquals(queue.state.value, UploadQueue(openPersistence(context, file)).state.value)
    }

    @Test
    fun `Wi-Fi uniquement demande a Android, envoi garde apres un redemarrage`() {
        onWorker {
            val queue = QueueStore.get(context)
            queue.clear()
            queue.add(plan("A.MP4"), TargetFolder("annee", "2026"), 1)
            for (mobile in listOf(false, true)) {
                queue.updateSettings { it.copy(allowMobileData = mobile) }
                assertTrue(SendJobService.schedule(context, queue))
                val job = context.getSystemService(JobScheduler::class.java).getPendingJob(SendJobService.JOB_ID)
                assertNotNull(job)
                assertTrue(job!!.isPersisted && job.isUserInitiated)
                assertEquals(10_000, job.initialBackoffMillis)
                val request = job.requiredNetwork!!
                assertEquals(!mobile, request.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                assertTrue(request.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            }
            queue.clear()
        }
    }

    @Test
    fun `envoi en cours avec les donnees mobiles, un nouvel envoi en Wi-Fi uniquement le coupe`() {
        val jobs = context.getSystemService(JobScheduler::class.java)
        fun wifiOnly() = jobs.getPendingJob(SendJobService.JOB_ID)!!.requiredNetwork!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val queue = onWorker { QueueStore.get(context).also { it.clear() } }
        // La copie va encore remplir la file : l'envoi attend dans son service, avec le réseau de son départ.
        QueueFeed.set(Coming(1, 10))
        onWorker { queue.updateSettings { it.copy(allowMobileData = true) } }
        assertTrue(SendJobService.schedule(context, queue))
        val service = Robolectric.buildService(SendJobService::class.java).create().get()
        service.onBind(null)
        assertTrue(service.onStartJob(jobParameters()))
        val posted = jobs.getPendingJob(SendJobService.JOB_ID)
        assertTrue(SendJobService.schedule(context, queue))
        assertTrue("Même choix : l'envoi en cours n'est pas coupé", posted === jobs.getPendingJob(SendJobService.JOB_ID))
        assertTrue(SendJobService.running.value)
        assertFalse(wifiOnly())

        onWorker { queue.updateSettings { it.copy(allowMobileData = false) } }
        assertTrue(SendJobService.schedule(context, queue))
        assertTrue("Android ne doit plus donner que du Wi-Fi", wifiOnly())
        waitUntil { !SendJobService.running.value }
        QueueFeed.set(null)
        onWorker { queue.clear() }
    }

    @Test
    fun `ligne de la file illisible, gardee en echec avec quoi faire`() = onWorker {
        val file = File(temporary.root, "envoi.db")
        val queue = UploadQueue(openPersistence(context, file))
        val target = TargetFolder("annee", "2026")
        queue.add(plan("A.MP4", "B.MP4", "C.MP4", "D.MP4"), target, 1)
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { base ->
            base.execSQL("UPDATE items SET upload = '{' WHERE name = 'B.MP4'")
            base.execSQL("UPDATE items SET parts = '[' WHERE name = 'C.MP4'")
            base.execSQL("UPDATE items SET status = 'AUTRE' WHERE name = 'D.MP4'")
        }

        val reopened = UploadQueue(openPersistence(context, file))
        val items = reopened.state.value.items
        assertEquals(listOf("A.MP4", "B.MP4", "C.MP4", "D.MP4"), items.map { it.name })
        assertEquals(listOf(ItemStatus.PENDING) + List(3) { ItemStatus.FAILED }, items.map { it.status })
        assertTrue("Le dernier passage ne les relance pas", items.drop(1).all { it.lastPassDone && it.parts.isNotEmpty() })
        val group = failureGroups(items).single()
        assertEquals(3, group.items.size)
        assertFalse(group.canRetry)
        assertTrue(group.advice, group.advice.contains("Gardez la carte"))

        // Remis dans l'envoi : le fichier repart, et la suite de la file s'enregistre toujours.
        reopened.add(plan("B.MP4", "E.MP4"), target, 2)
        val after = UploadQueue(openPersistence(context, file)).state.value
        assertEquals(reopened.state.value, after)
        assertEquals(ItemStatus.PENDING, after.items.single { it.name == "B.MP4" }.status)
        assertEquals("ab".repeat(32), after.items.single { it.name == "B.MP4" }.upload.expectedSha256)
        assertEquals(5, after.items.size)
    }

    @Test
    fun `file impossible a ouvrir, l'appli reste ouverte et le dit`() {
        File(context.noBackupFilesDir, "envoi.db").mkdirs()
        SendModel.open(context)
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
        // Affichée juste après le message de l'écran, depuis un autre fil.
        waitUntil { SendModel.state.value.error != null && notifications.allNotifications.isNotEmpty() }
        val shown = notifications.allNotifications.single()
        assertTrue("${shown.extras.getCharSequence(Notification.EXTRA_TEXT)}".contains("file d'envoi"))
    }

    @Test
    fun `file impossible a ouvrir pendant la copie, reconnexion et donnees mobiles ne ferment pas l'appli`() {
        File(context.noBackupFilesDir, "envoi.db").mkdirs()
        val target = BackupTarget("2026", "2026-10-18 Dolly - Mont Granier", "Drone")
        BackupMemory(context).operation = Operation(target, "2026-10-18T10:00:00.000Z", "carte", send = true)
        val crash = AtomicReference<Throwable?>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crash.set(e) }
        try {
            for (action in listOf(BackupModel::reconnected, BackupModel::allowMobileData)) {
                BackupModel.leave()
                action(context)
                waitUntil { crash.get() != null || BackupModel.state.value.error != null }
                assertNull(crash.get())
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun `sans reseau donne par Android, les donnees mobiles ne servent pas en Wi-Fi uniquement`() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, capabilities)
        val dns = JobNetwork.httpFor(context, null, allowMobileData = false).dns
        assertThrows(UnknownHostException::class.java) { dns.lookup("localhost") }
        assertTrue(JobNetwork.httpFor(context, null, allowMobileData = true).dns.lookup("localhost").isNotEmpty())
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        assertTrue(dns.lookup("localhost").isNotEmpty())
    }

    @Test
    fun `panne des services Google pendant l'envoi, ni echec du fichier ni refus invente`() {
        fun kind(code: Int, detail: String = "") =
            GoogleAuth.duringSend(GoogleAuth.explain(ApiException(Status(code, detail)))).let { it.kind to it.noAnswer }
        val later = DriveErrorKind.TEMPORARY to true
        val stop = DriveErrorKind.AUTHORIZATION_REQUIRED to false
        assertEquals(later, kind(CommonStatusCodes.NETWORK_ERROR))
        assertEquals(later, kind(CommonStatusCodes.ERROR))
        assertEquals(later, kind(CommonStatusCodes.CANCELED))
        assertEquals(stop, kind(CommonStatusCodes.DEVELOPER_ERROR))
        assertEquals(stop, kind(CommonStatusCodes.ERROR, "access_denied"))
        assertEquals(stop, kind(CommonStatusCodes.SIGN_IN_REQUIRED))
    }

    @Test
    fun `aucun jeton, compte ni identifiant dans le journal, les exports et les notifications`() {
        val secrets = listOf(
            "ya29.a0AfH6SMBexempleDeJeton", "benevole@example.org", "1AbCdEfGhIjKlMnOpQrStUvWxYz012345", "AEnB2UqSessionSecrete9",
        )
        val session = checkNotNull(RunHub.start(context, RunKind.QUEUE, "File d'envoi"))
        session.log("essai", mapOf("token" to secrets[0], "email" to secrets[1], "folder_id" to secrets[2]))
        session.log("essai", mapOf("detail" to "Bearer ${secrets[0]} pour ${secrets[1]} dans ${secrets[2]}"))
        session.message("https://www.googleapis.com/upload/drive/v3/files?upload_id=${secrets[3]}")
        session.finish(RunOutcome.PARTIAL, "Fin")
        val store = JournalStore(context)
        val written = (store.prepareExport(session.runId) + store.file(session.runId)).map { it.name to it.readText() }
        assertEquals(3, written.count { it.second.isNotEmpty() })
        for ((name, text) in written) secrets.forEach { assertFalse("$name : $it", text.contains(it)) }

        // Les notifications reprennent les phrases de l'appli : mêmes règles.
        RunNotifications.ensureChannels(context)
        RunNotifications.actionNeeded(context, RunKind.QUEUE, "Dossier ${secrets[2]} de ${secrets[1]}")
        val shown = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.joinToString {
            "${it.extras.getCharSequence(Notification.EXTRA_TEXT)} ${it.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)}"
        }
        assertTrue(shown.contains("Dossier"))
        secrets.forEach { assertFalse("notification : $it", shown.contains(it)) }
    }

    /**
     * Téléphone verrouillé : le travail posé au départ attend dans son service, puis part au premier fichier
     * vérifié. SSD absent à ce moment-là : l'envoi attend encore, et reprend seul à son retour.
     */
    @Test
    @Config(sdk = [34], shadows = [ShadowFileCalls::class])
    fun `envoi pose pendant la copie, attend le premier fichier puis le SSD, et demarre seul`() {
        FakeDocuments.install()
        val disk = temporary.newFolder("ssd")
        File(disk, "A.MP4").writeText("contenu")
        FakeDocuments.volumes["SSD1-0001"] = disk
        FakeDocuments.unplugged += "SSD1-0001"
        val address = DocumentsContract.buildDocumentUriUsingTree(FakeDocuments.tree("SSD1-0001"), "SSD1-0001:A.MP4").toString()

        val queue = onWorker { QueueStore.get(context).also { it.clear() } }
        QueueFeed.set(Coming(1, 10))
        val service = Robolectric.buildService(SendJobService::class.java).create().get()
        service.onBind(null)
        assertTrue(service.onStartJob(jobParameters()))
        Thread.sleep(1_500)
        assertTrue("Une file vide attend la copie", SendJobService.running.value)
        assertNull(queue.state.value.settings.runId)

        onWorker {
            val file = PlannedFile(emptyList(), "A.MP4", listOf(SourcePart(address, 7)), 7, null, "video/mp4")
            queue.add(SendPlan("Dolly", listOf(file)), TargetFolder("annee", "2026"), 1)
        }
        waitUntil { RunHub.runs.value.send?.needsAction == true }
        assertTrue(RunHub.runs.value.send!!.message.startsWith("SSD débranché"))

        // Aucun compte ici : une fois le SSD revenu, l'envoi demande un jeton, puis explique quoi faire.
        FakeDocuments.unplugged.clear()
        waitUntil { !SendJobService.running.value }
        val state = queue.state.value
        assertTrue(state.settings.blockedBy.orEmpty(), state.settings.blockedBy.orEmpty().contains("reconnectez-vous"))
        assertEquals("Le fichier n'est pas en cause", ItemStatus.PENDING, state.items.single().status)
        assertEquals(0, state.items.single().attempts)
        onWorker { queue.clear() }
    }

    /** L'envoi se ferme, mais Android le croit encore en cours : reposer le même travail l'interromprait avant son bilan. */
    @Test
    @Config(sdk = [34], shadows = [ShadowFileCalls::class])
    fun `envoi demande pendant la fermeture du precedent, pose seulement apres sa fin`() {
        FakeDocuments.install()
        val disk = temporary.newFolder("ssd")
        File(disk, "A.MP4").writeText("contenu")
        FakeDocuments.volumes["SSD1-0001"] = disk
        val address = DocumentsContract.buildDocumentUriUsingTree(FakeDocuments.tree("SSD1-0001"), "SSD1-0001:A.MP4").toString()
        val queue = onWorker {
            QueueStore.get(context).also {
                it.clear()
                val file = PlannedFile(emptyList(), "A.MP4", listOf(SourcePart(address, 7)), 7, null, "video/mp4")
                it.add(SendPlan("Dolly", listOf(file)), TargetFolder("annee", "2026"), 1)
            }
        }
        val jobs = context.getSystemService(JobScheduler::class.java)
        val asked = AtomicBoolean()
        val early = AtomicBoolean()
        val watch = CoroutineScope(Dispatchers.Unconfined)
        watch.launch {
            RunHub.runs.map { it.send }.collect { run ->
                if (run?.outcome != null && asked.compareAndSet(false, true)) {
                    assertTrue(SendJobService.schedule(context, queue))
                    early.set(jobs.getPendingJob(SendJobService.JOB_ID) != null)
                }
            }
        }
        val service = Robolectric.buildService(SendJobService::class.java).create().get()
        service.onBind(null)
        service.onStartJob(jobParameters())
        waitUntil { !SendJobService.running.value }
        watch.cancel()
        assertTrue(asked.get())
        assertFalse("posé avant la fin du précédent", early.get())
        assertNotNull(jobs.getPendingJob(SendJobService.JOB_ID))
        onWorker { queue.clear() }
    }

    /** SSD resté débranché : ni sonnerie ni historique à chaque essai d'Android, et la relance reste demandée. */
    @Test
    @Config(sdk = [34], shadows = [ShadowFileCalls::class])
    fun `SSD absent depuis longtemps, controle court et discret, puis nouvel essai demande a Android`() {
        FakeDocuments.install()
        val disk = temporary.newFolder("ssd")
        FakeDocuments.volumes["SSD1-0001"] = disk
        FakeDocuments.unplugged += "SSD1-0001"
        val address = DocumentsContract.buildDocumentUriUsingTree(FakeDocuments.tree("SSD1-0001"), "SSD1-0001:A.MP4").toString()
        val queue = onWorker {
            QueueStore.get(context).also {
                it.clear()
                val file = PlannedFile(emptyList(), "A.MP4", listOf(SourcePart(address, 7)), 7, null, "video/mp4")
                it.add(SendPlan("Dolly", listOf(file)), TargetFolder("annee", "2026"), 1)
                it.updateSettings { settings -> settings.copy(blockedBy = SendJobService.SSD_AWAY) }
            }
        }
        val before = RunHub.runs.value.send
        val service = Robolectric.buildService(SendJobService::class.java).create().get()
        service.onBind(null)
        service.onStartJob(jobParameters())
        waitUntil { !SendJobService.running.value }
        assertTrue(shadowOf(service).isJobFinished)
        assertTrue("Android doit relancer", shadowOf(service).isRescheduleNeeded)
        assertEquals(before, RunHub.runs.value.send)
        assertEquals(SendJobService.SSD_AWAY, queue.state.value.settings.blockedBy)
        assertEquals(0, queue.state.value.items.single().attempts)

        // Rebranché : le même essai d'Android suffit, sans aucun appui.
        File(disk, "A.MP4").writeText("contenu")
        FakeDocuments.unplugged.clear()
        service.onStartJob(jobParameters())
        waitUntil { !SendJobService.running.value }
        assertTrue(queue.state.value.settings.blockedBy.orEmpty().contains("reconnectez-vous"))
        onWorker { queue.clear() }
    }

    @Test
    @Config(sdk = [34], shadows = [ShadowFileCalls::class])
    fun `nouvel envoi demande avant la fin du precedent, il attend son tour`() {
        FakeDocuments.install()
        val disk = temporary.newFolder("ssd")
        File(disk, "A.MP4").writeText("contenu")
        FakeDocuments.volumes["SSD1-0001"] = disk
        val address = DocumentsContract.buildDocumentUriUsingTree(FakeDocuments.tree("SSD1-0001"), "SSD1-0001:A.MP4").toString()
        val queue = onWorker {
            QueueStore.get(context).also {
                it.clear()
                val file = PlannedFile(emptyList(), "A.MP4", listOf(SourcePart(address, 7)), 7, null, "video/mp4")
                it.add(SendPlan("Dolly", listOf(file)), TargetFolder("annee", "2026"), 1)
            }
        }
        // Le premier envoi est retenu en pleine lecture du SSD, là où un arrêt ne peut pas le couper.
        val reading = AtomicInteger()
        val release = CountDownLatch(1)
        FakeDocuments.before = { action, _ -> if (action.startsWith("ouvrir")) { reading.incrementAndGet(); release.await() } }
        val service = Robolectric.buildService(SendJobService::class.java).create().get()
        service.onBind(null)
        service.onStartJob(jobParameters())
        waitUntil { reading.get() == 1 }
        val first = RunHub.runs.value.send!!.runId
        service.onStopJob(jobParameters())
        service.onStartJob(jobParameters())
        try {
            Thread.sleep(1_500)
            assertEquals("un seul envoi lit le fichier", 1, reading.get())
            assertEquals(first, RunHub.runs.value.send!!.runId)
        } finally {
            release.countDown()
        }
        waitUntil { reading.get() > 1 && !SendJobService.running.value }
        assertTrue(queue.state.value.settings.blockedBy.orEmpty().contains("reconnectez-vous"))
        onWorker { queue.clear() }
    }

    @Test
    fun `dossier de l'intervention choisi selon son annee, meme apres un changement de dossier`() {
        // Deux magasins neufs : ce qui est relu du disque, pas ce qui est en mémoire.
        fun open() = DriveSettingsStore::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(context)
        val old = DriveFolder("d26", "2026", "drive")
        val new = DriveFolder("d27", "2027", "drive")
        open().update { DriveSettings(email = "a").choosing(old).choosing(new) }
        val read = open().settings.value
        assertEquals(new, read.folder)
        assertEquals(old, read.folderFor(2026))
        assertEquals(new, read.folderFor(2027))
        assertEquals("Année jamais désignée : le dossier actuel", new, read.folderFor(2025))
        assertEquals(listOf(new), read.choosing(old).olderFolders)
    }

    @Test
    fun `controle avant le depart, ce qui manque est dit et le reseau absent ne bloque pas`() {
        val store = DriveSettingsStore.get(context)
        fun check(mobile: Boolean, tokens: AccessTokens) = runBlocking { SendCheck.run(context, mobile, 2026, tokens) }
        val refused = tokens(DriveErrorKind.AUTHORIZATION_REQUIRED)
        val silent = tokens(DriveErrorKind.TEMPORARY)
        store.update { DriveSettings() }
        assertEquals(Level.ACTION, check(true, silent).level)

        store.update { it.copy(email = "a", folder = DriveFolder("d", "2027", null)) }
        val expired = check(true, refused)
        assertEquals(Level.ACTION, expired.level)
        assertEquals("Reconnectez-vous.", expired.text)

        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, capabilities)
        val wifiOnly = check(false, silent)
        assertEquals(Level.WARNING, wifiOnly.level)
        assertTrue(wifiOnly.text, wifiOnly.text.contains("Pas de Wi-Fi") && wifiOnly.text.contains("« 2026 »"))
        assertFalse(check(true, silent).text.contains("Pas de Wi-Fi"))
        shadowOf(capabilities).removeCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        assertTrue(check(true, silent).text.contains("Pas d'Internet"))
        store.update { DriveSettings() }
    }

    private fun tokens(kind: DriveErrorKind) = object : AccessTokens {
        override fun current(): String = throw DriveException(kind, "essai", "Reconnectez-vous.")
        override fun invalidate(rejected: String) = Unit
    }

    /** Copie et envoi ensemble mesurent tous deux la batterie : une seule sonnerie, retirée au retour du courant. */
    @Test
    fun `batterie faible pendant un travail, une alerte qui part au rebranchement`() {
        val battery = shadowOf(context.getSystemService(BatteryManager::class.java))
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
        battery.setIsCharging(false)
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 18)
        val session = checkNotNull(RunHub.start(context, RunKind.BACKUP, "Carte"))
        waitUntil { notifications.getNotification(RunNotifications.BATTERY_ID) != null }
        val text = notifications.getNotification(RunNotifications.BATTERY_ID).extras.getCharSequence(Notification.EXTRA_TEXT)
        assertTrue("$text", "$text".contains("18 %"))
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel(RunNotifications.BATTERY_ID)
        val send = checkNotNull(RunHub.start(context, RunKind.QUEUE, "File", alongside = true))
        Thread.sleep(2_500)
        assertNull("Déjà dit", notifications.getNotification(RunNotifications.BATTERY_ID))
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 9)
        waitUntil { notifications.getNotification(RunNotifications.BATTERY_ID) != null }
        battery.setIsCharging(true)
        waitUntil { notifications.getNotification(RunNotifications.BATTERY_ID) == null }
        send.finish(RunOutcome.CANCELLED, "")
        session.finish(RunOutcome.CANCELLED, "")
    }

    /** La phrase du moteur sert à reconnaître ce cas à l'écran : ce test casse si elle change. */
    @Test
    @Config(sdk = [34], shadows = [ShadowFileCalls::class])
    fun `fichier du SSD different de la carte, a recopier, vol nomme une seule fois au bilan et dans la notification`() {
        FakeDocuments.install()
        val name = "DJI_20261018143205_0001_W.MP4"
        val disk = temporary.newFolder("ssd")
        File(disk, name).writeText("abime")
        FakeDocuments.volumes["SSD1-0001"] = disk
        val address = DocumentsContract.buildDocumentUriUsingTree(FakeDocuments.tree("SSD1-0001"), "SSD1-0001:$name").toString()
        val expected = "ab".repeat(32)
        val queue = onWorker {
            QueueStore.get(context).also {
                it.clear()
                val file = PlannedFile(emptyList(), name, listOf(SourcePart(address, 5)), 5, null, "video/mp4", expected)
                it.add(SendPlan("Dolly", listOf(file)), TargetFolder("annee", "2026"), 7)
            }
        }
        BackupMemory(context).operation = Operation(
            BackupTarget("2026", "2026-10-18 Dolly - Vif", "Drone"), "2026-10-18T10:00:00.000Z", "carte-1", send = true,
            safety = CardSafety(complete = true, saved = 1, toSend = 1), batchAtMs = 7, hashes = setOf(expected),
        )
        RunNotifications.ensureChannels(context)
        val service = Robolectric.buildService(SendJobService::class.java).create().get()
        service.onBind(null)
        service.onStartJob(jobParameters())
        waitUntil { !SendJobService.running.value }
        val group = failureGroups(queue.state.value.items).single()
        assertFalse(group.cause, group.canRetry)
        val run = RunHub.runs.value.send!!
        assertEquals(RunOutcome.PARTIAL, run.outcome)
        assertEquals(run.message, 1, Regex("Vol 0001").findAll(run.message).count())
        assertTrue(run.message, "Ne pas formater" in run.message)
        val shown = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications
            .mapNotNull { it.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() }
        assertTrue(shown.toString(), shown.any { "Vol 0001 du 18/10/2026 à 14 h 32 : il manque $name" in it })
        onWorker { queue.clear() }
        BackupMemory(context).operation = null
    }

    private fun waitUntil(condition: () -> Boolean) {
        val limit = System.nanoTime() + 20_000_000_000
        while (!condition()) {
            assertTrue("Trop long", System.nanoTime() < limit)
            Thread.sleep(20)
        }
    }
}

/** Android ne permet pas d'en créer : seuls les champs lus par le service sont remplis. */
internal fun jobParameters(): JobParameters {
    val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
    val params = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
        .invoke(unsafe, JobParameters::class.java) as JobParameters
    ReflectionHelpers.setField(params, "jobId", SendJobService.JOB_ID)
    val callback = Class.forName("android.app.job.IJobCallback")
    ReflectionHelpers.setField(params, "callback", ReflectionHelpers.createNullProxy(callback).asBinder())
    return params
}

private fun Any.asBinder(): Any = ReflectionHelpers.createDelegatingProxy(android.os.IBinder::class.java, object {
    @Suppress("unused")
    fun queryLocalInterface(@Suppress("UNUSED_PARAMETER") name: String): Any = this@asBinder
})
