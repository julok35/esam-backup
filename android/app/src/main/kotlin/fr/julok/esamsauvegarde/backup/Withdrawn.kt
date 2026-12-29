// Copies mises à la corbeille de Drive depuis l'appli : retirées de tous les bilans avant la demande à Google.
package fr.julok.esamsauvegarde.backup

import android.content.Context
import fr.julok.esamsauvegarde.core.backup.olderWithOneCopy
import fr.julok.esamsauvegarde.core.backup.withdrawn
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.SentFile
import fr.julok.esamsauvegarde.send.QueueStore
import java.io.IOException

/** Empreintes qui ne comptent plus comme deuxième copie. Gardées même quand la carte ou le SSD ne sont pas là. */
internal class WithdrawnStore(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("corbeille", Context.MODE_PRIVATE)

    val hashes: Set<String> get() = store.getStringSet(KEY, null).orEmpty().toSet()

    fun add(sha256: String) = save(hashes + sha256)

    /** Ces contenus viennent d'arriver de nouveau dans Drive, vérifiés. */
    fun restore(arrived: Collection<String>) {
        val before = hashes
        val next = before - arrived.toSet()
        if (next != before) save(next)
    }

    private fun save(next: Set<String>) {
        if (!store.edit().putStringSet(KEY, next).commit()) throw IOException("Retrait non enregistré")
    }

    private companion object {
        const val KEY = "empreintes"
    }
}

/**
 * À appeler avant de demander la mise à la corbeille de [file]. Lève une erreur si rien n'a pu être noté : le
 * fichier reste alors dans Drive. Toutes ses copies connues sont décomptées : le doute profite à la carte.
 */
internal fun withdraw(context: Context, file: SentFile) {
    val sha256 = file.sha256 ?: throw IOException("Empreinte inconnue")
    val queue = QueueStore.get(context)
    val items = queue.state.value.items
    if (items.any { !it.status.isArrived && it.upload.fileId == file.id }) {
        throw DriveException(DriveErrorKind.ACTION_REQUIRED, "refusedByApp", "son envoi n'est pas terminé. Attendez la fin de l'envoi.")
    }
    val store = WithdrawnStore(context)
    store.add(sha256)
    val arrived = items.filter { it.status.isArrived && it.upload.sha256 == sha256 }
    val memory = BackupMemory(context)
    val operation = memory.operation
    val safety = operation?.safety
    if (operation != null && safety != null) {
        val batch = queue.state.value.batches.firstOrNull { it.createdAtMs == operation.batchAtMs }
        // La file a pu être vidée depuis : le fichier compte alors quand même.
        val lost = if (sha256 in operation.hashes) maxOf(1, arrived.count { it.batchId == batch?.id }) else 0
        val older = olderWithOneCopy(operation.elsewhere, operation.olderSafe, store.hashes)
        memory.operation = operation.copy(safety = safety.withdrawn(lost, older))
    }
    if (arrived.isNotEmpty()) queue.remove(arrived.mapTo(HashSet()) { it.id })
    BackupModel.refresh(context)
}
