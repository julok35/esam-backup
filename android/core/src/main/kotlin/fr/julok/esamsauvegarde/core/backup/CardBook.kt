package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardAction
import fr.julok.esamsauvegarde.core.card.CardFile
import fr.julok.esamsauvegarde.core.card.CardFingerprint
import fr.julok.esamsauvegarde.core.card.CardRecord
import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.card.ImportStats
import fr.julok.esamsauvegarde.core.card.ProvenFile
import fr.julok.esamsauvegarde.core.card.transitionCard
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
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

    /**
     * Null si les fiches existent mais ne se lisent pas : elles ne sont alors pas remplacées. Le second
     * exemplaire sert si une coupure a abîmé le premier.
     */
    fun load(): List<CardRecord>? = synchronized(LOCK) {
        // Sous verrou : pendant une écriture, les deux exemplaires lus l'un après l'autre pourraient sembler abîmés.
        val texts = texts()
        val cards = if (texts.isEmpty() || isFirstWriteCut()) emptyList() else if (texts.any(::isOtherVersion)) null else texts.firstNotNullOfOrNull(::parse)
        cards?.without(ssd.withdrawn)
    }

    /** Un exemplaire vide vient d'une première écriture coupée net : rien à garder, et le croire abîmé bloquerait toutes les fiches. */
    private fun texts() = listOf(FILE_NAME, COPY_NAME).mapNotNull(ssd::readSystem).filter { it.isNotBlank() }

    /**
     * Retire des fiches, dans les deux exemplaires, des contenus mis à la corbeille de Drive : leurs cartes
     * repassent à une seule copie. Faux si les fiches ne se lisent pas : elles peuvent alors encore compter ces copies.
     */
    fun withdraw(hashes: Set<String>): Boolean = synchronized(LOCK) {
        val texts = texts()
        if (hashes.isEmpty() || texts.isEmpty() || isFirstWriteCut()) return true
        if (texts.any(::isOtherVersion)) return false
        val copies = texts.map(::parse)
        val cards = copies.firstNotNullOfOrNull { it } ?: return false
        val after = cards.without(hashes).withoutOldPromises(hashes)
        // Un exemplaire resté ancien servirait si l'autre s'abîmait.
        if (after != cards || copies.any { it != null && it != after }) writeAll(after)
        true
    }

    private fun List<CardRecord>.without(hashes: Set<String>): List<CardRecord> =
        if (hashes.isEmpty()) this
        else map { card ->
            val lost = card.onDrive.orEmpty().any { it in hashes } || card.status != CardStatus.SAVED && card.contents.orEmpty().any { it in hashes }
            if (lost) card.copy(onDrive = card.onDrive?.let { it - hashes }, status = CardStatus.SAVED) else card
        }

    /**
     * Fiche d'une version plus ancienne, sans liste d'envois : « archivée » y vaut preuve pour tous ses fichiers.
     * Si l'un d'eux est retiré, ou si l'index ne permet pas de le savoir, ce mot ne prouve plus rien.
     */
    private fun List<CardRecord>.withoutOldPromises(hashes: Set<String>): List<CardRecord> {
        if (none { it.onDrive == null && it.status != CardStatus.SAVED }) return this
        val index = IndexStore(ssd).peek().entries
        val owners = index.filter { it.sha256 in hashes }.mapTo(HashSet()) { it.cardId }
        return map { card ->
            val old = card.onDrive == null && card.status != CardStatus.SAVED
            if (old && (card.id in owners || index.none { it.cardId == card.id })) card.copy(status = CardStatus.SAVED) else card
        }
    }

    /**
     * Toute première écriture coupée à moitié : le second exemplaire n'a jamais existé, et le premier n'est que le
     * début d'un texte de l'appli. Aucune fiche n'a pu se perdre, et la croire abîmée bloquerait toutes les cartes.
     */
    private fun isFirstWriteCut(): Boolean {
        if (ssd.readSystem(COPY_NAME) != null) return false
        val text = ssd.readSystem(FILE_NAME) ?: return false
        return parse(text) == null && (text.startsWith(BEGINNING) || BEGINNING.startsWith(text))
    }

    /** Fiches entières, écrites par une version plus récente : à ne pas remplacer par un ancien exemplaire. */
    private fun isOtherVersion(text: String) = try {
        (Json.parseToJsonElement(text) as? JsonObject)?.get("version")?.jsonPrimitive?.int.let { it != null && it != VERSION }
    } catch (_: IllegalArgumentException) {
        false
    }

    /** Vrai si les fiches existent mais ne se lisent pas : plus aucune carte ne peut être dite en deux copies. */
    fun isUnreadable(): Boolean = load() == null

    private fun parse(text: String): List<CardRecord>? = try {
        val root = Json.parseToJsonElement(text).jsonObject
        if (root["version"]?.jsonPrimitive?.int != VERSION) null
        else root.getValue("cards").jsonArray.map(::read)
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: NoSuchElementException) {
        null
    }

    /**
     * Ajoute la fiche, ou remplace celle du même identifiant. Une copie confirmée par Drive entre-temps, par un
     * envoi qui avance en même temps, est gardée.
     */
    fun save(card: CardRecord) = synchronized(LOCK) {
        val cards = load() ?: return@synchronized
        val confirmed = cards.firstOrNull { it.id == card.id }?.onDrive
        // Une copie retirée de Drive depuis la lecture de cette fiche ne doit pas revenir avec elle.
        val known = listOf(card).without(ssd.withdrawn).single()
        val merged = if (confirmed == null) known else known.copy(onDrive = confirmed + known.onDrive.orEmpty())
        // Un fichier déjà sur le SSD, mais jamais envoyé, a pu rejoindre la carte sans rien copier.
        val proven = merged.contents.let { it == null || merged.onDrive.orEmpty().containsAll(it) }
        write(cards, if (merged.status == CardStatus.SAVED || proven) merged else merged.copy(status = CardStatus.SAVED, statusChangedAt = merged.lastImportAt ?: merged.statusChangedAt))
    }

    /**
     * Ajoute à la fiche [cardId] des empreintes confirmées par Drive, et l'archive si tout y est. Faux si ce SSD
     * n'a pas cette fiche.
     */
    fun confirmOnDrive(cardId: String, hashes: Set<String>, at: String): Boolean = synchronized(LOCK) {
        val cards = load() ?: return false
        val before = cards.firstOrNull { it.id == cardId } ?: return false
        val card = before.copy(onDrive = before.onDrive.orEmpty() + (hashes - ssd.withdrawn))
        val contents = card.contents.orEmpty()
        val archive = card.status == CardStatus.SAVED && !card.pendingNewContent && contents.isNotEmpty() && card.onDrive.orEmpty().containsAll(contents)
        val after = if (archive) transitionCard(card, CardAction.MarkArchived(at, confirmed = true)) else card
        if (after != before) write(cards, after)
        true
    }

    private fun write(cards: List<CardRecord>, card: CardRecord) = writeAll(cards.filter { it.id != card.id } + card)

    private fun writeAll(cards: List<CardRecord>) {
        val text = buildJsonObject {
            put("version", VERSION)
            put("cards", buildJsonArray { cards.forEach { add(write(it)) } })
        }.toString()
        // L'exemplaire abîmé d'abord : à tout instant, l'un des deux au moins est entier.
        val firstIsGood = ssd.readSystem(FILE_NAME)?.let(::parse) != null
        val copyIsGood = ssd.readSystem(COPY_NAME)?.let(::parse) != null
        val order = if (firstIsGood && !copyIsGood) listOf(COPY_NAME, FILE_NAME) else listOf(FILE_NAME, COPY_NAME)
        for (name in order) ssd.writeSystem(name, text)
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
        card.contents?.let { putHashes("contents", it) }
        card.onDrive?.let { putHashes("onDrive", it) }
        if (card.proven.isNotEmpty()) {
            putJsonArray("proven") {
                card.proven.forEach {
                    add(buildJsonObject { put("path", it.relativePath); put("size", it.size); put("mtime", it.mtime); put("sha256", it.sha256) })
                }
            }
        }
    }

    private fun JsonObjectBuilder.putHashes(key: String, hashes: Set<String>) {
        putJsonArray(key) { hashes.forEach { add(JsonPrimitive(it)) } }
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
            contents = card.hashes("contents"),
            onDrive = card.hashes("onDrive"),
            proven = if ("proven" !in card) emptyList()
            else card.list("proven").map { ProvenFile(it.text("path"), it.number("size"), it.number("mtime"), it.text("sha256")) },
        )
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.number(key: String) = getValue(key).jsonPrimitive.long
    private fun JsonObject.optional(key: String) = get(key)?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    private fun JsonObject.hashes(key: String) = (get(key) as? JsonArray)?.mapTo(LinkedHashSet()) { it.jsonPrimitive.content }
    private fun JsonObject.list(key: String) = (getValue(key) as? JsonArray).orEmpty().map { it.jsonObject }

    private companion object {
        const val FILE_NAME = "cartes.json"
        const val COPY_NAME = "cartes.copie.json"
        const val VERSION = 1
        const val BEGINNING = "{\"version\":$VERSION,\"cards\":["

        /** La fin d'un envoi et la fin d'une copie peuvent écrire une fiche au même moment. */
        val LOCK = Any()

        /** Mêmes mots que l'appli web. */
        val STATUS = mapOf(CardStatus.SAVED to "sauvegardee", CardStatus.ARCHIVED to "archivee", CardStatus.FREE to "libre")
    }
}
