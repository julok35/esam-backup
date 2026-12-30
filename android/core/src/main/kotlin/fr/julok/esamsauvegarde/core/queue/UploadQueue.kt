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
     * la file, à modifier en même temps. [removed] : ceux à retirer en même temps.
     */
    fun add(
        batch: QueueBatch?, folders: List<QueueFolder>, items: List<QueueItem>, changed: List<QueueItem>, removed: Set<Long> = emptySet(),
    )
    fun save(items: List<QueueItem>)
    fun save(folder: QueueFolder)
    fun save(settings: QueueSettings)
    fun saveLoose(copies: List<LooseCopy>)

    /** Retire des lignes, et retient en même temps les arrivées [kept]. */
    fun remove(itemIds: Set<Long>, kept: Set<PastArrival>)

    /** Oublie des lignes et des arrivées passées : elles ne sont plus dans Drive. */
    fun lose(itemIds: Set<Long>, past: Set<PastArrival>)

    /** Des fichiers arrivés ont changé de dossier dans Drive : lignes et arrivées passées ensemble, ou rien. */
    fun relocate(folders: List<QueueFolder>, changed: List<QueueItem>, before: Set<PastArrival>, after: Set<PastArrival>)

    /** Oublie tout, sauf ce que [saveLoose] a enregistré et les arrivées passées, auxquelles s'ajoutent [kept]. */
    fun clear(kept: Set<PastArrival>)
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

    /**
     * Fichiers retirés, tels que leur envoi les laisse : il peut finir juste après le retrait. « Annuler » les rend dans
     * cet état, sinon l'appli oublierait l'exemplaire arrivé et en enverrait un second. Perdu avec l'appli, comme « Annuler ».
     * Gardés exprès jusqu'à la fermeture de l'appli : la file ignore quand « Annuler » disparaît de l'écran, et quelques
     * lignes en mémoire ne coûtent rien. Ils ne comptent nulle part et ne partent pas.
     */
    private val gone = HashMap<Long, QueueItem>()

    /**
     * Envois en route vers un dossier que l'appli vient de voir perdu, avec ce dossier. Ils ont pu recevoir le « bon » de
     * Drive juste avant : aucun ne peut plus y finir « envoyé » avant d'être reparti. Voir [startOver].
     */
    private val overtaken = HashMap<Long, Set<String>>()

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
        var nextItem = lastItem + 1

        val folders = Folders(target)
        fun key(folderId: Long, parts: List<SourcePart>) = folderId to parts.map { it.uri }
        val waiting = before.items.filter { !it.status.isArrived || it.batchId == existing?.id }
            .associateByTo(HashMap()) { key(it.folderId, it.parts) }
        val seen = HashSet<Any>()
        val joined = mutableListOf<QueueItem>()
        val replaced = mutableListOf<QueueItem>()
        val items = plan.files.mapNotNull { file ->
            val folderId = folders.at(file.path).id
            val key = key(folderId, file.parts)
            if (!seen.add(key)) return@mapNotNull null
            waiting[key]?.takeUnless { old -> old.isOutdatedBy(file).also { if (it) replaced += old } }?.let { old ->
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
        val relaunched = joined.mapTo(HashSet()) { it.id }
        keepLoose(before.items.filter { it.id in relaunched }.flatMap { it.abandoned() } + replaced.flatMap { it.unfollowed() + it.wrongCopies() })
        val dropped = replaced.mapTo(HashSet()) { it.id }
        persistence.add(batch.takeIf { existing == null }, folders.created, items, joined, dropped)
        val moved = joined.associateBy { it.id }
        lastBatch = maxOf(lastBatch, batch.id)
        lastFolder += folders.created.size
        lastItem = nextItem - 1
        mutable.value = before.copy(
            batches = if (existing == null) before.batches + batch else before.batches, folders = before.folders + folders.created,
            items = before.items.filter { it.id !in dropped }.map { moved[it.id] ?: it } + items, loose = mutable.value.loose,
        )
        return batch
    }

    /**
     * Vrai si le SSD a maintenant un autre fichier sous ce nom : ce que la ligne attend n'y est plus. Une ligne neuve la
     * remplace, sinon le nouveau contenu passerait pour l'ancien abîmé, et un envoi en cours pour celui du nouveau.
     */
    private fun QueueItem.isOutdatedBy(file: PlannedFile): Boolean {
        val expected = upload.expectedSha256 ?: upload.sha256
        return status == ItemStatus.PENDING && file.sha256 != null && expected != null && file.sha256 != expected
    }

    /** Dossiers d'arrivée sous [target]. Un dossier déjà dans la file est repris : deux envois à la suite n'en créent pas deux. */
    private inner class Folders(target: TargetFolder) {
        private val known = mutable.value.folders.toMutableList()
        val created = mutableListOf<QueueFolder>()
        private val byPath = HashMap<List<String>, QueueFolder>().apply { put(emptyList(), reuseOrAdd(null, target.name, target.driveId)) }

        fun at(path: List<String>): QueueFolder = byPath.getOrPut(path) { reuseOrAdd(at(path.dropLast(1)).id, path.last(), null) }

        private fun reuseOrAdd(parentId: Long?, name: String, driveId: String?): QueueFolder {
            known.firstOrNull {
                if (parentId == null) it.parentId == null && it.driveId == driveId
                else it.parentId == parentId && it.name == name
            }?.let { return it }
            return QueueFolder(lastFolder + created.size + 1, parentId, name, driveId).also {
                known += it
                created += it
            }
        }
    }

    /**
     * Change l'arrivée de tout ce qui n'est pas encore dans Drive sous le dossier désigné [rootId], avec les mêmes
     * sous-dossiers. Un fichier commencé repart de zéro : sa session écrirait encore dans l'ancien dossier. Ce qui est
     * arrivé y reste, et compte toujours, sauf si l'ancien dossier a quitté Drive : voir [QueueSupport.onGone]. Rien n'est
     * supprimé. Un fichier déjà prévu là-bas n'y est pas mis deux fois : les deux lignes n'en font qu'une. Un fichier
     * retiré suit les autres, au cas où son retrait serait annulé. Retourne les fichiers déplacés.
     * [withoutTop] : [target] est déjà le premier sous-dossier des fichiers, qui n'y est pas recréé.
     */
    @Synchronized
    fun retarget(rootId: Long, target: TargetFolder, withoutTop: Boolean = false): Set<Long> {
        val before = mutable.value
        // Le même dossier, rétabli entre-temps : les envois commencés y restent bons.
        if (folder(rootId)?.driveId == target.driveId) return emptySet()
        val folders = Folders(target)
        fun redirect(item: QueueItem): QueueItem {
            val path = before.pathOf(item.folderId).drop(if (withoutTop) 2 else 1).map { it.name }
            return item.copy(
                folderId = folders.at(path).id, location = (listOf(target.name) + path).joinToString(" / "),
                attempts = if (item.status == ItemStatus.PENDING) 0 else item.attempts, retryAtMs = 0,
                // L'empreinte du SSD reste vraie : le fichier n'a pas à être relu.
                upload = item.upload.redirected(),
            )
        }
        val leaving = before.leftUnder(rootId)
        val removed = before.copy(items = gone.values.toList()).leftUnder(rootId).map(::redirect)
        if (leaving.isEmpty() && removed.isEmpty()) return emptySet()
        fun key(item: QueueItem) = item.folderId to item.parts.map { it.uri }
        val left = leaving.mapTo(HashSet()) { it.id }
        // Mis à jour au fil de la boucle : une troisième ligne du même fichier rejoint les deux premières déjà réunies.
        val there = before.items.filter { !it.status.isArrived && it.id !in left }.associateByTo(HashMap()) { key(it) }
        val changed = LinkedHashMap<Long, QueueItem>()
        val dropped = HashSet<Long>()
        for (item in leaving.map(::redirect)) {
            val same = there[key(item)]
            val kept = same?.joinedBy(item) ?: item
            if (same != null) dropped += item.id
            there[key(item)] = kept
            changed[kept.id] = kept
        }
        keepLoose(leaving.flatMap { it.unfollowed() } + before.items.filter { it.id in changed && it.id !in left }.flatMap { it.abandoned() })
        persistence.add(null, folders.created, emptyList(), changed.values.toList(), dropped)
        lastFolder += folders.created.size
        removed.forEach { gone[it.id] = it }
        mutable.value = before.copy(
            folders = before.folders + folders.created, items = before.items.filter { it.id !in dropped }.map { changed[it.id] ?: it },
            loose = mutable.value.loose,
        )
        return left - dropped
    }

    /** La même demande, faite deux fois : garde l'avancement d'ici, et l'envoi et l'empreinte de la plus récente. */
    private fun QueueItem.joinedBy(other: QueueItem): QueueItem {
        val base = if (status == ItemStatus.FAILED) relaunched() else this
        val latest = if (other.upload.startedAtMs > upload.startedAtMs) other else this
        val older = if (latest === this) other else this
        return base.copy(
            batchId = maxOf(batchId, other.batchId), parts = latest.parts, size = latest.size, retryAtMs = 0,
            upload = base.upload.copy(
                startedAtMs = latest.upload.startedAtMs, expectedSha256 = latest.upload.expectedSha256 ?: older.upload.expectedSha256,
                damaged = (upload.damaged + other.upload.damaged).distinct(),
            ),
        )
    }

    /** Modifie un fichier à partir de son état actuel. Null s'il a été retiré de la file ; « Annuler » le rendra modifié. */
    @Synchronized
    fun modify(id: Long, change: (QueueItem) -> QueueItem): QueueItem? {
        val item = item(id)
        fun changed(before: QueueItem) = change(before).let { if (it.status.isArrived && !before.status.isArrived && isOvertaken(id, it.upload)) before else it }
        if (item == null) {
            gone[id]?.let { gone[id] = changed(it) }
            return null
        }
        val changed = changed(item)
        replace(listOf(changed))
        return changed
    }

    /** Un envoi repart, et demandera de nouveau à Drive où en est son dossier. */
    @Synchronized
    internal fun startOver(id: Long) {
        overtaken -= id
    }

    /** Vrai si le dossier où [upload] est arrivé a été vu perdu depuis le départ de cet envoi. */
    @Synchronized
    internal fun isOvertaken(id: Long, upload: UploadState): Boolean {
        val lost = overtaken[id] ?: return false
        return (upload.parentId.ifEmpty { null } ?: (item(id) ?: gone[id])?.let(mutable.value::deepestFolder)) in lost
    }

    /**
     * Un fichier arrivé sera peut-être bientôt dans le dossier [folderId]. Noté avant le déplacement : si la réponse se
     * perd, la perte de l'un ou l'autre dossier le décompte. Rend ce qui a été ajouté, à défaire par [forget] si Drive refuse.
     */
    @Synchronized
    fun remember(fileId: String, sha256: String?, folderId: String): Set<PastArrival> {
        val state = mutable.value
        val added = state.arrivalsOf(state.items.filter { it.isFile(fileId, sha256) }).plus(state.past.filter { it.isFile(fileId, sha256) })
            .mapTo(HashSet()) { PastArrival(it.sha256, fileId, listOf(folderId)) } - state.past
        if (added.isNotEmpty()) savePast(emptySet(), added)
        return added
    }

    @Synchronized
    fun forget(arrivals: Set<PastArrival>) {
        if (arrivals.isNotEmpty()) savePast(arrivals, emptySet())
    }

    private fun savePast(before: Set<PastArrival>, after: Set<PastArrival>) {
        persistence.relocate(emptyList(), emptyList(), before, after)
        mutable.value = mutable.value.let { it.copy(past = it.past - before + after) }
    }

    /** L'appli vient de déplacer ce fichier dans [target] : son arrivée, présente ou passée, y est désormais. */
    @Synchronized
    fun relocate(fileId: String, sha256: String?, target: TargetFolder) {
        val before = mutable.value
        val lines = before.items.filter { it.status.isArrived && it.isFile(fileId, sha256) }
        val old = before.past.filterTo(HashSet()) { it.isFile(fileId, sha256) }
        if (lines.isEmpty() && old.isEmpty()) return
        val known = before.folders.firstOrNull { it.driveId == target.driveId }
        val folder = known ?: QueueFolder(lastFolder + 1, null, target.name, target.driveId)
        val created = if (known == null && lines.isNotEmpty()) listOf(folder) else emptyList()
        val path = if (known == null) listOf(folder) else before.pathOf(known.id)
        val changed = lines.map {
            it.copy(folderId = folder.id, location = path.joinToString(" / ") { step -> step.name }, upload = it.upload.copy(fileId = fileId, parentId = target.driveId))
        }
        val new = old.mapTo(HashSet()) { PastArrival(it.sha256, fileId, path.mapNotNull(QueueFolder::driveId)) }
        persistence.relocate(created, changed, old, new)
        lastFolder += created.size
        val byId = changed.associateBy { it.id }
        mutable.value = before.copy(folders = before.folders + created, items = before.items.map { byId[it.id] ?: it }, past = before.past - old + new)
    }

    /** « Déjà là » sans fichier noté : ce contenu est dans Drive sous ce fichier-ci, l'appli vient de le voir. */
    private fun isFile(known: String?, content: String?, fileId: String, sha256: String?) = known == fileId || known == null && sha256 != null && content == sha256
    private fun QueueItem.isFile(fileId: String, sha256: String?) = isFile(upload.fileId, upload.sha256, fileId, sha256)
    private fun PastArrival.isFile(id: String, content: String?) = isFile(fileId, sha256, id, content)

    /**
     * Retire des fichiers de la file. Ne supprime rien, ni sur le SSD ni sur Drive. Le retrait est enregistré tout de
     * suite : pendant le délai pour annuler, un fichier n'est compté nulle part, et l'appli fermée ne le ramène pas.
     * Retourne les fichiers tels qu'ils étaient, pour [restore].
     */
    @Synchronized
    fun remove(ids: Set<Long>): List<QueueItem> {
        val (removed, kept) = mutable.value.items.partition { it.id in ids }
        // Avant le retrait : l'appli tuée entre les deux contrôlera un exemplaire pour rien, au lieu d'en oublier un.
        keepLoose(removed.flatMap { it.unfollowed() + it.wrongCopies() })
        val before = mutable.value
        val arrivals = before.arrivalsOf(removed) - before.past
        persistence.remove(ids, arrivals)
        mutable.value = before.copy(items = kept, past = before.past + arrivals)
        removed.associateByTo(gone) { it.id }
        return removed
    }

    /**
     * Ce qui a quitté Drive n'est plus retenu nulle part : ni comme envoyé, ni comme arrivée passée. [driveId] : ce qui l'a
     * fait perdre. Un fichier retiré, et arrivé là depuis, sera à renvoyer si son retrait est annulé.
     */
    @Synchronized
    fun lose(loss: Loss, driveId: String? = null) {
        val state = mutable.value
        val (arrived, sending) = gone.values.partition { it.status.isArrived }
        for (item in arrived.filter { it.upload.sha256 in loss.hashes || driveId != null && state.isUnder(it, driveId) }) {
            gone[item.id] = item.copy(status = ItemStatus.PENDING, upload = item.upload.redirected())
        }
        if (driveId != null) {
            for (item in (state.items.filter { !it.status.isArrived } + sending).filter { state.isUnder(it, driveId) }) {
                overtaken[item.id] = overtaken[item.id].orEmpty() + listOfNotNull(driveId, state.deepestFolder(item), item.upload.parentId)
            }
        }
        if (loss.isEmpty) return
        // Un exemplaire faux de la même ligne peut être dans un autre dossier : il reste signalé.
        keepLoose(mutable.value.items.filter { it.id in loss.items }.flatMap { it.wrongCopies() })
        persistence.lose(loss.items, loss.past)
        mutable.value = mutable.value.let { state -> state.copy(items = state.items.filterNot { it.id in loss.items }, past = state.past - loss.past) }
    }

    /**
     * Annule un retrait : le fichier reprend sa place, avec son avancement, même gagné depuis. Faux, sans rien changer, si la file a été
     * vidée ou si le même fichier y a été remis entre-temps : il partirait deux fois.
     */
    @Synchronized
    fun restore(removed: QueueItem): Boolean {
        val before = mutable.value
        val item = gone[removed.id] ?: removed
        val uris = item.parts.map { it.uri }
        val known = before.folders.any { it.id == item.folderId } && before.batches.any { it.id == item.batchId }
        val again = before.items.any {
            // Un envoi plus ancien du même fichier, déjà arrivé, était là avant le retrait : il ne gêne pas.
            it.id == item.id || it.folderId == item.folderId && it.parts.map(SourcePart::uri) == uris && (!it.status.isArrived || it.id > item.id)
        }
        if (!known || again) return false
        // Une attente avant nouvel essai n'a plus de sens après une demande de la main.
        val back = item.copy(retryAtMs = 0)
        persistence.add(null, emptyList(), listOf(back), emptyList())
        // La file se relit dans l'ordre des numéros : même place, à l'écran comme après un redémarrage.
        mutable.value = before.copy(items = (before.items + back).sortedBy { it.id })
        gone -= back.id
        // La ligne répond de nouveau de son envoi et de ses exemplaires abîmés.
        setLoose(mutable.value.loose.filterNot { copy -> copy.isSameAs(back.upload) || back.upload.damaged.any { it.id == copy.upload.fileId } })
        return true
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
    fun retry(id: Long? = null) {
        val failed = mutable.value.items.filter { it.status == ItemStatus.FAILED && (id == null || it.id == id) }
        keepLoose(failed.flatMap { it.abandoned() })
        replace(failed.map { it.relaunched() })
    }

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

    /** Oublie toute la file, sauf où sont arrivés ses fichiers. Ne supprime rien, ni sur le SSD ni sur Drive. */
    @Synchronized
    fun clear() {
        keepLoose(mutable.value.items.flatMap { it.unfollowed() + it.wrongCopies() })
        val before = mutable.value
        val arrivals = before.arrivalsOf(before.items) - before.past
        persistence.clear(arrivals)
        gone.clear()
        mutable.value = QueueSnapshot(past = before.past + arrivals, loose = before.loose)
    }

    /** L'envoi laissé par une ligne qui change d'avis : Drive l'a peut-être reçu en entier, sans contrôle. */
    private fun QueueItem.unfollowed() =
        if (status.isArrived || upload.sessionUri == null && upload.fileId == null) emptyList() else listOf(LooseCopy(upload.copy(damaged = emptyList())))

    /** Reçu par Drive mais jamais confirmé, puis relancé : l'exemplaire d'avant garde son nom tant qu'il n'est pas contrôlé. */
    private fun QueueItem.abandoned() = if (status == ItemStatus.FAILED && upload.fileId != null) unfollowed() else emptyList()

    private fun QueueItem.wrongCopies() =
        upload.damaged.map { LooseCopy(upload.restarted().copy(name = it.name, fileId = it.id, damaged = emptyList()), isWrong = true) }

    /** Suit jusqu'au bout un envoi dont la ligne n'est plus là, ou est partie ailleurs. */
    @Synchronized
    fun leave(upload: UploadState, isWrong: Boolean = false) {
        if (upload.sessionUri == null && upload.fileId == null) settled(upload)
        else keepLoose(listOf(LooseCopy(upload.copy(damaged = emptyList()), isWrong)))
    }

    /** Plus rien à craindre de cet exemplaire. */
    @Synchronized
    fun settled(upload: UploadState) = setLoose(mutable.value.loose.filterNot { it.isSameAs(upload) })

    private fun keepLoose(copies: List<LooseCopy>) = setLoose(
        copies.fold(mutable.value.loose) { all, copy ->
            val (same, others) = all.partition { it.isSameAs(copy.upload) }
            others + copy.copy(isWrong = copy.isWrong || same.any { it.isWrong })
        },
    )

    private fun setLoose(copies: List<LooseCopy>) {
        if (copies == mutable.value.loose) return
        persistence.saveLoose(copies)
        mutable.value = mutable.value.copy(loose = copies)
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
