// Envoi côté Android : base relue, réseau choisi, attente de la copie, confidentialité. Google est absent ici.
package fr.julok.esamsauvegarde

import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.DocumentsContract
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.drive.GoogleAuth
import fr.julok.esamsauvegarde.drive.JobNetwork
import fr.julok.esamsauvegarde.run.JournalStore
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.run.RunOutcome
import fr.julok.esamsauvegarde.send.QueueFeed
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import fr.julok.esamsauvegarde.send.openPersistence
import java.io.File
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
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
    @get:Rule
    val temporary = TemporaryFolder()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val worker = Executors.newSingleThreadExecutor()

    @After
    fun stop() {
        QueueFeed.set(null)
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
        assertTrue(service.onStartJob(parameters()))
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

    private fun waitUntil(condition: () -> Boolean) {
        val limit = System.nanoTime() + 20_000_000_000
        while (!condition()) {
            assertTrue("Trop long", System.nanoTime() < limit)
            Thread.sleep(20)
        }
    }

    /** Android ne permet pas d'en créer : seuls les champs lus par le service sont remplis. */
    private fun parameters(): JobParameters {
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
}
