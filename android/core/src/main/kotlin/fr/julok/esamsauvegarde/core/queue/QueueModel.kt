package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.DriveUpload
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.percentDone

/** États enregistrés. « En cours » et « vérification » n'existent que pendant un envoi : voir [FileProgress]. */
enum class ItemStatus {
    /** À envoyer, ou à reprendre là où Drive en est. */
    PENDING,

    /** Envoyé, et empreinte de Drive identique. */
    SENT,

    /** Le même contenu était déjà dans le dossier d'arrivée. */
    ALREADY_THERE,

    /** L'appli a renoncé après plusieurs essais. Se relance en un appui. */
    FAILED,
    ;

    val isArrived: Boolean get() = this == SENT || this == ALREADY_THERE
}

/** Fichier du SSD, ou morceau d'une vidéo découpée par l'appli web. */
data class SourcePart(val uri: String, val size: Long)

/**
 * Fichier de la file. L'avancement de l'envoi vit dans [upload], dont le nom peut différer de [name] si
 * le dossier d'arrivée contenait déjà un autre fichier du même nom.
 */
data class QueueItem(
    val id: Long,
    val batchId: Long,
    /** Dossier d'arrivée, voir [QueueFolder]. */
    val folderId: Long,
    val name: String,
    /** Emplacement affiché, sans le nom du fichier. */
    val location: String,
    /** Dans l'ordre. Un seul, sauf pour une vidéo découpée. */
    val parts: List<SourcePart>,
    val size: Long,
    val upload: UploadState,
    val status: ItemStatus = ItemStatus.PENDING,
    /** Essais ratés depuis le dernier progrès. */
    val attempts: Int = 0,
    /** Ne pas réessayer avant cet instant. */
    val retryAtMs: Long = 0,
    /** Cause du dernier échec, en français simple. */
    val problem: String? = null,
    /** Vrai une fois repris au dernier passage, en fin de file. */
    val lastPassDone: Boolean = false,
) {
    val confirmedBytes: Long
        get() = if (status.isArrived || upload.fileId != null) size else upload.confirmedBytes.coerceIn(0, size)

    // Les adresses du SSD et de Drive ne doivent pas finir dans un journal.
    override fun toString() = "QueueItem(id=$id, état=$status, essais=$attempts)"
}

/** Dossier d'arrivée. Créé seulement quand un fichier en a besoin. */
data class QueueFolder(
    val id: Long,
    /** Null : dossier désigné par Julok, qui existe déjà. */
    val parentId: Long?,
    val name: String,
    /** Identifiant dans Drive, ou null tant que le dossier n'est pas créé. */
    val driveId: String? = null,
) {
    override fun toString() = "QueueFolder(id=$id, créé=${driveId != null})"
}

/** Ce que Julok a demandé en une fois. */
data class QueueBatch(val id: Long, val title: String, val createdAtMs: Long)

data class QueueSettings(
    val allowMobileData: Boolean = false,
    /** En pause à la demande de Julok. */
    val paused: Boolean = false,
    /** Journal poursuivi d'une exécution à l'autre, ou null pour en ouvrir un neuf. */
    val runId: String? = null,
    /** Ce qui empêche toute la file d'avancer, en français simple. */
    val blockedBy: String? = null,
) {
    /** Le dossier d'arrivée a disparu ou refuse les fichiers. Les trois phrases de [Destination] le nomment, aucune autre. */
    val needsAnotherFolder: Boolean get() = blockedBy?.contains("dossier d'arrivée") == true
}

/**
 * Fichier arrivé dans Drive, dont la ligne a quitté la file. Gardé pour reconnaître plus tard ce que perd un dossier
 * supprimé. Il ne prouve rien de plus que la fiche de la carte : il ne sert qu'à décompter, jamais à compter.
 */
data class PastArrival(
    val sha256: String,
    /** Null si Drive avait déjà ce contenu. */
    val fileId: String?,
    /** Dossiers de Drive qui y mènent, le plus haut en premier. */
    val folders: List<String>,
) {
    override fun toString() = "PastArrival"
}

