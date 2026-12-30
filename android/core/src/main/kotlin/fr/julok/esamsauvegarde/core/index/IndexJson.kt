package fr.julok.esamsauvegarde.core.index

import fr.julok.esamsauvegarde.core.naming.appendJsonString
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Lecture et écriture de l'index, au format version 1 de l'appli web. Le texte produit est
 * identique au sien, octet pour octet : l'ordre des champs compte.
 */

/** JSON avec une entrée par ligne, lisible et comparable d'une version à l'autre. */
fun serializeIndex(index: MediaIndex): String = buildString {
    append("{\"version\": ").append(INDEX_VERSION).append(", \"entries\": [\n")
    index.entries.forEachIndexed { i, entry ->
        append(if (i == 0) "  " else ",\n  ")
        appendEntry(entry)
    }
    if (index.entries.isNotEmpty()) append('\n')
    append("]}\n")
}

private fun StringBuilder.appendEntry(entry: IndexEntry) {
    append("{\"sha256\":").appendJsonString(entry.sha256)
    append(",\"size\":").append(entry.size)
    append(",\"name\":").appendJsonString(entry.name)
    append(",\"mtime\":").append(entry.mtime)
    append(",\"path\":").appendJsonString(entry.path)
    append(",\"source\":").appendJsonString(entry.source)
    append(",\"intervention\":").appendJsonString(entry.intervention)
    append(",\"importedAt\":").appendJsonString(entry.importedAt)
    entry.cardId?.let { append(",\"cardId\":").appendJsonString(it) }
    entry.parts?.let { append(",\"parts\":").append(it) }
    // Inconnu de l'appli web, qui l'ignore.
    entry.cardPath?.let { append(",\"cardPath\":").appendJsonString(it) }
    append('}')
}

/** Lit un index enregistré. Lève [IndexException] s'il est abîmé, même en partie. */
fun parseIndex(text: String): MediaIndex {
    val json = text.removePrefix("\uFEFF")
    if (!isStrictJson(json)) throw damaged("JSON illisible (fichier tronqué ?)")
    val root = try {
        Json.parseToJsonElement(json)
    } catch (e: IllegalArgumentException) {
        throw damaged("JSON illisible (fichier tronqué ?)", e)
    }
    if (root !is JsonObject) throw damaged("pas un objet")
    if (root["version"].number() != INDEX_VERSION.toDouble()) throw damaged("version inconnue : ${root["version"]}")
    val entries = root["entries"] as? JsonArray ?: throw damaged("liste des entrées absente")
    return MediaIndex(
        entries.mapIndexed { i, element ->
            try {
                readEntry(element)
            } catch (e: BadEntryException) {
                throw damaged("entrée ${i + 1} : ${e.message}", e)
            }
        },
    )
}

private fun damaged(detail: String, cause: Throwable? = null) = IndexException(IndexProblem.INVALID_INDEX, detail, cause)

private class BadEntryException(reason: String) : Exception(reason)

private fun readEntry(element: JsonElement): IndexEntry {
    val fields = element as? JsonObject ?: throw BadEntryException("pas un objet")
    val entry = IndexEntry(
        sha256 = fields.string("sha256", "empreinte invalide").lowercase(Locale.ROOT),
        size = fields.integer("size", "taille invalide"),
        name = fields.string("name", "nom manquant"),
        mtime = fields["mtime"].number()?.let { floor(it).toLong() } ?: throw BadEntryException("date de modification invalide"),
        path = fields.string("path", "emplacement manquant"),
        source = fields.string("source", "source manquante"),
        intervention = fields.string("intervention", "intervention manquante"),
        importedAt = fields.string("importedAt", "date d'import invalide"),
        cardId = if ("cardId" in fields) fields.string("cardId", "carte invalide") else null,
        parts = if ("parts" in fields) fields.parts() else null,
        cardPath = if ("cardPath" in fields) fields.string("cardPath", "chemin sur la carte invalide") else null,
    )
    entryProblem(entry)?.let { throw BadEntryException(it) }
    return entry
}

private fun JsonObject.string(key: String, problem: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw BadEntryException(problem)

/** Entier exact, y compris écrit « 1e3 » ou « 1000.0 » comme en JavaScript. */
private fun JsonObject.integer(key: String, problem: String): Long =
    this[key].number()?.takeIf { it == floor(it) && abs(it) <= MAX_SAFE_INTEGER }?.toLong() ?: throw BadEntryException(problem)

private fun JsonObject.parts(): Int {
    val problem = "nombre de morceaux invalide"
    return integer("parts", problem).takeIf { it in 1..Int.MAX_VALUE }?.toInt() ?: throw BadEntryException(problem)
}

/** Nombre fini, ou null pour tout autre type. `true`, `false` et `null` ne sont pas des nombres. */
private fun JsonElement?.number(): Double? =
    (this as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }

private val LITERAL = Regex("true|false|null|-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

/**
 * Refuse ce que kotlinx.serialization laisse passer et que `JSON.parse` refuse : mots sans
 * guillemets, et octets nuls dans un texte, fréquents dans un fichier coupé par un débranchement.
 */
private fun isStrictJson(text: String): Boolean {
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '"') {
            i++
            while (i < text.length && text[i] != '"') {
                if (text[i] < ' ') return false
                i += if (text[i] == '\\') 2 else 1
            }
            i++
        } else if (c in STRUCTURE) {
            i++
        } else {
            val start = i
            while (i < text.length && text[i] != '"' && text[i] !in STRUCTURE) i++
            if (!LITERAL.matches(text.substring(start, i))) return false
        }
    }
    return true
}

private const val STRUCTURE = "{}[],: \t\r\n"
