package fr.julok.esamsauvegarde.core.journal

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Journal en JSON Lines : une ligne complète par événement, ajoutée à la fin de [file].
 *
 * Chaque ligne part aussitôt vers le système : elle survit à la fermeture brutale de l'appli. Le
 * stockage est forcé toutes les [syncIntervalMs], pour une coupure du téléphone lui-même.
 * L'écriture se fait sur un fil à part, et aucune erreur ne remonte à l'appelant : un journal
 * impossible à écrire ne doit pas arrêter une sauvegarde.
 */
class JournalWriter(
    private val file: File,
    private val elapsedMs: () -> Long,
    private val now: () -> OffsetDateTime = OffsetDateTime::now,
    private val syncIntervalMs: Long = 30_000,
    private val open: (File) -> OutputStream = { FileOutputStream(it, true) },
) : Journal, Closeable {
    private val lost = AtomicLong()
    private val worker = ThreadPoolExecutor(
        1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue(MAX_WAITING),
        { task -> Thread(task, "journal").apply { isDaemon = true } },
        { _, _ -> lost.incrementAndGet() },
    )

    // Utilisés par le fil d'écriture seulement.
    private var output: OutputStream? = null
    private var atLineStart = true
    private var lastSync = System.nanoTime()

    override fun log(event: String, data: Map<String, Any?>) {
        try {
            val line = encode(event, data)
            worker.execute { write(line) }
        } catch (_: Exception) {
            lost.incrementAndGet()
        }
    }

    /** Attend brièvement les dernières lignes. Les appels suivants à [log] sont ignorés. */
    override fun close() {
        try {
            worker.execute {
                sync()
                runCatching { output?.close() }
                output = null
            }
            worker.shutdown()
            worker.awaitTermination(2, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun encode(event: String, data: Map<String, Any?>): String = JsonObject(
        linkedMapOf(
            "t" to JsonPrimitive(TIME.format(now())),
            "ms" to JsonPrimitive(elapsedMs()),
            "event" to JsonPrimitive(Redactor.text(event)),
            "data" to toJson(data),
        ),
    ).toString()

    private fun toJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(value)
        is Double -> if (value.isFinite()) JsonPrimitive(value) else JsonNull
        is Float -> if (value.isFinite()) JsonPrimitive(value) else JsonNull
        is Number -> JsonPrimitive(value)
        is Map<*, *> -> JsonObject(
            value.entries.associate { (key, item) ->
                val name = key.toString()
                val hide = item != null && item !is Number && item !is Boolean && Redactor.isSecretKey(name)
                Redactor.text(name) to if (hide) JsonPrimitive("[masqué]") else toJson(item)
            },
        )
        is Iterable<*> -> JsonArray(value.map(::toJson))
        else -> JsonPrimitive(Redactor.text(value.toString()))
    }

    private fun write(line: String) {
        try {
            val target = output ?: openAtEnd().also { output = it }
            val missing = lost.get()
            val text = buildString {
                // Une ligne coupée par un arrêt ou une erreur ne doit pas abîmer la suivante.
                if (!atLineStart) append('\n')
                if (missing > 0) append(encode("journal_lines_lost", mapOf("count" to missing))).append('\n')
                append(line).append('\n')
            }
            atLineStart = false
            target.write(text.toByteArray())
            target.flush()
            atLineStart = true
            lost.addAndGet(-missing)
        } catch (_: Exception) {
            lost.incrementAndGet()
        }
        if (System.nanoTime() - lastSync >= syncIntervalMs * 1_000_000) sync()
    }

    private fun openAtEnd(): OutputStream {
        file.parentFile?.mkdirs()
        if (file.length() > 0) {
            RandomAccessFile(file, "r").use {
                it.seek(it.length() - 1)
                atLineStart = it.read() == '\n'.code
            }
        }
        return open(file)
    }

    private fun sync() {
        lastSync = System.nanoTime()
        try {
            (output as? FileOutputStream)?.fd?.sync()
        } catch (_: IOException) {
            // Rien à faire de plus : les lignes déjà écrites restent lisibles.
        }
    }

    private companion object {
        const val MAX_WAITING = 10_000
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSxxx")
    }
}