/** Ce que retire du bilan un élément qui a quitté Drive : lignes de la file, arrivées passées, et contenus qui ne comptent plus. */
class Loss(val items: Set<Long>, val past: Set<PastArrival>, val hashes: Set<String>) {
    val isEmpty: Boolean get() = items.isEmpty() && past.isEmpty()
}

data class QueueSnapshot(
    val batches: List<QueueBatch> = emptyList(),
    val folders: List<QueueFolder> = emptyList(),
    val items: List<QueueItem> = emptyList(),
    val settings: QueueSettings = QueueSettings(),
    /** Survit à « Vider la file ». */
    val past: Set<PastArrival> = emptySet(),
    /** Exemplaires dans Drive, ou presque, dont plus aucune ligne ne répond. */
    val loose: List<LooseCopy> = emptyList(),
) {
    val hasWork: Boolean get() = items.any { it.status == ItemStatus.PENDING }

    /** Dossiers qui mènent à [folderId], celui désigné par Julok en premier. */
    fun pathOf(folderId: Long): List<QueueFolder> =
        generateSequence(folders.firstOrNull { it.id == folderId }) { child -> folders.firstOrNull { it.id == child.parentId } }.toList().reversed()

    internal fun deepestFolder(item: QueueItem): String? = chainOf(item).lastOrNull()

    /** Dossiers de Drive qui mènent à ce fichier, le plus haut en premier. */
    private fun chainOf(item: QueueItem): List<String> = pathOf(item.folderId).mapNotNull(QueueFolder::driveId)

    private fun folderIdOf(item: QueueItem): String? = folders.firstOrNull { it.id == item.folderId }?.driveId

    internal fun isUnder(item: QueueItem, driveId: String) = item.upload.fileId == driveId || driveId in chainOf(item)

    /** Fichiers arrivés sous le dossier de Drive [driveId], à tous les niveaux, ou le fichier lui-même. */
    fun arrivedUnder(driveId: String): List<QueueItem> = items.filter { it.status.isArrived && isUnder(it, driveId) }

    /**
     * Ce que l'on perd si [driveId], dossier ou fichier, a quitté Drive. [sha256] : contenu de ce fichier, si Google le
     * donne encore. Un contenu arrivé aussi dans un autre fichier, encore dans la file, garde cette copie-là. Deux
     * arrivées ne sauvent rien : une arrivée passée, trop ancienne pour qu'on s'y fie, et une ligne « déjà là » dont on ne
     * sait pas quel fichier de Drive elle avait reconnu : c'est peut-être celui-ci. Le renvoi les retrouvera sans rien
     * transférer.
     */
    fun lossUnder(driveId: String, sha256: String? = null): Loss {
        val under = arrivedUnder(driveId)
        val pastUnder = past.filterTo(HashSet()) { it.fileId == driveId || driveId in it.folders }
        val files = (under.mapNotNull { it.upload.fileId } + pastUnder.mapNotNull { it.fileId }).toHashSet() + driveId
        val arrived = items.filter { it.status.isArrived }
        val lost = under + arrived.filter { it.upload.fileId in files }
        val gone = pastUnder + past.filter { it.fileId in files }
        return lossOf(lost, gone, setOfNotNull(sha256))
    }

    /**
     * Contenus que Drive a reçus sous [driveId] sans que la file les ait encore dits arrivés. Un écran peut voir ce dossier
     * perdu juste avant cette conclusion : ils sont décomptés avec le reste, sauf s'ils sont arrivés aussi ailleurs.
     */
    fun receivedUnder(driveId: String): Set<String> =
        items.filter { !it.status.isArrived && it.upload.fileId != null && isUnder(it, driveId) }.mapNotNullTo(HashSet()) { it.upload.sha256 } -
            items.filter { it.status.isArrived && it.upload.fileId != null && !isUnder(it, driveId) }.mapNotNullTo(HashSet()) { it.upload.sha256 }

    /**
     * Quelque chose a quitté Drive, et rien ne dit quoi : tout ce que Drive avait « déjà là », sans que l'appli ait noté
     * quel fichier, est peut-être perdu.
     */
    fun unidentifiedLoss() = lossOf(items.filter { it.status.isArrived && it.upload.fileId == null }, past.filter { it.fileId == null }, emptySet())

    private fun lossOf(lost: List<QueueItem>, gone: Collection<PastArrival>, others: Set<String>): Loss {
        val ids = lost.mapTo(HashSet()) { it.id }
        val left = items.filter { it.status.isArrived && it.id !in ids }
        val elsewhere = left.filter { it.upload.fileId != null }.mapNotNullTo(HashSet()) { it.upload.sha256 }
        val hashes = lost.mapNotNullTo(HashSet()) { it.upload.sha256 } + gone.map { it.sha256 } + others - elsewhere
        val doubtful = left.filter { it.upload.fileId == null && it.upload.sha256 in hashes }
        return Loss(ids + doubtful.map { it.id }, gone.toSet() + past.filter { it.fileId == null && it.sha256 in hashes }, hashes)
    }

    /** Vrai si [driveId] est un fichier arrivé, et non un dossier. */
    fun isKnownFile(driveId: String) = items.any { it.upload.fileId == driveId } || past.any { it.fileId == driveId }

    /**
     * Dossiers de Drive où sont arrivés des fichiers, les plus récents d'abord : pour chacun, le plus profond connu. Relire
     * celui-là suffit : Google le dit à la corbeille, ou introuvable, quand c'est un dossier du dessus qui l'est.
     */
    fun arrivalFolders(): Set<String> =
        items.asReversed().filter { it.status.isArrived }.mapNotNullTo(LinkedHashSet()) { chainOf(it).lastOrNull() } + past.mapNotNull { it.folders.lastOrNull() }

    /**
     * Ce que le dossier [driveId] doit encore montrer : fichiers arrivés et dossiers qui y mènent. S'y ajoutent les fichiers
     * dont la file ne connaît pas le dossier exact : rien ne dit qu'ils ne sont pas ici.
     */
    fun expectedIn(driveId: String): Set<String> {
        fun next(chain: List<String>, fileId: String?): String? = chain.indexOf(driveId).takeIf { it >= 0 }?.let { chain.getOrNull(it + 1) ?: fileId }
        return items.filter { it.status.isArrived }.mapNotNullTo(LinkedHashSet()) { if (folderIdOf(it) == null) it.upload.fileId else next(chainOf(it), it.upload.fileId) } + past.mapNotNull { next(it.folders, it.fileId) }
    }

    /** Contenus « déjà là » dans le dossier [driveId], sans que l'appli ait noté quel fichier les porte. */
    fun unidentifiedIn(driveId: String): Set<String> =
        items.filter { it.status.isArrived && it.upload.fileId == null && folderIdOf(it) == driveId }.mapNotNullTo(HashSet()) { it.upload.sha256 } +
            past.filter { it.fileId == null && it.folders.lastOrNull() == driveId }.map { it.sha256 }

    /** Toutes les arrivées du contenu [sha256], où qu'elles soient. */
    fun lossOf(sha256: String) = Loss(
        items.filter { it.status.isArrived && it.upload.sha256 == sha256 }.mapTo(HashSet()) { it.id },
        past.filterTo(HashSet()) { it.sha256 == sha256 }, setOf(sha256),
    )

    /** Ce qu'il faut retenir de ces lignes au moment où elles quittent la file. */
    internal fun arrivalsOf(leaving: List<QueueItem>): Set<PastArrival> = leaving.filter { it.status.isArrived }.mapNotNullTo(HashSet()) { item ->
        item.upload.sha256?.let { PastArrival(it, item.upload.fileId, chainOf(item)) }
    }

    /** Fichiers pas encore arrivés, dont le dossier désigné est [rootId]. */
    fun leftUnder(rootId: Long): List<QueueItem> {
        val under = folders.filter { pathOf(it.id).firstOrNull()?.id == rootId }.mapTo(HashSet()) { it.id }
        return items.filter { !it.status.isArrived && it.folderId in under }
    }

    /** Nombre de fichiers déjà arrivés sous le dossier de Drive [driveId], file vidée depuis ou non. */
    fun arrivedIn(driveId: String): Int {
        val here = arrivedUnder(driveId)
        val known = here.mapNotNullTo(HashSet()) { it.upload.sha256 }
        return here.size + past.filter { driveId in it.folders && it.sha256 !in known }.distinctBy { it.sha256 }.size
    }
}

