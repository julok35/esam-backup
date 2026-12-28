package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.naming.resolveFileNameCollision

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
        if (files.any { it.sha256 != null && it.sha256 == state.sha256 && it.size == state.size }) return null
        // Drive calcule encore l'empreinte de ce fichier : attendre plutôt que d'envoyer un double.
        if (files.any { it.sha256 == null && it.name == item.name && (it.size == null || it.size == state.size) }) {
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

    private fun contentOf(folderId: Long): Content = contents[folderId] ?: run {
        val folder = find(checkNotNull(queue.folder(folderId)) { "Dossier inconnu" })
        Content(folder, client.listChildren(folder).toMutableList(), mutableMapOf()).also { contents[folderId] = it }
    }

    private fun find(folder: QueueFolder): DriveItem {
        val parentId = folder.parentId ?: return chosenFolder(checkNotNull(folder.driveId))
        folder.driveId?.let { id -> existing(id)?.let { return it } }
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

    /** Null si le dossier a été supprimé ou mis à la corbeille depuis : il sera recréé. */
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
            throw unavailable("Le dossier d'arrivée est introuvable dans Drive. Choisissez-en un autre.")
        }
        if (item.trashed) throw unavailable("Le dossier d'arrivée est dans la corbeille de Drive. Sortez-le ou choisissez-en un autre.")
        if (item.canAddChildren == false) throw unavailable("Votre compte n'a pas le droit d'ajouter des fichiers dans le dossier d'arrivée.")
        return item
    }

    private fun unavailable(message: String) = DriveException(DriveErrorKind.ACTION_REQUIRED, TARGET_UNAVAILABLE, message)

    companion object {
        const val TARGET_UNAVAILABLE = "targetUnavailable"
    }
}
