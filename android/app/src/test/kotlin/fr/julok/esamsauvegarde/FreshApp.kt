// L'appli comme au premier lancement : aucun test n'hérite de ce qu'un autre a laissé en mémoire.
package fr.julok.esamsauvegarde

import android.os.Looper
import fr.julok.esamsauvegarde.backup.BackupJob
import fr.julok.esamsauvegarde.backup.BackupModel
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.CopyService
import fr.julok.esamsauvegarde.copy.UnplugWatcher
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.queue.SendReadiness
import fr.julok.esamsauvegarde.desk.DeskModel
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.drive.GoogleAuth
import fr.julok.esamsauvegarde.drive.UploadJobService
import fr.julok.esamsauvegarde.drive.UploadStateFile
import fr.julok.esamsauvegarde.files.FilesModel
import fr.julok.esamsauvegarde.files.FilesUi
import fr.julok.esamsauvegarde.run.BatteryAlert
import fr.julok.esamsauvegarde.run.RunHub
import fr.julok.esamsauvegarde.send.QueueFeed
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import fr.julok.esamsauvegarde.send.SendModel
import java.lang.reflect.Field
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf

/**
 * Android simulé redonne un téléphone neuf à chaque test, mais garde les objets de l'appli (`FilesModel`, `RunHub`,
 * réglages de Drive...) d'un test et d'une classe à l'autre. L'ordre des classes changeait donc les résultats, et
 * Gradle le change tout seul : il lance d'abord celles qui ont échoué la fois d'avant.
 *
 * À placer autour de la règle qui ouvre l'écran (`order` plus petit) : l'écran fermé ne relance plus rien. La remise
 * à zéro attend la fin réelle du travail en arrière-plan, qui sinon écrirait dans l'appli du test suivant.
 *
 * Les champs sont nommés : en renommer un dans l'appli fait échouer tous les tests, jamais oublier une remise à zéro.
 */
class FreshApp : ExternalResource() {
    override fun before() = restart()

    override fun after() = restart()

    private fun restart() {
        waitForQuiet()
        restart(FilesModel::class.java, "card", "ssd", "drive", "position")
        field(FilesModel::class.java, "arrivedBefore").flow().value = null
        field(FilesModel::class.java, "readFrom").set(null, null)
        field(FilesModel::class.java, "readAtMs").setLong(null, 0)
        restart(BackupModel::class.java, "mutable")
        field(BackupModel::class.java, "watched").set(null, null)
        field(BackupModel::class.java, "hiddenSinceAnalysis").setBoolean(null, false)
        field(BackupModel::class.java, "analysed").set(null, null)
        (field(BackupModel::class.java, "ready").get(null) as AtomicReference<*>).set(null)
        // Le vrai contrôle interrogerait Google.
        BackupModel.askDrive = { _, _, _ -> SendReadiness(SendReadiness.Level.READY, "") }
        SendModel.askDrive = { DriveClient(GoogleAuth(it)) { DriveClient.newHttpClient() } }
        restart(CopyModel::class.java, "mutable")
        restart(SendModel::class.java, "mutable")
        restart(DeskModel::class.java, "mutable")
        DeskModel.connect = REAL_DRIVE
        field(SendModel::class.java, "openedQueue").flow().value = null
        restart(RunHub::class.java, "mutable")
        (field(RunHub::class.java, "busy").get(null) as MutableSet<*>).clear()
        BatteryAlert.restart()
        field(BatteryAlert::class.java, "shown").setBoolean(null, false)
        field(UnplugWatcher::class.java, "started").setBoolean(null, false)
        field(CopyService::class.java, "current").set(null, null)
        restart(BackupJob::class.java, "mutableLive")
        for (service in listOf(SendJobService::class.java, UploadJobService::class.java)) {
            field(service, "current").set(null, null)
            field(service, "mutableRunning").flow().value = false
        }
        field(SendJobService::class.java, "mutableLive").flow().value = emptyMap<Long, Any>()
        field(DriveEssay::class.java, "mutableBusy").flow().value = null
        field(DriveEssay::class.java, "mutableMessage").flow().value = null
        QueueFeed.set(null)
        // Leurs fichiers appartiennent au téléphone du test fini : le suivant ouvre les siens.
        for (store in listOf(QueueStore::class.java, DriveSettingsStore::class.java, UploadStateFile::class.java)) {
            field(store, "instance").set(null, null)
        }
        FakeDocuments.forget()
        SimulatedRoom.blocks = SimulatedRoom.PLENTY
        // L'onglet Fichiers calcule son état à part, et montre le dernier en attendant le suivant.
        checkNotNull(runBlocking { withTimeoutOrNull(LIMIT_MS) { FilesModel.state.first { it == FilesUi() } } }) {
            "L'onglet Fichiers garde un ancien état : ${FilesModel.state.value}"
        }
    }

    /** Rien en cours dans les modèles, et aucun fil en train d'exécuter l'appli. */
    private fun waitForQuiet() {
        val limit = System.nanoTime() + LIMIT_MS * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            val left = work()
            if (left.isEmpty()) return
            check(System.nanoTime() < limit) { "Travail laissé en cours par un test : $left" }
            Thread.sleep(5)
        }
    }

    private fun work(): List<String> {
        val jobs = SCOPES.flatMap { (owner, permanent) ->
            val scope = field(owner, "scope").get(null) as CoroutineScope
            scope.coroutineContext.job.children.drop(permanent).map { "${owner.simpleName} $it" }
        }
        val turns = TURNS.filter { (owner, name) -> (field(owner, name).get(null) as Mutex).isLocked }.map { (owner, name) -> "${owner.simpleName}.$name" }
        // Un travail lancé par un écran, puis abandonné à sa fermeture, continue jusqu'au bout de sa lecture.
        val threads = Thread.getAllStackTraces().filterKeys { it !== Thread.currentThread() }
            .mapNotNull { (thread, stack) -> stack.firstOrNull { it.className.startsWith(APP) }?.let { "${thread.name} $it" } }
        return jobs + turns + threads
    }

    /** Une valeur neuve de la même classe : chacune décrit par défaut l'appli qui s'ouvre. */
    private fun restart(owner: Class<*>, vararg names: String) = names.forEach { name ->
        val flow = field(owner, name).flow()
        val type = checkNotNull(flow.value).javaClass
        flow.value = type.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
    }

    private fun field(owner: Class<*>, name: String): Field = owner.getDeclaredField(name).apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    private fun Field.flow() = get(null) as MutableStateFlow<Any?>

    private companion object {
        const val LIMIT_MS = 20_000L
        val REAL_DRIVE = DeskModel.connect
        const val APP = "fr.julok.esamsauvegarde."

        /** Travaux permanents de chacun. Celui de FilesModel tient l'état de l'onglet à jour. */
        val SCOPES = mapOf(
            FilesModel::class.java to 1, BackupModel::class.java to 0, CopyModel::class.java to 0, SendModel::class.java to 0,
            DeskModel::class.java to 0,
            DriveEssay::class.java to 0, SendJobService::class.java to 0, UploadJobService::class.java to 0,
        )
        val TURNS = listOf(
            BackupModel::class.java to "turn", BackupModel::class.java to "watching", SendModel::class.java to "turn",
            DeskModel::class.java to "turn",
            DriveEssay::class.java to "turn", SendJobService::class.java to "turn", UploadJobService::class.java to "turn",
        )
    }
}
