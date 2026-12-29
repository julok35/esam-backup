package fr.julok.esamsauvegarde.backup

import android.content.Context
import androidx.core.content.edit
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.CardBook
import fr.julok.esamsauvegarde.core.backup.CardSafety
import fr.julok.esamsauvegarde.core.backup.CopyOrder
import fr.julok.esamsauvegarde.core.backup.isoInstant
import fr.julok.esamsauvegarde.core.card.CardAction
import fr.julok.esamsauvegarde.core.card.CardTransitionException
import fr.julok.esamsauvegarde.core.card.transitionCard
import fr.julok.esamsauvegarde.core.naming.withRecent
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.storage.StorageException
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
    /** Les fichiers des sauvegardes précédentes de cette carte ont déjà deux copies vérifiées. */
    val olderSafe: Boolean,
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
) {
    val awaitsBackup: Boolean get() = send && safety == null

    fun toJson(): String = JSONObject().apply {
        put("year", target.year).put("intervention", target.intervention).put("source", target.source)
        put("startedAt", startedAt).put("fingerprint", fingerprint).put("send", send).put("olderSafe", olderSafe)
        put("cardId", cardId).put("batchAtMs", batchAtMs).put("hashes", JSONArray(hashes))
        put("elsewhere", JSONArray(elsewhere))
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
                json.getString("startedAt"), json.getString("fingerprint"), json.getBoolean("send"), json.getBoolean("olderSafe"),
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
            )
        } catch (_: JSONException) {
            null
        }

        private fun JSONArray.toSet() = List(length(), ::getString).toSet()
    }
}

/** Copie commencée sur un SSD et pas encore terminée : seule celle-là peut être effacée après une coupure. */
internal data class Leftover(val volume: String, val path: List<String>, val name: String)

/** Stockage privé, écrit tout de suite : l'appli peut être tuée à tout moment. */
internal class BackupMemory(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("sauvegarde", Context.MODE_PRIVATE)

    var operation: Operation?
        get() = store.getString("operation", null)?.let(Operation::fromJson)
        set(value) = store.edit(commit = true) { putString("operation", value?.toJson()) }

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

    /**
     * Fin de l'envoi : complète le bilan de la carte et retourne la phrase finale, ou null si l'envoi
     * ne vient pas d'une sauvegarde.
     */
    fun conclude(context: Context, queue: QueueSnapshot): String? {
        try {
            WithdrawnStore(context).restore(queue.items.filter { it.status.isArrived }.mapNotNull { it.upload.sha256 })
        } catch (_: IOException) {
            // Ces copies resteront décomptées : le doute profite à la carte.
        }
        val current = operation ?: return null
        // Bilan déjà donné : la file a servi à autre chose depuis.
        val safety = current.safety?.takeIf { it.toSend > 0 && it.sent < it.toSend } ?: return null
        val batch = queue.batches.firstOrNull { it.createdAtMs == current.batchAtMs } ?: return null
        val items = queue.items.filter { it.batchId == batch.id }
        val sent = items.count { it.status.isArrived && it.upload.sha256 in current.hashes }
        val result = safety.copy(sent = sent, sendFailed = items.count { it.status == ItemStatus.FAILED })
        operation = current.copy(safety = result)
        if (result.copies == 2) markArchived(context, current.cardId)
        BackupModel.refresh(context)
        return result.message
    }

    /** Sans SSD branché, la fiche reste « une copie » : le doute profite à la carte. */
    private fun markArchived(context: Context, cardId: String?) {
        val ssd = CopyMemory(context).ssd ?: return
        try {
            val book = CardBook(SsdStore(context, ssd))
            val card = book.load()?.firstOrNull { it.id == cardId } ?: return
            book.save(transitionCard(card, CardAction.MarkArchived(isoInstant(System.currentTimeMillis()), confirmed = true)))
        } catch (_: StorageException) {
            return
        } catch (_: CardTransitionException) {
            return
        }
    }

    private companion object {
        val LOCK = Any()
    }
}
