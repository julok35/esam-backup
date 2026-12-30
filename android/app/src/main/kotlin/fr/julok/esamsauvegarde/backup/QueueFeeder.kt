// Met en file d'envoi les fichiers vérifiés d'une sauvegarde, au fil de la copie ou tous à la fin.
package fr.julok.esamsauvegarde.backup

import android.content.Context
import fr.julok.esamsauvegarde.core.backup.BackupProgress
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.PlannedFile
import fr.julok.esamsauvegarde.core.queue.QueueBatch
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.SplitFiles
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.run.RunKind
import fr.julok.esamsauvegarde.run.RunNotifications
import fr.julok.esamsauvegarde.send.QueueFeed
import fr.julok.esamsauvegarde.send.QueueStore
import fr.julok.esamsauvegarde.send.SendJobService
import java.io.IOException

/** Sert à une seule exécution de la sauvegarde, dans son fil. */
internal class QueueFeeder(
    private val context: Context,
    private val operation: Operation,
    private val ssd: SsdStore,
    private val journal: Journal,
) {
    /** Null tant que la file ne s'ouvre pas : la copie vers le SSD se passe d'elle. */
    private var queue: UploadQueue? = null
    private val state get() = queue?.state?.value

    /** La file ne s'est ouverte ni au départ, ni à la fin de la copie. */
    val isClosed: Boolean get() = queue == null
    private val folder = operation.target.path.joinToString("/") + "/"

    /** Emplacements déjà mis en file. Un fichier que Julok en a retiré n'y revient pas. */
    private val queued = HashSet<String>()

    /** Lot de cette sauvegarde, repris après une interruption. */
    var batch: QueueBatch? = null
        private set

    /** « Vider la file » pendant la copie annule l'envoi de cette sauvegarde. */
    val cleared: Boolean get() = state?.let { batch != null && batch !in it.batches } == true
    val hasWork: Boolean get() = batch != null && state?.hasWork == true
    val allSent: Boolean get() = batch != null && state?.hasWork == false

    /** Pendant la copie seulement si Julok l'a demandé. */
    private val early = operation.send && operation.sendWhileCopying

    fun isHere(entry: IndexEntry) = entry.path.startsWith(folder)

    fun open() {
        connect()
        if (early && !isClosed) QueueFeed.set(Coming(0, 0))
    }

    private fun connect() {
        queue = QueueStore.getOrNull(context)
        if (isClosed) journal.log("queue_closed")
        if (operation.batchAtMs != null) batch = state?.batches?.firstOrNull { it.createdAtMs == operation.batchAtMs }
    }

    /** À appeler en dernier, une fois le bilan enregistré : l'envoi peut alors se terminer et le compléter. */
    fun close() {
        if (early) QueueFeed.set(null)
    }

    fun onProgress(progress: BackupProgress) {
        if (early && !isClosed) QueueFeed.set(if (cleared) null else Coming(progress.filesLeft, progress.bytesLeft))
    }

    /** Ces fichiers viennent d'être vérifiés sur le SSD. Un échec ici n'arrête pas la copie : [finish] réessaie. */
    fun onSaved(entries: List<IndexEntry>) {
        if (!early || isClosed || cleared) return
        val fresh = entries.filter { isHere(it) && it.path !in queued }.distinctBy { it.path }
        if (fresh.isEmpty()) return
        try {
            add(fresh, plan(fresh))
        } catch (e: StorageException) {
            journal.log("feed_failed", mapOf("problem" to e.problem.name))
        } catch (e: IOException) {
            journal.log("feed_failed", mapOf("type" to e.javaClass.simpleName))
        }
    }

    /**
     * Fin de la sauvegarde : ajoute ce qui manque encore à la file et lance l'envoi au besoin. Retourne tout
     * ce que cette sauvegarde doit envoyer, ou null si Julok a vidé la file entre-temps, ou si elle ne
     * s'ouvre toujours pas ([isClosed]).
     */
    fun finish(entries: List<IndexEntry>): SendPlan? {
        // La place a pu revenir pendant la copie.
        if (isClosed) connect()
        val queue = queue
        if (queue == null || cleared) return null
        val all = operation.order.sort(entries.distinctBy { it.path }, { it.name }, { it.mtime })
        val plan = plan(all)
        val (fresh, files) = all.zip(plan.files).filter { (entry, _) -> entry.path !in queued }.unzip()
        if (fresh.isNotEmpty()) add(fresh, plan.copy(files = files))
        // Android n'accepte un nouvel envoi que si l'appli est visible : celui posé au départ attend déjà.
        val waiting = hasWork && !queue.state.value.settings.paused
        if (waiting && !SendJobService.isPending(context) && !SendJobService.running.value && !scheduleSend(context, queue)) {
            RunNotifications.actionNeeded(context, RunKind.QUEUE, "Ouvrez l'appli, onglet Envoi, puis appuyez sur « Reprendre l'envoi ».")
        }
        return plan
    }

    private fun add(entries: List<IndexEntry>, plan: SendPlan) {
        // Une carte du 31 décembre sauvegardée en janvier va dans le dossier de son année.
        val queue = queue ?: throw IOException("File fermée")
        val year = DriveSettingsStore.get(context).settings.value.folderFor(operation.target.yearNumber) ?: throw IOException("Drive non connecté")
        val createdAtMs = batch?.createdAtMs ?: System.currentTimeMillis().also {
            // Noté avant : après une coupure, la reprise complétera ce lot au lieu d'en ouvrir un autre.
            BackupMemory(context).operation = operation.copy(batchAtMs = it)
        }
        batch = queue.add(plan, TargetFolder(year.id, year.name), createdAtMs, batch) ?: batch
        entries.mapTo(queued) { it.path }
    }

    /** Un fichier par entrée, dans le même ordre, avec l'empreinte calculée à la lecture de la carte. */
    private fun plan(entries: List<IndexEntry>): SendPlan {
        val target = operation.target
        return SendPlan(
            target.intervention,
            entries.zip(ssd.stored(entries)) { entry, parts ->
                if (parts == null) throw StorageException(StorageSide.DESTINATION, StorageProblem.DISCONNECTED, "fichier copié introuvable")
                PlannedFile(
                    listOf(target.intervention, target.source), entry.path.substringAfterLast('/'),
                    parts.map { SourcePart(it.id, it.size) }, entry.size,
                    // Date du fichier sur le SSD : inchangée, elle évite de le relire avant l'envoi.
                    parts.mapNotNull { it.lastModified }.maxOrNull(),
                    SplitFiles.mimeType(entry.name), entry.sha256,
                )
            },
        )
    }
}
