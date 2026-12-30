package fr.julok.esamsauvegarde.backup

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.CopyService
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardBook
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.backup.CopyOrder
import fr.julok.esamsauvegarde.core.backup.Flights
import fr.julok.esamsauvegarde.core.backup.IndexStore
import fr.julok.esamsauvegarde.core.backup.isoInstant
import fr.julok.esamsauvegarde.core.backup.withdrawn
import fr.julok.esamsauvegarde.core.drive.DriveUpload
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.naming.withRecent
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.send.QueueStore
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Une sauvegarde lancée, de l'appui sur « Sauvegarder » jusqu'au bilan. */
internal data class Operation(
    val target: BackupTarget,
    /** Début, au format ISO : les reprises comptent dans le même bilan. */
    val startedAt: String,
    /** Empreinte de la carte au départ : une reprise refuse une autre carte. */
    val fingerprint: String,
    /** Envoyer aussi vers Drive. */
    val send: Boolean,
    /** Fiche de la carte sur le SSD, une fois la sauvegarde terminée. */
    val cardId: String? = null,
    /** Bilan de la sauvegarde. Null tant qu'elle n'est pas finie. */
    val safety: CardSafety? = null,
    /** Date de création de son lot dans la file d'envoi. Le numéro, lui, resservirait après « Vider la file ». */
    val batchAtMs: Long? = null,
    /** Empreintes calculées à la lecture de la carte : seules celles-là comptent comme deuxième copie. */
    val hashes: Set<String> = emptySet(),
    /** Empreintes des fichiers de la carte déjà sauvegardés dans d'autres interventions. */
    val elsewhere: Set<String> = emptySet(),
    /** Par quels fichiers commencer, pour la copie comme pour l'envoi. */
    val order: CopyOrder = CopyOrder(),
    /** Envoyer chaque fichier dès sa vérification sur le SSD, sans attendre la fin de la copie. */
    val sendWhileCopying: Boolean = false,
    /** Contenus mis à la corbeille de Drive depuis ce bilan : déjà décomptés de [safety]. */
    val lost: Set<String> = emptySet(),
) {
    val awaitsBackup: Boolean get() = send && safety == null

    fun toJson(): String = JSONObject().apply {
        put("year", target.year).put("intervention", target.intervention).put("source", target.source)
        put("startedAt", startedAt).put("fingerprint", fingerprint).put("send", send)
        put("cardId", cardId).put("batchAtMs", batchAtMs).put("hashes", JSONArray(hashes))
        put("elsewhere", JSONArray(elsewhere)).put("lost", JSONArray(lost))
        put("order", order.toText()).put("sendWhileCopying", sendWhileCopying)
        safety?.let {
            put("complete", it.complete).put("saved", it.saved).put("older", it.older)
            put("toSend", it.toSend).put("sent", it.sent).put("sendFailed", it.sendFailed)
        }
    }.toString()

    companion object {
        fun fromJson(text: String): Operation? = try {
            val json = JSONObject(text)
            Operation(
                BackupTarget(json.getString("year"), json.getString("intervention"), json.getString("source")),
                json.getString("startedAt"), json.getString("fingerprint"), json.getBoolean("send"),
                json.optString("cardId").ifEmpty { null },
                if (json.has("complete")) {
                    CardSafety(
                        json.getBoolean("complete"), json.getInt("saved"), json.getInt("older"),
                        json.getInt("toSend"), json.getInt("sent"), json.getInt("sendFailed"),
                    )
                } else {
                    null
                },
                if (json.has("batchAtMs")) json.getLong("batchAtMs") else null,
                json.getJSONArray("hashes").toSet(),
                json.optJSONArray("elsewhere")?.toSet().orEmpty(),
                // Absents d'une sauvegarde lancée par une version plus ancienne.
                CopyOrder.parse(json.optString("order")), json.optBoolean("sendWhileCopying"),
                json.optJSONArray("lost")?.toSet().orEmpty(),
            )
        } catch (_: JSONException) {
            null
        }

        private fun JSONArray.toSet() = List(length(), ::getString).toSet()
    }
}

/** Copie commencée sur un SSD et pas encore terminée : seule celle-là peut être effacée après une coupure. */
internal data class Leftover(val volume: String, val path: List<String>, val name: String)

/**
 * Envoi d'une carte, suivi jusqu'à ce que sa fiche dise que tout est dans Drive. Gardé à part de l'[Operation] :
 * la carte suivante est souvent lancée avant la fin de l'envoi de la précédente.
 */
