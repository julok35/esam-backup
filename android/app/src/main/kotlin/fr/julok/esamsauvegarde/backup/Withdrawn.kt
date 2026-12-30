// Copies mises à la corbeille de Drive depuis l'appli, vues à la corbeille ou introuvables : retirées de tous les bilans.
package fr.julok.esamsauvegarde.backup

import android.content.Context
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.drive.SentFile
import fr.julok.esamsauvegarde.send.QueueStore
import java.io.IOException

/** Empreintes qui ne comptent plus comme deuxième copie. Gardées même quand la carte ou le SSD ne sont pas là. */
internal class WithdrawnStore(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("corbeille", Context.MODE_PRIVATE)

    val hashes: Set<String> get() = store.getStringSet(KEY, null).orEmpty().toSet()

    /** Ces contenus viennent d'arriver de nouveau dans Drive, vérifiés. */
    fun restore(arrived: Collection<String>) {
        val before = hashes
        val next = before - arrived.toSet()
        if (next != before) save(next)
    }

    fun add(sha256: String) = add(setOf(sha256))

    fun add(sha256: Collection<String>) = save(hashes + sha256)

    /**
     * Dossiers et fichiers vus à la corbeille ou introuvables, et pas encore décomptés partout. Notés avant tout le reste : une
     * coupure ou une file fermée ne fait qu'attendre. Privés, jamais dans un journal.
     */
    val seen: Set<String> get() = store.getStringSet(SEEN, null).orEmpty().toSet()

    fun see(driveId: String) = save(seen + driveId, SEEN)

    fun settled(driveId: String) = save(seen - driveId, SEEN)

    private fun save(next: Set<String>, key: String = KEY) {
        if (!store.edit().putStringSet(key, next).commit()) throw IOException("Retrait non enregistré")
    }

    private companion object {
        const val KEY = "empreintes"
        const val SEEN = "vus"
    }
}

/**
 * À appeler avant de demander la mise à la corbeille de [file]. Lève une erreur si un bilan n'a pas pu être corrigé :
 * le fichier reste alors dans Drive. Le contenu ne compte plus, même si une autre copie en reste dans Drive : le doute
 * profite à la carte, et un nouvel envoi retrouvera cette autre copie sans rien renvoyer. Refusé, sans rien changer, tant
 * que le SSD qui porte les fiches n'est pas là : sans lui, impossible de savoir si le fichier vient d'une carte.
 */
internal fun withdraw(context: Context, file: SentFile) {
    val sha256 = file.sha256 ?: throw refused("Drive contrôle encore ce fichier.")
    // Un envoi arrivé et encore dans la file rendrait plus tard sa copie à la carte : sans elle, rien ne part.
    val queue = QueueStore.getOrNull(context) ?: throw refused("la file d'envoi ne s'ouvre pas. Libérez de la place dans le téléphone, puis réessayez.")
    if (queue.state.value.items.any { !it.status.isArrived && it.upload.fileId == file.id }) {
        throw refused("son envoi n'est pas terminé. Attendez la fin de l'envoi.")
    }
    val memory = BackupMemory(context)
    val ssd = memory.holderOf(context, sha256) ?: throw refused(SSD_NEEDED)
    try {
        memory.withdraw(ssd, sha256, queue)
    } catch (_: IOException) {
        throw refused("le bilan des cartes n'a pas pu être corrigé. Il reste dans Drive. Débranchez et rebranchez le SSD, puis réessayez.")
    } finally {
        BackupModel.copiesChanged(context)
    }
}

/**
 * Drive vient de répondre que [driveId] est à la corbeille, ou introuvable (supprimé, ou accès retiré) : un dossier
 * d'arrivée, ou un fichier de contenu [sha256]. Jamais sur une panne ni un jeton refusé. Ce qui s'y trouve ne compte
 * plus comme copie, et les cartes repassent à « Ne pas formater ». Contrairement à [withdraw], jamais refusé : c'est constaté, pas demandé. Sans le SSD ou la file, le reste se fait à leur retour. La copie ne compte
 * de nouveau qu'après un nouvel envoi vérifié, qui ne transfère rien si le fichier est revenu à sa place.
 */
internal fun noticeGone(context: Context, driveId: String, sha256: String? = null) {
    var changed = true
    try {
        changed = BackupMemory(context).goneSeen(context, driveId, sha256)
    } finally {
        if (changed) BackupModel.copiesChanged(context)
    }
}

/**
 * Lit un dossier de Drive avant de s'en servir. À la corbeille ou introuvable, ce qui y était arrivé est d'abord
 * décompté, puis une erreur le dit, suivie de [then].
 */
internal fun DriveClient.openFolder(context: Context, id: String, name: String, then: String = ""): DriveItem {
    val item = try {
        getItem(id)
    } catch (e: DriveException) {
        if (!e.isNotFound) throw e
        null
    }
    if (item != null && !item.trashed) return item
    noticeGone(context, id)
    val what = if (item == null) "« $name » est introuvable dans Drive : supprimé, ou votre accès a été retiré. Ce qu'il contenait ne compte plus comme copie."
    else "« ${item.name} » est dans la corbeille de Drive : ce qu'il contient ne compte plus comme copie."
    throw refused("$what Ne formatez pas les cartes concernées.${if (then.isEmpty()) "" else " $then"}")
}

internal const val SSD_NEEDED = "Branchez le SSD qui a servi pour la carte de ce fichier : l'appli doit d'abord y noter que la carte n'a plus ses deux copies."

private fun refused(message: String) = DriveException(DriveErrorKind.ACTION_REQUIRED, "refusedByApp", message)
