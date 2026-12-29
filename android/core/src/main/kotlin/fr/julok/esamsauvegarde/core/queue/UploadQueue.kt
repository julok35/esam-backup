package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.UploadState
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Enregistrement durable de la file. Chaque appel est appliqué en entier ou pas du tout, et lève
 * [IOException] s'il n'a pas pu l'être.
 */
interface QueuePersistence {
    fun load(): QueueSnapshot

    /**
     * [batch] : lot à créer, ou null si [items] complète un lot déjà enregistré. [changed] : fichiers déjà dans
     * la file, à modifier en même temps.
     */
    fun add(batch: QueueBatch?, folders: List<QueueFolder>, items: List<QueueItem>, changed: List<QueueItem>)
    fun save(items: List<QueueItem>)
    fun save(folder: QueueFolder)
    fun save(settings: QueueSettings)
    fun remove(itemIds: Set<Long>)
    fun clear()
}

/**
 * File d'envoi : copie en mémoire de ce qui est enregistré. Toute modification est enregistrée avant
 * d'être visible, donc l'écran ne montre jamais plus que ce qui survivrait à un arrêt brutal.
 */
class UploadQueue(private val persistence: QueuePersistence, private val now: () -> Long = System::currentTimeMillis) {
    private val mutable = MutableStateFlow(persistence.load())
    val state: StateFlow<QueueSnapshot> = mutable.asStateFlow()

    // Jamais réutilisés : un envoi qui finit de s'arrêter écrirait sinon dans le fichier ajouté à sa place.
    private var lastBatch = mutable.value.batches.maxOfOrNull { it.id } ?: 0
    private var lastFolder = mutable.value.folders.maxOfOrNull { it.id } ?: 0
    private var lastItem = mutable.value.items.maxOfOrNull { it.id } ?: 0

    fun item(id: Long): QueueItem? = mutable.value.items.firstOrNull { it.id == id }
    fun folder(id: Long): QueueFolder? = mutable.value.folders.firstOrNull { it.id == id }

    /**
     * Ajoute un envoi à la suite. [target] : dossier de Drive désigné ou créé par l'appli. Un fichier déjà
     * en attente ou en échec vers le même dossier n'est pas ajouté deux fois : il rejoint cet envoi, et un
     * échec est relancé. Null si rien n'est à ajouter.
     *
     * [into] : lot à compléter au lieu d'en créer un. Un fichier qu'il contient déjà, même envoyé, n'est
     * pas ajouté de nouveau.
     */
    @Synchronized
    fun add(plan: SendPlan, target: TargetFolder, nowMs: Long, into: QueueBatch? = null): QueueBatch? {
        require(plan.files.isNotEmpty()) { "Rien à envoyer" }
        val before = mutable.value
        val existing = into?.takeIf { it in before.batches }
        // Pas la date du lot : il s'ouvre au premier fichier copié, et les suivants le rejoignent bien plus tard. Cette
        // date dit quelle copie du SSD l'envoi a relue, donc laquelle ne plus croire s'il la trouve abîmée.
        val addedAtMs = maxOf(nowMs, now())
        val batch = existing ?: QueueBatch(lastBatch + 1, plan.title, nowMs)
        var nextFolder = lastFolder + 1
        var nextItem = lastItem + 1

        // Un dossier déjà dans la file est repris : deux envois à la suite ne créent pas deux dossiers.
        val known = before.folders.toMutableList()
        val created = mutableListOf<QueueFolder>()
        fun reuseOrAdd(parentId: Long?, name: String, driveId: String?): QueueFolder {
            known.firstOrNull {
                if (parentId == null) it.parentId == null && it.driveId == driveId
                else it.parentId == parentId && it.name == name
            }?.let { return it }
            return QueueFolder(nextFolder++, parentId, name, driveId).also {
                known += it
                created += it
            }
        }
        val root = reuseOrAdd(null, target.name, target.driveId)
        val folderOf = HashMap<List<String>, QueueFolder>().apply { put(emptyList(), root) }
        fun folderFor(path: List<String>): QueueFolder = folderOf.getOrPut(path) {
            reuseOrAdd(folderFor(path.dropLast(1)).id, path.last(), null)
        }
        fun key(folderId: Long, parts: List<SourcePart>) = folderId to parts.map { it.uri }
        val waiting = before.items.filter { !it.status.isArrived || it.batchId == existing?.id }
            .associateByTo(HashMap()) { key(it.folderId, it.parts) }
        val seen = HashSet<Any>()
        val joined = mutableListOf<QueueItem>()
        val items = plan.files.mapNotNull { file ->
            val folderId = folderFor(file.path).id
            val key = key(folderId, file.parts)
            if (!seen.add(key)) return@mapNotNull null
            waiting[key]?.let { old ->
                when {
                    old.status.isArrived -> Unit
                    old.status == ItemStatus.FAILED -> joined += old.relaunched().copy(
                        batchId = batch.id, parts = file.parts, size = file.size,
                        upload = old.relaunched().upload.copy(
                            startedAtMs = addedAtMs, expectedSha256 = file.sha256 ?: old.upload.expectedSha256,
                        ),
                    )
                    old.batchId != batch.id -> joined += old.copy(batchId = batch.id)
                }
                return@mapNotNull null
            }
            QueueItem(
                id = nextItem++,
                batchId = batch.id,
                folderId = folderId,
                name = file.name,
                location = (listOf(target.name) + file.path).joinToString(" / "),
                parts = file.parts,
                size = file.size,
                upload = UploadState(
                    runId = "", sourceUri = file.parts.first().uri, name = file.name, mimeType = file.mimeType,
                    parentId = "", startedAtMs = addedAtMs, size = file.size, lastModified = file.lastModified,
                    sha256 = file.sha256, expectedSha256 = file.sha256,
                ),
            )
        }
        if (items.isEmpty() && joined.isEmpty()) return null
        persistence.add(batch.takeIf { existing == null }, created, items, joined)
        val moved = joined.associateBy { it.id }
        lastBatch = maxOf(lastBatch, batch.id)
        lastFolder = nextFolder - 1
        lastItem = nextItem - 1
        mutable.value = before.copy(
            batches = if (existing == null) before.batches + batch else before.batches, folders = before.folders + created,
            items = before.items.map { moved[it.id] ?: it } + items,
        )
        return batch
    }