internal data class Delivery(
    val cardId: String,
    val batchAtMs: Long,
    /** Empreintes à envoyer, calculées à la lecture de la carte. */
    val hashes: Set<String>,
    /** Celles que Drive a confirmées. */
    val arrived: Set<String> = emptySet(),
    /** Celles déjà notées sur la fiche de la carte. */
    val noted: Int = 0,
)

/** Stockage privé, écrit tout de suite : l'appli peut être tuée à tout moment. */
internal class BackupMemory(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("sauvegarde", Context.MODE_PRIVATE)
    private val withdrawn = WithdrawnStore(context)

    var operation: Operation?
        get() = store.getString("operation", null)?.let(Operation::fromJson)
        // Sous verrou : la fin d'un envoi complète le bilan pendant que la carte suivante démarre.
        set(value) = synchronized(LOCK) { store.edit(commit = true) { putString("operation", value?.toJson()) } }

    /** Derniers appareils saisis, le plus récent d'abord. */
    val recentSources: List<String>
        get() = store.getString("appareils", null)?.split('\n').orEmpty()

    fun rememberSource(name: String) =
        store.edit(commit = true) { putString("appareils", withRecent(recentSources, name).joinToString("\n").ifEmpty { null }) }

    /** Derniers choix de Julok, proposés à la carte suivante. */
    var order: CopyOrder
        get() = CopyOrder.parse(store.getString("ordre", null).orEmpty())
        set(value) = store.edit { putString("ordre", value.toText()) }

    var sendWhileCopying: Boolean
        get() = store.getBoolean("envoi_pendant_copie", false)
        set(value) = store.edit { putBoolean("envoi_pendant_copie", value) }

    val leftovers: List<Leftover>
        get() = store.getStringSet("incompletes", null).orEmpty().map { line ->
            line.split('\n').let { Leftover(it.first(), it.subList(1, it.size - 1), it.last()) }
        }

    fun add(leftover: Leftover) = change { it + leftover.line }

    fun remove(leftover: Leftover) = change { it - leftover.line }

    private val Leftover.line get() = (listOf(volume) + path + name).joinToString("\n")

    private fun change(update: (Set<String>) -> Set<String>) = synchronized(LOCK) {
        val next = update(store.getStringSet("incompletes", null).orEmpty().toSet())
        store.edit(commit = true) { putStringSet("incompletes", next) }
    }

    /** Envois dont la fiche de carte n'est pas encore à jour. */
    var deliveries: List<Delivery>
        get() = try {
            val list = JSONArray(store.getString("envois_cartes", null) ?: "[]")
            List(list.length()) { i ->
                val json = list.getJSONObject(i)
                fun hashes(key: String) = json.getJSONArray(key).let { h -> List(h.length(), h::getString).toSet() }
                Delivery(json.getString("cardId"), json.getLong("batchAtMs"), hashes("hashes"), hashes("arrived"), json.getInt("noted"))
            }
        } catch (_: JSONException) {
            emptyList()
        }
        private set(value) = store.edit(commit = true) {
            val list = JSONArray()
            for (it in value.takeLast(MAX_DELIVERIES)) {
                list.put(
                    JSONObject().put("cardId", it.cardId).put("batchAtMs", it.batchAtMs).put("noted", it.noted)
                        .put("hashes", JSONArray(it.hashes)).put("arrived", JSONArray(it.arrived)),
                )
            }
            putString("envois_cartes", list.toString())
        }

    /** À suivre jusqu'au bout, même si une autre carte est sauvegardée entre-temps. */
    fun follow(delivery: Delivery) = synchronized(LOCK) {
        deliveries = deliveries.filterNot { it.cardId == delivery.cardId && it.batchAtMs == delivery.batchAtMs } + delivery
    }

    /**
     * Note sur la fiche de chaque carte ce que Drive a confirmé. Sans le bon SSD, la fiche reste « une copie »
     * et la preuve est gardée ici, pour la prochaine fois.
     */
    fun settle(context: Context, queue: QueueSnapshot) = synchronized(LOCK) {
        val tree = CopyMemory(context).ssd
        // Une copie en cours réécrirait l'index à partir de ce qu'elle en a déjà lu : elle s'en charge à son départ.
        if (tree != null && !CopyService.isBusy) distrustChanged(SsdStore(context, tree), queue)
        settleWithdrawn(context, tree)
        val before = deliveries
        if (before.isEmpty()) return@synchronized
        val seen = before.map { delivery ->
            delivery.copy(arrived = delivery.arrived + arrivedHashes(queue, delivery.batchAtMs).filter { it in delivery.hashes })
        }
        // Avant l'écriture sur le SSD : la file peut être vidée, l'appli tuée ou le SSD retiré.
        if (seen != before) deliveries = seen
        val ssd = tree ?: return@synchronized
        val at = isoInstant(System.currentTimeMillis())
        val after = seen.map { delivery ->
            if (delivery.arrived.size == delivery.noted) return@map delivery
            val noted = try {
                CardBook(SsdStore(context, ssd)).confirmOnDrive(delivery.cardId, delivery.arrived, at)
            } catch (_: StorageException) {
                false
            }
            if (noted) delivery.copy(noted = delivery.arrived.size) else delivery
        }.filterNot { it.noted == it.hashes.size }
        if (after != seen) deliveries = after
    }

    /**
     * Contenus mis à la corbeille : revenus dans Drive par un nouvel envoi vérifié, ils comptent de nouveau. Les
     * autres sont retirés des fiches du SSD, s'il n'était pas branché à ce moment-là.
     */
    private fun settleWithdrawn(context: Context, tree: Uri?) {
        if (withdrawn.hashes.isEmpty() && !hasUnknownLoss) return
        // Sans la file, rien ne dit ce qui est perdu ou revenu : tout reste décompté.
        val opened = QueueStore.getOrNull(context) ?: return
        try {
            settleGone(opened)
        } catch (_: IOException) {
            return
        }
        // La file du moment, et non celle reçue par l'appelant : lue avant le retrait, elle rendrait la copie perdue.
        val back = opened.state.value.items.filter { it.status.isArrived }.mapNotNullTo(HashSet()) { it.upload.sha256 }
        try {
            withdrawn.restore(back)
            operation?.let { current -> if (current.lost.any { it in back }) operation = current.copy(lost = current.lost - back) }
            if (tree != null) CardBook(SsdStore(context, tree)).withdraw(withdrawn.hashes)
        } catch (_: IOException) {
            // Rien n'est perdu : ces contenus restent décomptés, et ce sera refait à la prochaine lecture.
        }
    }

    /**
     * Oublie partout la copie de [sha256] dans Drive : ce téléphone, le dernier bilan, l'envoi suivi, la file, puis les
     * deux exemplaires des fiches du SSD. À appeler avant de demander la corbeille à Google : à la moindre erreur, la
     * demande ne doit pas partir. [ssd] : celui de [holderOf].
     */
    fun withdraw(ssd: SsdStore, sha256: String, queue: UploadQueue) = synchronized(LOCK) {
        forget(setOf(sha256))
        // En dernier de ce qui est sur le téléphone : un envoi arrivé et encore dans la file rendrait sa copie à la carte.
        queue.lose(queue.state.value.lossOf(sha256))
        if (!CardBook(ssd).withdraw(withdrawn.hashes)) throw IOException("Fiches des cartes illisibles")
    }

    /** Décompte ces contenus sur ce téléphone, sauf dans la file. */
    private fun forget(hashes: Set<String>) {
        withdrawn.add(hashes)
        operation?.let { current ->
            val lost = hashes - current.lost
            val safety = current.safety
            if (safety != null && lost.isNotEmpty()) {
                operation = current.copy(
                    safety = lost.fold(safety) { left, it -> left.withdrawn(sent = it in current.hashes, older = it in current.elsewhere) },
                    lost = current.lost + lost,
                )
            }
        }
        val before = deliveries
        val after = before.map { if (it.arrived.any(hashes::contains)) it.copy(arrived = it.arrived - hashes, noted = 0) else it }
        if (after != before) deliveries = after
    }

    /** Voir [noticeGone]. Faux si rien ne comptait encore là. */
    fun goneSeen(context: Context, driveId: String, sha256: String?, isFolder: Boolean = false): Boolean = synchronized(LOCK) {
        val before = withdrawn.hashes
        withdrawn.see(driveId, sha256, isFolder)
        // Fermée, la file dira plus tard ce qui est perdu : le contenu du fichier est gardé avec la note.
        val queue = QueueStore.getOrNull(context) ?: return true
        val lost = settleGone(queue)
        if (!lost && withdrawn.hashes == before && !hasUnknownLoss) return false
        correctCards(context)
        true
    }

    /** Contenus « déjà là » que leur dossier ne montre plus, sans que l'appli sache quel fichier demander à Drive. */
    fun contentsGone(context: Context, hashes: Set<String>, queue: UploadQueue) = synchronized(LOCK) {
        for (sha256 in hashes) {
            val loss = queue.state.value.lossUnder("", sha256)
            forget(loss.hashes)
            queue.lose(loss)
        }
        correctCards(context)
    }

    /** Voir [WithdrawnStore.absentFrom]. */
    fun absentFrom(folder: String, missing: Set<String>, shown: Set<String>, room: Int) = synchronized(LOCK) { withdrawn.absentFrom(folder, missing, shown, room) }

    fun absenceAnswered(id: String, alive: Boolean) = synchronized(LOCK) { withdrawn.answered(id, alive) }

    val hasAbsent: Boolean get() = withdrawn.absent.isNotEmpty()

    private fun correctCards(context: Context) {
        val ssd = CopyMemory(context).ssd ?: return
        try {
            CardBook(SsdStore(context, ssd)).withdraw(withdrawn.hashes)
        } catch (_: IOException) {
            // Refait à la prochaine lecture. D'ici là, une fiche lue par l'appli est déjà corrigée : [SsdStore.withdrawn].
        }
    }

    /**
     * Décompte ce qui était arrivé sous chaque élément qui a quitté Drive, puis l'oublie dans la file : voir
     * [QueueSnapshot.lossUnder]. Pas enregistré, l'élément reste noté et [hasUnknownLoss] le dit. Vrai si la file y connaissait
     * quelque chose.
     */
    private fun settleGone(queue: UploadQueue): Boolean {
        var any = false
        for (lost in withdrawn.seen) {
            val known = queue.state.value.isKnownFile(lost.driveId)
            var found = false
            forget(queue.state.value.receivedUnder(lost.driveId))
            // Plusieurs fois : un envoi a pu finir là entre la lecture de la file et son retrait. Ensuite, plus aucun ne le peut.
            do {
                val loss = queue.state.value.lossUnder(lost.driveId, lost.sha256)
                forget(loss.hashes)
                queue.lose(loss, lost.driveId)
                found = found || !loss.isEmpty
            } while (!loss.isEmpty)
            // Rien ne le relie à la file, et Google ne dit plus son contenu : c'est peut-être un fichier « déjà là ».
            if (!found && !lost.isFolder && lost.sha256 == null) {
                val loss = queue.state.value.unidentifiedLoss()
                forget(loss.hashes)
                queue.lose(loss)
                found = !loss.isEmpty
            }
            any = any || found
            // Un dossier perdu est peut-être au-dessus d'autres arrivées : ne pas l'oublier sans les avoir relues.
            val isFile = known || lost.sha256 != null
            withdrawn.settled(lost, reread = !isFile && queue.state.value.arrivalFolders().isNotEmpty())
            if (!isFile) confirmed.clear()
        }
        return any
    }

    val hasToReread: Boolean get() = withdrawn.toReread.isNotEmpty()

    /**
     * Relit les dossiers où d'autres fichiers sont arrivés : [isLost] demande à Drive, et lève une IOException s'il ne répond
     * pas. Ceux déjà relus ne sont pas redemandés après une coupure. Hors du verrou : Drive peut être lent.
     */
    fun reread(context: Context, isLost: (String) -> Boolean) {
        val queue = QueueStore.getOrNull(context) ?: return
        while (true) {
            val folder = synchronized(LOCK) {
                val next = (queue.state.value.arrivalFolders() - confirmed).firstOrNull()
                // Toute perte notée entre-temps a vidé [confirmed] : ce qui reste a été relu depuis la dernière.
                if (next == null) withdrawn.allReread()
                next
            } ?: return
            if (isLost(folder)) goneSeen(context, folder, null, isFolder = true) else synchronized(LOCK) { confirmed += folder }
        }
    }

    /**
     * Une perte dans Drive a été constatée, mais impossible de dire encore quelles cartes ont perdu une copie : la file ne
     * s'ouvre pas ou ne s'enregistre pas, ou Drive n'a pas répondu pour les autres dossiers ([hasToReread]) ou pour des fichiers absents ([hasAbsent]).
     */
    val hasUnknownLoss: Boolean get() = withdrawn.seen.isNotEmpty() || hasToReread || hasAbsent

    /**
     * SSD branché, s'il porte la fiche de toute carte que ce téléphone connaît pour ce contenu. Null sinon : ailleurs,
     * une fiche compterait encore la copie, et plus rien ne la corrigerait si l'appli était réinstallée.
     */
    fun holderOf(context: Context, sha256: String): SsdStore? {
        val ssd = CopyMemory(context).ssd?.let { SsdStore(context, it) }?.takeIf { it.isReachable() } ?: return null
        val cards = deliveries.filter { sha256 in it.hashes || sha256 in it.arrived }.map { it.cardId } +
            listOfNotNull(operation?.takeIf { sha256 in it.hashes || sha256 in it.elsewhere }?.cardId)
        // Illisibles : c'est le retrait qui le dira.
        val known = CardBook(ssd).load()?.mapTo(HashSet()) { it.id } ?: return ssd
        return ssd.takeIf { known.containsAll(cards) }
    }

    /**
     * L'envoi relit tout, et a trouvé sur le SSD des fichiers différents de ce qui avait été lu sur la carte. Ils ne
     * comptent plus comme sauvegardés : la carte est à garder, et l'original sera recopié à côté. Rien n'est effacé.
     */
    fun distrustChanged(ssd: SsdStore, queue: QueueSnapshot) = synchronized(LOCK) {
        val changed = queue.items.filter { it.status == ItemStatus.FAILED && it.problem == DriveUpload.NOT_THE_CARD_COPY_TEXT }
        if (changed.isEmpty()) return@synchronized
        try {
            val indexes = IndexStore(ssd)
            val index = indexes.peek()
            val now = isoInstant(System.currentTimeMillis())
            val kept = index.entries.filterNot { entry ->
                changed.any {
                    // Une copie plus récente que cet envoi a été relue depuis : elle est bonne.
                    entry.sha256 == it.upload.expectedSha256 && entry.path.substringAfterLast('/') == it.name &&
                        // Datée du futur, par une horloge fausse ce jour-là : rien ne dit qu'elle est plus récente.
                        (entry.importedAt <= isoInstant(it.upload.startedAtMs) || entry.importedAt > now)
                }
            }
            if (kept.size != index.entries.size) indexes.save(MediaIndex(kept))
        } catch (_: StorageException) {
            // SSD absent : l'échec reste dans la file, ce sera fait la prochaine fois.
        }
    }

    /**
     * Ce que Drive a confirmé depuis le lot créé à [sinceMs]. Les lots suivants comptent aussi : un fichier en attente
     * change de lot si son dossier est renvoyé à la main avant la fin.
     */
    private fun arrivedHashes(queue: QueueSnapshot, sinceMs: Long): Set<String> {
        val batches = queue.batches.filter { it.createdAtMs >= sinceMs }.mapTo(HashSet()) { it.id }
        return queue.items.filter { it.batchId in batches && it.status.isArrived }.mapNotNullTo(HashSet()) { it.upload.sha256 } - withdrawn.hashes
    }

    /**
     * Fin de l'envoi : complète la fiche de chaque carte envoyée, puis le bilan de la dernière, et retourne la
     * phrase finale, ou null si l'envoi ne vient pas de cette sauvegarde.
     */
    fun conclude(context: Context, queue: QueueSnapshot): String? {
        settle(context, queue)
        val message = synchronized(LOCK) { complete(queue) }
        if (message != null) BackupModel.refresh(context)
        return message
    }

    private fun complete(queue: QueueSnapshot): String? {
        val current = operation ?: return null
        // Bilan déjà donné : la file a servi à autre chose depuis.
        val safety = current.safety?.takeIf { it.toSend > 0 && it.sent < it.toSend } ?: return null
        val batchAtMs = current.batchAtMs ?: return null
        val batch = queue.batches.firstOrNull { it.createdAtMs == batchAtMs } ?: return null
        // Par contenu, et non par envoi : un même fichier envoyé deux fois ne remplace pas celui qui manque.
        val arrived = arrivedHashes(queue, batchAtMs)
        val sent = arrived.count { it in current.hashes }
        val later = queue.batches.filter { it.createdAtMs > batchAtMs }.mapTo(HashSet()) { it.id }
        val failed = queue.items.filter {
            val hash = it.upload.expectedSha256 ?: it.upload.sha256
            it.status == ItemStatus.FAILED && (it.batchId == batch.id || it.batchId in later && hash in current.hashes && hash !in arrived)
        }
        val result = safety.copy(sent = sent, sendFailed = failed.size)
        operation = current.copy(safety = result)
        return (listOf(result.message) + Flights.incomplete(failed.map { it.name }).map { "$it dans Drive." }).joinToString("\n")
    }

    private companion object {
        val LOCK = Any()

        /** Dossiers d'arrivée que Drive a dits en place depuis la dernière perte. Sous [LOCK]. */
        val confirmed = HashSet<String>()
        const val MAX_DELIVERIES = 30
    }
}