/** Début de [DriveUpload.NOT_THE_CARD_COPY_TEXT], seule trace de la cause dans la file. Un test vérifie qu'il n'a pas changé. */
const val NOT_THE_CARD_COPY = "Ce fichier du SSD n'est plus identique à celui de la carte."

/** Le fichier du SSD a changé depuis la copie de la carte : seule la carte a encore le bon. */
val QueueItem.needsRecopy: Boolean
    get() = status == ItemStatus.FAILED && problem?.startsWith(NOT_THE_CARD_COPY) == true

/**
 * Copies abîmées, refaites depuis : le bon fichier est arrivé dans Drive. La nouvelle copie porte un autre nom sur le
 * SSD, donc une autre ligne de la file : l'empreinte les relie. Arrivée d'un envoi plus ancien, elle ne prouverait pas
 * que le SSD a de nouveau le bon fichier.
 */
fun replacedCopies(items: List<QueueItem>): Set<Long> {
    val changed = items.filter { it.needsRecopy && it.upload.expectedSha256 != null }
    if (changed.isEmpty()) return emptySet()
    val arrivedAt = items.filter { it.status.isArrived }.groupBy({ it.upload.sha256 }, { it.upload.startedAtMs }).mapValues { it.value.max() }
    return changed.filter { (arrivedAt[it.upload.expectedSha256] ?: 0) > it.upload.startedAtMs }.mapTo(HashSet()) { it.id }
}

