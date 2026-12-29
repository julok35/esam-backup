package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardFile
import fr.julok.esamsauvegarde.core.card.CardFingerprint
import fr.julok.esamsauvegarde.core.card.CardRecord
import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.card.ImportStats
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Fiches des cartes déjà vues, dans « _systeme » sur le SSD. Rien n'est jamais écrit sur les cartes. */
class CardBook(private val ssd: BackupStore) {

    /** Null si le fichier existe mais ne se lit pas : il n'est alors pas remplacé. */
    fun load(): List<CardRecord>? {
        val text = ssd.readSystem(FILE_NAME) ?: return emptyList()
        return try {
            val root = Json.parseToJsonElement(text).jsonObject
            if (root["version"]?.jsonPrimitive?.int != VERSION) null
            else root.getValue("cards").jsonArray.map(::read)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: NoSuchElementException) {
            null
        }
    }

    /** Ajoute la fiche, ou remplace celle du même identifiant. */
    fun save(card: CardRecord) {
        val cards = load() ?: return
        val root = buildJsonObject {
            put("version", VERSION)
            put("cards", buildJsonArray { (cards.filter { it.id != card.id } + card).forEach { add(write(it)) } })
        }
        ssd.writeSystem(FILE_NAME, root.toString())
    }

    private fun write(card: CardRecord) = buildJsonObject {
        put("id", card.id)
        putJsonObject("fingerprint") {
            put("id", card.fingerprint.id)
            put("volumeName", card.fingerprint.volumeName)
            putJsonArray("oldestFiles") {
                card.fingerprint.oldestFiles.forEach {
                    add(buildJsonObject { put("name", it.name); put("size", it.size); put("mtime", it.mtime) })
                }
            }
        }
        putIfKnown("label", card.label)
        put("status", STATUS.getValue(card.status))
        put("statusChangedAt", card.statusChangedAt)
        put("pendingNewContent", card.pendingNewContent)
        putIfKnown("lastImportAt", card.lastImportAt)
        putIfKnown("archivedConfirmedAt", card.archivedConfirmedAt)
        putJsonArray("history") {
            card.history.forEach {
                add(
                    buildJsonObject {
                        put("at", it.at)
                        put("files", it.files)
                        put("bytes", it.bytes)
                        put("durationMs", it.durationMs)
                        put("readErrors", it.readErrors)
                    },
                )
            }
        }
    }

    private fun JsonObjectBuilder.putIfKnown(key: String, value: String?) {
        if (value != null) put(key, value)
    }

    private fun read(element: JsonElement): CardRecord {
        val card = element.jsonObject
        val fingerprint = card.getValue("fingerprint").jsonObject
        return CardRecord(
            id = card.text("id"),
            fingerprint = CardFingerprint(
                fingerprint.text("id"), fingerprint.text("volumeName"),
                fingerprint.list("oldestFiles").map { CardFile(it.text("name"), it.number("size"), it.number("mtime")) },
            ),
            label = card.optional("label"),
            status = STATUS.entries.first { it.value == card.text("status") }.key,
            statusChangedAt = card.text("statusChangedAt"),
            pendingNewContent = card.getValue("pendingNewContent").jsonPrimitive.boolean,
            lastImportAt = card.optional("lastImportAt"),
            archivedConfirmedAt = card.optional("archivedConfirmedAt"),
            history = card.list("history").map {
                ImportStats(it.text("at"), it.number("files").toInt(), it.number("bytes"), it.number("durationMs"), it.number("readErrors").toInt())
            },
        )
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.number(key: String) = getValue(key).jsonPrimitive.long
    private fun JsonObject.optional(key: String) = get(key)?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    private fun JsonObject.list(key: String) = (getValue(key) as? JsonArray).orEmpty().map { it.jsonObject }

    private companion object {
        const val FILE_NAME = "cartes.json"
        const val VERSION = 1

        /** Mêmes mots que l'appli web. */
        val STATUS = mapOf(CardStatus.SAVED to "sauvegardee", CardStatus.ARCHIVED to "archivee", CardStatus.FREE to "libre")
    }
}
