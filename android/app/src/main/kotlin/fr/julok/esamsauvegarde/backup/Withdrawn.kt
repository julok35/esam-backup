// Copies mises à la corbeille de Drive depuis l'appli, vues à la corbeille ou introuvables : retirées de tous les bilans.
package fr.julok.esamsauvegarde.backup

import android.content.Context
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveEntry
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.drive.Found
import fr.julok.esamsauvegarde.core.drive.SentFile
import fr.julok.esamsauvegarde.core.queue.TargetFolder
import fr.julok.esamsauvegarde.desk.DeskModel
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
    val seen: Set<Lost> get() = read(SEEN).mapTo(HashSet()) { note ->
        note.split(' ').let { Lost(it[0], it.getOrNull(1)?.ifEmpty { null }, isFolder = it.getOrNull(2) == FOLDER) }
    }

    fun see(driveId: String, sha256: String? = null, isFolder: Boolean = false) = save(read(SEEN) + noteOf(Lost(driveId, sha256, isFolder)), SEEN)

    /**
     * Pertes décomptées d'après la file, dont on ne sait pas encore tout : c'était peut-être un dossier au-dessus d'autres
     * arrivées, que la file ne relie pas. Elles restent notées tant que ces dossiers n'ont pas été relus dans Drive.
     */
    val toReread: Set<String> get() = read(REREAD)

    /** [lost] est décompté d'après la file. [reread] : il reste des dossiers d'arrivée à relire. */
    fun settled(lost: Lost, reread: Boolean) {
        val edit = store.edit().putStringSet(SEEN, read(SEEN) - noteOf(lost))
        if (reread) edit.putStringSet(REREAD, toReread + lost.driveId)
        if (!edit.commit()) throw IOException("Retrait non enregistré")
    }

    fun allReread() = save(emptySet(), REREAD)

    /**
     * Fichiers et sous-dossiers que leur dossier ne montre plus, et dont Drive n'a encore rien dit : notés avant de le lui
     * demander. Chacun peut être perdu : tant qu'il en reste un, aucune carte n'est dite formatable.
     */
    val absent: Set<String> get() = read(ABSENT).mapTo(LinkedHashSet()) { it.substringAfter(' ') }

    /**
     * [folder] a été lu en entier : [missing] y manque, [shown] s'y trouve. Un élément que Drive a déjà dit vivant ailleurs
     * n'est redemandé que s'il reste de la place, parmi [room] : rouvrir un dossier avance toujours.
     */
    fun absentFrom(folder: String, missing: Set<String>, shown: Set<String>, room: Int) {
        val (here, others) = read(ELSEWHERE).partition { it.startsWith("$folder ") }
        val absent = read(ABSENT).filterTo(HashSet()) { it.substringAfter(' ') !in shown }
        val alive = here.mapTo(HashSet()) { it.substringAfter(' ') } intersect missing
        val fresh = missing - alive
        val again = alive.shuffled().take((room - (absent.map { it.substringAfter(' ') } + fresh).distinct().size).coerceAtLeast(0))
        save(absent + (fresh + again).map { "$folder $it" }, others.toSet() + (alive - again.toSet()).map { "$folder $it" })
    }

    /** Drive a répondu pour [id] : il est vivant ([alive]), ou sa perte est déjà notée. */
    fun answered(id: String, alive: Boolean) {
        val notes = read(ABSENT).filterTo(HashSet()) { it.substringAfter(' ') == id }
        save(read(ABSENT) - notes, if (alive) read(ELSEWHERE) + notes else read(ELSEWHERE))
    }

    private fun save(absent: Set<String>, elsewhere: Set<String>) {
        if (absent == read(ABSENT) && elsewhere == read(ELSEWHERE)) return
        if (!store.edit().putStringSet(ABSENT, absent).putStringSet(ELSEWHERE, elsewhere).commit()) throw IOException("Absence non enregistrée")
    }

    private fun noteOf(lost: Lost) = "${lost.driveId} ${lost.sha256.orEmpty()} ${if (lost.isFolder) FOLDER else ""}".trimEnd()

    private fun read(key: String): Set<String> = store.getStringSet(key, null).orEmpty().toSet()

    private fun save(next: Set<String>, key: String = KEY) {
        if (!store.edit().putStringSet(key, next).commit()) throw IOException("Retrait non enregistré")
    }

    /** Ce qui a quitté Drive : un fichier de contenu [sha256] si Google l'a dit, un dossier à coup sûr si [isFolder], sinon l'un ou l'autre. */
    data class Lost(val driveId: String, val sha256: String?, val isFolder: Boolean)

    private companion object {
        const val KEY = "empreintes"
        const val SEEN = "vus"
        const val REREAD = "relire"
        const val ABSENT = "absents"
        const val ELSEWHERE = "ailleurs"
        const val FOLDER = "dossier"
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
 * [isFolder] : c'est à coup sûr un dossier. La file ne connaît pas ce qui est au-dessus des dossiers désignés : après la
 * perte d'un dossier, ceux où d'autres fichiers sont arrivés sont relus avec [drive].
 */
internal fun noticeGone(context: Context, driveId: String, sha256: String? = null, isFolder: Boolean = false, drive: DriveClient? = null) {
    var changed = true
    try {
        changed = BackupMemory(context).goneSeen(context, driveId, sha256, isFolder)
    } finally {
        if (changed) BackupModel.copiesChanged(context)
    }
    rereadArrivals(context, drive)
}

/**
 * Relit les dossiers d'arrivée encore comptés, si une perte l'exige. Sans réponse de Drive, la perte reste notée, aucune
 * carte n'est dite formatable, et la suite sera relue la prochaine fois que l'appli regardera Drive.
 */
internal fun rereadArrivals(context: Context, drive: DriveClient? = null) {
    val memory = BackupMemory(context)
    if (!memory.hasToReread) return
    try {
        val client = drive ?: DeskModel.connect(context).client
        memory.reread(context) { client.folderState(it).losesCopies }
    } catch (_: IOException) {
        // Voir plus haut : rien n'est effacé.
    } catch (_: RuntimeException) {
        // Services de Google absents : pareil.
    } finally {
        BackupModel.copiesChanged(context)
    }
}

/**
 * L'appli va déplacer [file] dans [folder]. Sa nouvelle place est notée avant la demande, puis remplace l'ancienne : la perte
 * de l'un des deux dossiers décompte toujours la bonne copie, même si la réponse de Google se perd.
 */
internal fun noteMove(context: Context, file: SentFile, folder: DriveItem): (Boolean) -> Unit {
    val queue = QueueStore.getOrNull(context) ?: throw refused("la file d'envoi ne s'ouvre pas. Libérez de la place dans le téléphone, puis réessayez.")
    val noted = try {
        queue.remember(file.id, file.sha256, folder.id)
    } catch (_: IOException) {
        throw refused("sa nouvelle place n'a pas pu être notée. Libérez de la place dans le téléphone, puis réessayez.")
    }
    return { moved ->
        try {
            if (moved) queue.relocate(file.id, file.sha256, TargetFolder(folder.id, folder.name)) else queue.forget(noted)
        } catch (_: IOException) {
            // Les deux places restent notées : perdre l'une ou l'autre décompte la copie.
        }
    }
}

/**
 * [folder] vient d'être lu en entier et montre [entries]. Ce que l'appli y avait mis et qui n'y est plus est noté, puis demandé
 * à Drive : jeté ou introuvable, il ne compte plus. Rend une phrase s'il en reste sans réponse : aucune carte n'est alors
 * dite formatable.
 */
internal fun checkMissing(context: Context, drive: DriveClient, folder: DriveItem, entries: List<DriveEntry>): String? {
    // Fermée, la file ne dit plus rien : une perte vue autrement serait notée, voir [BackupMemory.goneSeen].
    val queue = QueueStore.getOrNull(context) ?: return "La file d'envoi ne s'ouvre pas : l'appli n'a pas pu contrôler ce dossier. Ne formatez aucune carte avant de l'avoir rouvert."
    val state = queue.state.value
    val shown = entries.mapTo(HashSet()) { it.id }
    val contents = state.unidentifiedIn(folder.id) - entries.mapNotNullTo(HashSet()) { it.sha256 }
    if (contents.isNotEmpty()) {
        BackupMemory(context).contentsGone(context, contents, queue)
        BackupModel.copiesChanged(context)
    }
    BackupMemory(context).absentFrom(folder.id, state.expectedIn(folder.id) - shown, shown, MAX_ASKED)
    val refused = askAbsent(context, drive).refused
    val left = WithdrawnStore(context).absent.size
    val notes = listOfNotNull(refusedText(refused), if (left > 0) leftText(left) else null)
    return if (notes.isEmpty()) null else notes.joinToString("\n")
}

private fun refusedText(count: Int): String? = when (count) {
    0 -> null
    1 -> "Google refuse de montrer 1 élément envoyé : il ne compte plus comme copie. Ne formatez pas la carte concernée avant un nouvel envoi vérifié."
    else -> "Google refuse de montrer $count éléments envoyés : ils ne comptent plus comme copie. Ne formatez pas les cartes concernées avant un nouvel envoi vérifié."
}

private fun leftText(left: Int): String {
    val what = if (left == 1) "1 élément envoyé n'est plus à sa place et n'a pas pu être contrôlé" else "$left éléments envoyés ne sont plus à leur place et n'ont pas pu être contrôlés"
    return "Ne formatez aucune carte : $what. L'appli en contrôle $MAX_ASKED à la fois. Rouvrez ce dossier avec du réseau pour continuer."
}

/** [lost] : éléments décomptés, dont [refused] parce que Google refuse d'en répondre. */
internal class AbsentAnswers(val lost: Int, val refused: Int)

/**
 * Demande à Drive ce que sont devenus les éléments notés absents, [limit] au plus. Une coupure ne perd rien : les réponses déjà
 * reçues comptent, les autres restent notés. Absent de son dossier lu en entier ET refusé durablement par Google : dans le
 * doute, cet élément-là est décompté, et lui seul. Un renvoi le rétablit.
 */
internal fun askAbsent(context: Context, drive: DriveClient, limit: Int = MAX_ASKED): AbsentAnswers {
    val store = WithdrawnStore(context)
    val memory = BackupMemory(context)
    val asked = store.absent
    var gone = 0
    var refused = 0
    if (asked.isEmpty()) return AbsentAnswers(gone, refused)
    try {
        val queue = QueueStore.getOrNull(context) ?: return AbsentAnswers(gone, refused)
        drive.findItems(asked.take(limit)) { id, found ->
            val item = (found as? Found.Item)?.item
            val lost = item == null || item.trashed
            if (lost) {
                gone++
                if (found == Found.Refused) refused++
                noticeGone(context, id, item?.sha256, isFolder = item?.isFolder ?: !queue.state.value.isKnownFile(id), drive = drive)
            } else if (!item.isFolder) {
                // Déplacé avec Google Drive : sa nouvelle place compte aussi, pour le jour où elle serait jetée.
                item.parents.singleOrNull()?.let { queue.remember(id, item.sha256, it) }
            }
            memory.absenceAnswered(id, alive = !lost)
        }
    } catch (_: IOException) {
        // Ceux qui restent sont notés : les cartes attendent.
    } finally {
        // Une carte lue pendant la question a pu être dite illisible pour rien, ou verte juste avant la note.
        if (store.absent.isNotEmpty() || BackupModel.state.value.plugged is PluggedCard.Unreadable) BackupModel.copiesChanged(context)
    }
    return AbsentAnswers(gone, refused)
}

private const val MAX_ASKED = 50

/**
 * Lit un dossier de Drive avant de s'en servir. À la corbeille ou introuvable, ce qui y était arrivé est d'abord
 * décompté, puis une erreur le dit, suivie de [then].
 */
internal fun DriveClient.openFolder(context: Context, id: String, name: String, then: String = ""): DriveItem {
    val item = findItem(id)
    if (item != null && !item.trashed) return item
    noticeGone(context, id, isFolder = true, drive = this)
    val what = if (item == null) "« $name » est introuvable dans Drive : supprimé, ou votre accès a été retiré. Ce qu'il contenait ne compte plus comme copie."
    else "« ${item.name} » est dans la corbeille de Drive : ce qu'il contient ne compte plus comme copie."
    throw refused("$what Ne formatez pas les cartes concernées.${if (then.isEmpty()) "" else " $then"}")
}

internal const val SSD_NEEDED = "Branchez le SSD qui a servi pour la carte de ce fichier : l'appli doit d'abord y noter que la carte n'a plus ses deux copies."

private fun refused(message: String) = DriveException(DriveErrorKind.ACTION_REQUIRED, REFUSED, message)

internal const val REFUSED = "refusedByApp"
