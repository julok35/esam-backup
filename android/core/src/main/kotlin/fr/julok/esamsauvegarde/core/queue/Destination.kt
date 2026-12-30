package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.DamagedCopy
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveItem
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
internal class Destination(private val queue: UploadQueue, private val client: DriveClient) {
    /** Contenu connu d'un dossier de Drive. */
    private class Content(val folder: DriveItem, val items: MutableList<DriveItem>, val taken: MutableMap<Long, String>)

    private val contents = HashMap<Long, Content>()

    /** Donne à l'envoi son dossier et un nom libre. Null si le même contenu y est déjà. */
    @Synchronized
    fun arrange(item: QueueItem, state: UploadState): UploadState? {
        val content = contentOf(item.folderId)
        val files = content.items.filterNot { it.isFolder }
        // Un fichier marqué abîmé ne tient jamais lieu de copie, même si son contenu est bon : l'appli demande de le supprimer.
        val refused = queue.state.value.items.flatMapTo(HashSet()) { other -> other.upload.damaged.map { it.id } }
        val usable = files.filterNot { it.isSetAside || it.id in refused }
        if (usable.any { it.sha256 != null && it.sha256 == state.sha256 && it.size == state.size }) return null
        // Drive calcule encore l'empreinte de ce fichier : attendre plutôt que d'envoyer un double.
        if (files.any { it.sha256 == null && isNameOf(item.name, it.name) && (it.size == null || it.size == state.size) }) {
            contents.remove(item.folderId)
            throw DriveException(
                DriveErrorKind.TEMPORARY, "checksumPending", "Drive contrôle encore un fichier du même nom.",
            )
        }
        val used = files.map { it.name } + content.taken.filterKeys { it != item.id }.values
        val name = resolveFileNameCollision(item.name, used)
        content.taken[item.id] = name
        return state.copy(parentId = content.folder.id, name = name)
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
    fun setAside(item: QueueItem): Boolean {
        contents.remove(item.folderId)
        val upload = item.upload
        return setAside(DamagedCopy(upload.fileId ?: return false, upload.name))
    }

    /** Retire le nom du vrai à un fichier faux. Faux si Google refuse ou ne répond pas. */
    @Synchronized
    fun setAside(copy: DamagedCopy): Boolean {
        val dot = copy.name.lastIndexOf('.').takeIf { it > 0 } ?: copy.name.length
        return try {
            client.rename(copy.id, copy.name.substring(0, dot) + SET_ASIDE + copy.name.substring(dot))
            true
        } catch (e: IOException) {
            // Supprimé de Drive entre-temps : plus personne ne peut s'y tromper.
            (e as? DriveException)?.httpCode == 404
        }
    }

    /** Un fichier vient d'arriver : le compter sans redemander la liste. */
    @Synchronized
    fun arrived(item: QueueItem) {
        val content = contents[item.folderId] ?: return
        val upload = item.upload
        content.taken.remove(item.id)
        content.items += DriveItem(
            id = upload.fileId ?: return, name = upload.name, mimeType = upload.mimeType, driveId = content.folder.driveId,
            canAddChildren = null, size = upload.size, sha256 = upload.sha256, trashed = false,
        )
    }

    /** Oublie ce qu'on croyait savoir : le prochain envoi reposera la question à Drive. */
    @Synchronized
    fun forget(folderId: Long) {
        contents.remove(folderId)
    }

    /** Un dossier a disparu : ceux du dessus ont pu disparaître avec lui. */
    @Synchronized
    fun forgetAll() = contents.clear()

    private fun contentOf(folderId: Long): Content = contents[folderId] ?: run {
        val folder = find(checkNotNull(queue.folder(folderId)) { "Dossier inconnu" })
        val listed = client.listChildren(folder)
        Content(folder, (listed + justSent(folderId, folder, listed)).toMutableList(), mutableMapOf()).also { contents[folderId] = it }
    }

    /**
     * La liste de Drive a parfois du retard sur un envoi qui vient de finir. Ce que la file dit envoyé et que la
     * liste ne montre pas est donc demandé un par un ; un fichier supprimé ou déplacé depuis ne compte pas.
     */
    private fun justSent(folderId: Long, folder: DriveItem, listed: List<DriveItem>): List<DriveItem> {
        val known = listed.mapTo(HashSet()) { it.id }
        return queue.state.value.items
            .filter { it.folderId == folderId && it.status == ItemStatus.SENT }
            .mapNotNull { it.upload.fileId }.distinct().filter { it !in known }
            .mapNotNull { existing(it) }
            .filter { it.parents.isEmpty() || folder.id in it.parents }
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
                contents.remove(parentId)
                throw e
            }
        queue.update(folder.copy(driveId = found.id))
        return found
    }

    /** Null si l'élément a été supprimé ou mis à la corbeille depuis. Un dossier sera alors recréé. */
    private fun existing(id: String): DriveItem? = try {
        client.getItem(id).takeUnless { it.trashed }
    } catch (e: DriveException) {
        if (e.httpCode != 404) throw e
        null
    }

    private fun chosenFolder(id: String): DriveItem {
        val item = try {
            client.getItem(id)
        } catch (e: DriveException) {
            if (e.httpCode != 404) throw e
            val lost = FolderState.MISSING.danger(queue.state.value.arrivedIn(id))
            throw unavailable("Le dossier d'arrivée est introuvable dans Drive.", lost, "Rétablissez ce dossier ou votre accès, puis reprenez l'envoi.")
        }
        if (item.trashed) {
            // Choisir un autre dossier ne sauve pas ce qui est déjà dans celui-ci : la consigne passe d'abord.
            val lost = FolderState.TRASHED.danger(queue.state.value.arrivedIn(id))
            throw unavailable("Le dossier d'arrivée est dans la corbeille de Drive.", lost, if (lost != null) "Ensuite, reprenez l'envoi." else "Sortez-le de la corbeille, puis reprenez l'envoi.")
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

        /** Le bouton est sur l'écran de l'envoi arrêté, reconnu par [QueueSettings.needsAnotherFolder]. */
        private const val ELSEWHERE = "Ou choisissez un autre dossier : la liste est gardée."
        private val SHIFTED = Regex("_\\d{1,6}")
    }
}
