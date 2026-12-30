/* Contrôle avant un départ : l'autorisation et le dossier de Drive permettent-ils l'envoi ? */
package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import java.io.IOException

/** Résultat du contrôle, avec une phrase qui dit quoi faire. */
data class SendReadiness(
    val level: Level,
    val text: String,
    /** Des dossiers d'envois passés ont quitté Drive : des cartes n'ont plus leurs deux copies. Vrai quel que soit [level]. */
    val copiesLost: Boolean = false,
    /** Le contrôle de ces dossiers n'est pas allé au bout. */
    val copiesUnchecked: Boolean = false,
) {
    enum class Level {
        /** Tout est vérifié : l'envoi peut partir. */
        READY,

        /** Le départ est possible, mais l'envoi attendra, ou quelque chose n'a pas pu être vérifié. */
        WARNING,

        /** L'envoi échouerait : Julok doit agir avant de partir. La copie vers le SSD reste possible. */
        ACTION,
    }

    /** Ajoute une remarque, sans jamais cacher une action nécessaire. */
    fun withWarning(warning: String?): SendReadiness = when {
        warning == null || level == Level.ACTION -> this
        level == Level.READY -> copy(level = Level.WARNING, text = warning)
        else -> copy(text = "$text $warning")
    }

    companion object {
        const val UNVERIFIED = "Google ne répond pas : l'autorisation et le dossier n'ont pas pu être vérifiés. " +
            "L'envoi essaiera tout seul, et une notification vous préviendra s'il faut agir."

        /** Un appel à Drive, qui demande aussi un jeton sans écran. Bloquant. [onGone] : le dossier est à la corbeille, ou introuvable. */
        fun ofDestination(client: DriveClient, folderId: String, folderName: String, onGone: () -> Unit): SendReadiness = try {
            val folder = client.findItem(folderId)
            if (folder == null || folder.trashed) onGone()
            when {
                folder == null -> action("Le dossier « $folderName » est introuvable dans Drive : supprimé, ou votre accès a été retiré. Ce qu'il contenait ne compte plus comme copie. Choisissez-le de nouveau.")
                folder.trashed -> action("Le dossier « ${folder.name} » est dans la corbeille de Drive : ce qu'il contient ne compte plus comme copie. Choisissez-en un autre.")
                !folder.isFolder -> action("« ${folder.name} » n'est pas un dossier. Choisissez le dossier de l'année.")
                folder.canAddChildren == false ->
                    action("Votre compte n'a pas le droit d'ajouter des fichiers dans « ${folder.name} ».")
                else -> SendReadiness(Level.READY, "Prêt : l'envoi ira dans « ${folder.name} ».")
            }
        } catch (e: DriveException) {
            when {
                e.kind == DriveErrorKind.TEMPORARY -> SendReadiness(Level.WARNING, UNVERIFIED)
                else -> action(e.userMessage)
            }
        } catch (_: IOException) {
            SendReadiness(Level.WARNING, UNVERIFIED)
        }

        private fun action(text: String) = SendReadiness(Level.ACTION, text)
    }
}