/** Avancement d'un fichier pendant l'envoi. */
data class FileProgress(val stage: Stage, val bytesDone: Long) {
    enum class Stage { PREPARING, SENDING, CHECKING }
}

/** Fichiers qu'une sauvegarde en cours doit encore ajouter à la file. */
data class Coming(val files: Int, val bytes: Long)

/** Avancement de toute la file, calculé sur le volume. */
data class QueueTotals(
    val files: Int,
    val filesArrived: Int,
    val filesFailed: Int,
    val bytes: Long,
    val bytesArrived: Long,
    /** Part réellement envoyée ou à envoyer, sans les fichiers déjà présents : sert à la vitesse. */
    val bytesToSend: Long,
    val bytesSent: Long,
) {
    /** « 62 % - 31 fichiers sur 84 - 24 Go sur 39 Go - 1 échec ». */
    val text: String
        get() = listOfNotNull(percentDone(bytesArrived, bytes)?.let { "$it %" }, detail).joinToString(" - ")

    /** Le même avancement, sans le pourcentage. */
    val detail: String
        get() = listOfNotNull(
            "$filesArrived ${if (filesArrived > 1) "fichiers" else "fichier"} sur $files",
            "${formatBytes(bytesArrived)} sur ${formatBytes(bytes)}",
            if (filesFailed > 0) "$filesFailed ${if (filesFailed > 1) "échecs" else "échec"}" else null,
        ).joinToString(" - ")

    companion object {
        /** [coming] compte dans le total : sinon le pourcentage reculerait à chaque fichier ajouté. */
        fun of(all: List<QueueItem>, live: Map<Long, FileProgress> = emptyMap(), coming: Coming? = null): QueueTotals {
            // Une copie refaite depuis compte déjà par la ligne de son bon fichier.
            val replaced = replacedCopies(all)
            val items = if (replaced.isEmpty()) all else all.filter { it.id !in replaced }
            var arrived = 0L
            var skipped = 0L
            for (item in items) {
                val sending = live[item.id]?.takeIf { it.stage == FileProgress.Stage.SENDING }
                arrived += if (item.status.isArrived || sending == null) item.confirmedBytes
                else sending.bytesDone.coerceIn(0, item.size)
                if (item.status == ItemStatus.ALREADY_THERE) skipped += item.size
            }
            val bytes = items.sumOf { it.size } + (coming?.bytes ?: 0)
            return QueueTotals(
                files = items.size + (coming?.files ?: 0),
                filesArrived = items.count { it.status.isArrived },
                filesFailed = items.count { it.status == ItemStatus.FAILED },
                bytes = bytes,
                bytesArrived = arrived,
                bytesToSend = bytes - skipped,
                bytesSent = arrived - skipped,
            )
        }
    }
}
