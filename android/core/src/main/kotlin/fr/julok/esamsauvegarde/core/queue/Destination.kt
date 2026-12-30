package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.Arrangement
import fr.julok.esamsauvegarde.core.drive.DamagedCopy
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.drive.DriveUpload
import fr.julok.esamsauvegarde.core.drive.FolderState
import fr.julok.esamsauvegarde.core.drive.SET_ASIDE
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.naming.resolveFileNameCollision
import java.io.IOException

/**
 * Dossiers d'arrivée d'une exécution : les crée au besoin, une seule fois chacun, et reconnaît les
 * fichiers déjà arrivés. Avec l'accès `drive.file`, seuls ceux envoyés par l'appli sont visibles.
 *
 * Un seul fil à la fois, réseau compris : c'est ce qui évite deux dossiers du même nom.
 */
internal class Destination(
    private val queue: UploadQueue, private val client: DriveClient,
    /** Vrai si l'envoi de ce fichier est encore en cours. */
    private val isLeaving: (Long) -> Boolean,
    private val support: QueueSupport,
) {
    /** Nom et contenu promis à un fichier dont l'envoi a commencé. */
    private class Promise(val name: String, val sha256: String?)

    /** Contenu connu d'un dossier de Drive. */
    private inner class Content(val folder: DriveItem, val items: MutableList<DriveItem>, val taken: MutableMap<Long, Promise>) {
        /** Envoyés ici, puis déplacés avec Google Drive : la file s'en souvient. Leur nom est libre ici. */
        var movedAway: List<DriveItem> = emptyList()

        /** Les mêmes, et ceux que l'appli a déplacés, d'après la note laissée sur eux. Demandé seulement au besoin. */
        val moved by lazy { movedAway + client.listMovedFrom(folder) }
    }

    /** Par identifiant de Drive : le même dossier peut être désigné directement, ou par celui qui le contient. */
    private val contents = mutableMapOf<String, Content>()
    private val driveIds = mutableMapOf<Long, String>()

    /** Promesses des dossiers oubliés : les envois en cours continuent, et la liste de Drive ne les montre pas. */
    private val kept = mutableMapOf<String, Map<Long, Promise>>()

    /** Donne à l'envoi son dossier et un nom libre, ou le fichier qui a déjà le même contenu. */
    @Synchronized
    fun arrange(item: QueueItem, state: UploadState): Arrangement {
        val content = contentOf(item.folderId)
        // Un fichier marqué abîmé ne tient jamais lieu de copie, même si son contenu est bon : l'appli demande de le supprimer.
        val refused = queue.state.value.items.flatMapTo(HashSet()) { other -> other.upload.damaged.map { it.id } } +
            queue.state.value.loose.filter { it.isWrong }.mapNotNull { it.upload.fileId }
        fun DriveItem.isCopy() = !isSetAside && id !in refused && holds(state)
        // La liste montre parfois encore un fichier tout juste mis à la corbeille : Drive, interrogé sur lui seul, fait foi.
        fun DriveItem.isStillCopy() = isCopy() && existing(id, state.sha256).let { it != null && !it.isSetAside }
        content.items.firstOrNull { it.isStillCopy() }?.let { return Arrangement.AlreadyThere(it.id) }
        content.items.removeAll { it.isCopy() }
        content.moved.firstOrNull { it.isStillCopy() }?.let { return Arrangement.AlreadyThere(it.id) }
        val files = content.items.filterNot { it.isFolder }
        // Un autre fichier de la file l'envoie en ce moment : l'attendre, sinon Drive garderait le contenu en double.
        // Reçu mais pas encore vérifié, il compte aussi : la liste de Drive peut ne pas le montrer.
        if (state.sha256 != null && (isPromised(content, item, state.sha256) || isUnverified(content, item, state.sha256))) {
            throw DriveException(DriveErrorKind.ACTION_REQUIRED, SAME_CONTENT, "Le même contenu est en cours d'envoi.")
        }
        if (state.sessionUri != null) {
            // Son nom et son dossier sont déjà donnés à Drive. Les autres doivent savoir qu'il part.
            content.taken[item.id] = Promise(state.name, state.sha256)
            return Arrangement.Send(state)
        }
        // Drive calcule encore l'empreinte de ce fichier : attendre plutôt que d'envoyer un double.
        if (files.any { it.sha256 == null && isNameOf(item.name, it.name) && (it.size == null || it.size == state.size) }) {
            forget(item.folderId)
            throw DriveException(
                DriveErrorKind.TEMPORARY, "checksumPending", "Drive contrôle encore un fichier du même nom.",
            )
        }
        val used = files.map { it.name } + content.taken.filterKeys { it != item.id }.values.map { it.name }
        val name = resolveFileNameCollision(item.name, used)
        content.taken[item.id] = Promise(name, state.sha256)
        return Arrangement.Send(state.copy(parentId = content.folder.id, name = name))
    }

    private fun DriveItem.holds(state: UploadState) = !isFolder && sha256 != null && sha256 == state.sha256 && size == state.size
    private fun isPromised(content: Content, item: QueueItem, sha256: String) =
        content.taken.any { (id, promise) -> id != item.id && promise.sha256 == sha256 && isLeaving(id) }

    private fun isUnverified(content: Content, item: QueueItem, sha256: String) = queue.state.value.items.any {
        it.id != item.id && it.status == ItemStatus.PENDING && it.upload.fileId != null && it.upload.sha256 == sha256 && it.upload.parentId == content.folder.id
    }

    /** « A.MP4 », ou un nom décalé par l'appli comme « A_2.MP4 ». */
    private fun isNameOf(wanted: String, actual: String): Boolean {
        val dot = wanted.lastIndexOf('.').takeIf { it > 0 } ?: wanted.length
        val stem = wanted.substring(0, dot)
        val extension = wanted.substring(dot)
        if (actual == wanted) return true
        if (!actual.startsWith(stem) || !actual.endsWith(extension) || actual.length <= wanted.length) return false
        return actual.substring(stem.length, actual.length - extension.length).matches(SHIFTED)
    }

    /**
     * Le fichier que Drive vient de recevoir est faux : lui retirer le nom du vrai, pour que personne ne s'y
     * trompe. Rien n'est supprimé. En cas de refus, le bon fichier portera un nom décalé.
     */
    @Synchronized
    fun setAside(folderId: Long, copy: DamagedCopy): Boolean {
        forget(folderId)
        return setAside(copy)
    }

    /** Retire le nom du vrai à un fichier faux. Faux si Google refuse ou ne répond pas. */
    @Synchronized
    fun setAside(copy: DamagedCopy): Boolean {
        // Une ligne arrivée compte sur ce fichier, dont le contenu est prouvé : il garde son nom.
        if (queue.state.value.items.any { it.status.isArrived && it.upload.fileId == copy.id }) return true
        val dot = copy.name.lastIndexOf('.').takeIf { it > 0 } ?: copy.name.length
        return try {
            client.rename(copy.id, copy.name.substring(0, dot) + SET_ASIDE + copy.name.substring(dot))
            true
        } catch (e: IOException) {
            // Supprimé de Drive entre-temps : plus personne ne peut s'y tromper.
            (e as? DriveException)?.httpCode == 404
        }
    }

    /** Un fichier vient d'arriver, même si sa ligne n'est plus dans la file : le dossier le contient, sans redemander la liste. */
    @Synchronized
    fun arrived(folderId: Long, itemId: Long, upload: UploadState) {
        val content = contents[driveIds[folderId]] ?: return
        content.taken.remove(itemId)
        content.items += DriveItem(
            id = upload.fileId ?: return, name = upload.name, mimeType = upload.mimeType, driveId = content.folder.driveId,
            canAddChildren = null, size = upload.size, sha256 = upload.sha256, trashed = false,
        )
    }

    /** Oublie ce qu'on croyait savoir : le prochain envoi reposera la question à Drive. */
    @Synchronized
    fun forget(folderId: Long) {
        driveIds.remove(folderId)?.let(::drop)
    }

    /** Un dossier a disparu : ceux du dessus ont pu disparaître avec lui. */
    @Synchronized
    fun forgetAll() {
        contents.keys.toList().forEach(::drop)
        driveIds.clear()
    }

    /**
     * Regarde si ce dossier, ou un de ceux qui le contiennent, a quitté Drive, sans rien décider d'autre. Du plus haut
     * au plus bas : ce qui manque au-dessus manque aussi dessous. Une panne de réseau ne dit rien : ce sera refait.
     */
    @Synchronized
    fun look(folderId: Long) {
        try {
            queue.state.value.pathOf(folderId).mapNotNull { it.driveId }.firstOrNull { existing(it) == null }
        } catch (e: IOException) {
            if ((e as? DriveException)?.reason == DriveUpload.STATE_NOT_SAVED) throw e
        }
    }

    /** Ce qui est à la corbeille ou introuvable ne compte plus, avant toute autre décision. */
    private fun gone(id: String, sha256: String? = null) = try {
        if (sha256 == null) support.onGone(id) else support.onFileGone(id, sha256)
    } catch (e: IOException) {
        throw DriveException(DriveErrorKind.ACTION_REQUIRED, DriveUpload.STATE_NOT_SAVED, "Impossible d'enregistrer l'avancement. Libérez de la place dans le téléphone.")
    }

    private fun drop(id: String) {
        contents.remove(id)?.let { kept[id] = it.taken }
    }

    private fun contentOf(folderId: Long): Content = contents[driveIds[folderId]] ?: run {
        val folder = find(checkNotNull(queue.folder(folderId)) { "Dossier inconnu" })
        driveIds[folderId] = folder.id
        contents.getOrPut(folder.id) {
            val listed = client.listChildren(folder)
            val (here, elsewhere) = justSent(folder, listed).partition { it.parents.isEmpty() || folder.id in it.parents }
            Content(folder, (listed + here).toMutableList(), kept.remove(folder.id).orEmpty().filterKeys(isLeaving).toMutableMap()).also { it.movedAway = elsewhere }
        }
    }

    /**
     * La liste de Drive a parfois du retard sur un envoi qui vient de finir. Ce que la file dit envoyé et que la
     * liste ne montre pas est donc demandé un par un. Supprimé ou à la corbeille, il ne compte pas ; déplacé, il est ailleurs dans Drive.
     */
    private fun justSent(folder: DriveItem, listed: List<DriveItem>): List<DriveItem> {
        val known = listed.mapTo(HashSet()) { it.id }
        val same = queue.state.value.folders.filter { it.driveId == folder.id }.mapTo(HashSet()) { it.id }
        return queue.state.value.items
            .filter { it.folderId in same && it.status == ItemStatus.SENT }
            .mapNotNull { it.upload.fileId }.distinct().filter { it !in known }
            .mapNotNull { existing(it) }
    }

    private fun find(folder: QueueFolder): DriveItem {
        val parentId = folder.parentId ?: return chosenFolder(checkNotNull(folder.driveId))
        folder.driveId?.let { id -> existing(id)?.let { return writable(it) } }
        val parent = contentOf(parentId)
        // Déjà créé par un envoi précédent, ou par une demande dont la réponse s'est perdue.
        val found = parent.items.firstOrNull { it.isFolder && it.name == folder.name }
            ?: try {
                client.createFolder(parent.folder.id, folder.name).also { parent.items += it }
            } catch (e: Exception) {
                // Peut-être créé quand même : relire la liste avant tout nouvel essai.
                forget(parentId)
                throw e
            }
        queue.update(folder.copy(driveId = found.id))
        return found
    }

    /** Null si l'élément a été supprimé ou mis à la corbeille depuis. Un dossier sera alors recréé. */
    private fun existing(id: String, sha256: String? = null): DriveItem? = client.findItem(id)?.takeUnless { it.trashed }.also { if (it == null) gone(id, sha256) }

    private fun chosenFolder(id: String): DriveItem {
        val item = client.findItem(id)
        if (item == null) {
            val lost = FolderState.MISSING.danger(queue.state.value.arrivedIn(id))
            gone(id)
            throw unavailable("Le dossier d'arrivée est supprimé, ou votre accès retiré.", lost, "Retrouvez ce dossier ou demandez l'accès, puis reprenez l'envoi.")
        }
        if (item.trashed) {
            // Choisir un autre dossier ne sauve pas ce qui est déjà dans celui-ci : la consigne passe d'abord.
            val lost = FolderState.TRASHED.danger(queue.state.value.arrivedIn(id))
            gone(id)
            throw unavailable("Le dossier d'arrivée est dans la corbeille de Drive.", lost, "Sortez-le de la corbeille avant 30 jours, puis reprenez l'envoi.")
        }
        return writable(item)
    }

    /** Un droit retiré arrête tout de suite, avec sa cause, au lieu de mettre chaque fichier en échec. */
    private fun writable(item: DriveItem): DriveItem {
        if (item.canAddChildren == false) throw unavailable("Votre compte n'a pas le droit d'ajouter des fichiers dans le dossier d'arrivée.", null, "Demandez ce droit au responsable de Drive, puis reprenez l'envoi.")
        return item
    }

    /** Une ligne par idée, que l'écran distingue : la cause, le danger pour ce qui est déjà arrivé, la sortie. */
    private fun unavailable(cause: String, danger: String?, wayOut: String) =
        DriveException(DriveErrorKind.ACTION_REQUIRED, TARGET_UNAVAILABLE, listOfNotNull(cause, danger, "$wayOut $ELSEWHERE").joinToString("\n"))

    companion object {
        const val TARGET_UNAVAILABLE = "targetUnavailable"

        /** À reprendre quand l'autre envoi du même contenu sera fini. */
        const val SAME_CONTENT = "sameContentLeaving"

        /** Le bouton est sur l'écran de l'envoi arrêté, reconnu par [QueueSettings.needsAnotherFolder]. */
        private const val ELSEWHERE = "Ou choisissez un autre dossier : la liste est gardée."
        private val SHIFTED = Regex("_\\d{1,6}")
    }
}