    /** Modifie un fichier à partir de son état actuel. Null s'il a été retiré de la file. */
    @Synchronized
    fun modify(id: Long, change: (QueueItem) -> QueueItem): QueueItem? {
        val changed = change(item(id) ?: return null)
        replace(listOf(changed))
        return changed
    }

    /** Retire des fichiers de la file. Ne supprime rien, ni sur le SSD ni sur Drive. */
    @Synchronized
    fun remove(ids: Set<Long>) {
        persistence.remove(ids)
        mutable.value = mutable.value.let { state -> state.copy(items = state.items.filterNot { it.id in ids }) }
    }

    @Synchronized
    fun update(folder: QueueFolder) {
        persistence.save(folder)
        mutable.value = mutable.value.let { state ->
            state.copy(folders = state.folders.map { if (it.id == folder.id) folder else it })
        }
    }

    @Synchronized
    fun updateSettings(change: (QueueSettings) -> QueueSettings) {
        val before = mutable.value
        val next = change(before.settings)
        if (next == before.settings) return
        persistence.save(next)
        mutable.value = before.copy(settings = next)
    }

    /** Relance un échec, ou tous si [id] est null. Repart du dernier octet confirmé quand c'est possible. */
    @Synchronized
    fun retry(id: Long? = null) = replace(
        mutable.value.items
            .filter { it.status == ItemStatus.FAILED && (id == null || it.id == id) }
            .map { it.relaunched() },
    )

    private fun QueueItem.relaunched() = copy(
        status = ItemStatus.PENDING, attempts = 0, retryAtMs = 0, lastPassDone = false,
        // Envoyé mais jamais confirmé par Drive : revérifier ne suffit plus, on recommence.
        upload = if (upload.fileId != null) upload.restarted() else upload,
    )

    /** Ne plus attendre avant de réessayer : le réseau ou le SSD vient de revenir. */
    @Synchronized
    fun retryNow() = replace(
        mutable.value.items.filter { it.status == ItemStatus.PENDING && it.retryAtMs != 0L }.map { it.copy(retryAtMs = 0) },
    )

    /** Oublie toute la file. Ne supprime rien, ni sur le SSD ni sur Drive. */
    @Synchronized
    fun clear() {
        persistence.clear()
        mutable.value = QueueSnapshot()
    }

    private fun replace(items: List<QueueItem>) {
        if (items.isEmpty()) return
        persistence.save(items)
        val byId = items.associateBy { it.id }
        mutable.value = mutable.value.let { state -> state.copy(items = state.items.map { byId[it.id] ?: it }) }
    }
}

/** Dossier de Drive où arrive l'envoi. */
data class TargetFolder(val driveId: String, val name: String) {
    override fun toString() = "TargetFolder"
}
