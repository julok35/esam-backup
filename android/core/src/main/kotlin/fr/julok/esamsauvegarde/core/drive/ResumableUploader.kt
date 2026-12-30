package fr.julok.esamsauvegarde.core.drive

import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.ProgressListener
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.ReadableFile
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

data class UploadConfig(
    val backoffBaseMs: Long = 1_000,
    val backoffMaxMs: Long = 60_000,
    /** Sans aucun octet confirmé pendant ce temps, l'envoi s'arrête et pourra être repris. */
    val maxStallMs: Long = 60 * 60_000L,
    /** Temps laissé à Drive pour calculer l'empreinte du fichier reçu. */
    val checksumWaitMs: Long = 5 * 60_000L,
    val checksumPollMs: Long = 5_000,
    /** Recherches d'un fichier déjà terminé quand la session est perdue : la liste de Drive a du retard. */
    val searchAttempts: Int = 3,
    val searchPauseMs: Long = 5_000,
    val maxLostSessions: Int = 3,
    /** Drive peut mettre du temps à répondre après le dernier octet d'un gros fichier. */
    val finalAnswerTimeoutMs: Long = 5 * 60_000L,
    val bufferSize: Int = 1 shl 20,
)

/** Fichier du SSD à envoyer. */
interface UploadSource : ReadableFile {
    /** Date de modification actuelle, ou null si le SSD ne la donne pas. */
    fun lastModified(): Long?
}

/** Le fichier n'est plus celui dont l'empreinte a été calculée. */
internal class SourceChangedException : IOException("Fichier modifié")

/** Trop longtemps sans avancer. */
internal class StalledException(cause: Throwable) : IOException("Aucun progrès", cause)

/** L'état n'a pas pu être enregistré : continuer empêcherait une reprise sûre. */
internal class StateNotSavedException(cause: Throwable) : IOException("État non enregistré", cause)

/** Tout ce que partagent les étapes d'un envoi. */
internal class UploadContext(
    val source: UploadSource,
    val store: UploadStateStore,
    val tokens: AccessTokens,
    val client: DriveClient,
    val http: () -> OkHttpClient,
    val baseUrl: HttpUrl,
    val control: UploadControl,
    val progress: ProgressListener,
    val journal: Journal,
    val say: (String) -> Unit,
    val config: UploadConfig,
    val onRefusal: (DriveException) -> Unit = {},
    val onAbandoned: (UploadState) -> Unit = {},
) {
    fun save(state: UploadState): UploadState {
        try {
            store.save(state)
        } catch (e: IOException) {
            throw StateNotSavedException(e)
        }
        return state
    }

    /**
     * Seul moyen de lâcher un envoi commencé pour [next]. Drive a pu tout en recevoir, avec des octets faux et le vrai
     * nom : quelqu'un doit le savoir avant que ce fichier l'oublie.
     */
    fun abandon(old: UploadState, next: UploadState): UploadState {
        if (old.sessionUri != null || old.fileId != null) {
            try {
                onAbandoned(old)
            } catch (e: IOException) {
                throw StateNotSavedException(e)
            }
        }
        return save(next)
    }

    /** Lecture du SSD : toute erreur devient une [StorageException], jamais une panne de réseau. */
    fun <T> reading(action: () -> T): T = try {
        action()
    } catch (e: StorageException) {
        throw e
    } catch (e: IOException) {
        throw StorageException(StorageSide.SOURCE, StorageProblem.IO_ERROR, "Lecture du SSD impossible", e)
    }
}

/** Délais croissants avec aléa, remis à zéro dès que des octets avancent. */
internal class Backoff(private val context: UploadContext) {
    private var attempts = 0

    /**
     * Premier refus depuis le dernier progrès. Le temps passé à envoyer ne compte pas : une requête d'une
     * demi-heure coupée à la fin a droit aux mêmes essais qu'une autre.
     */
    private var firstFailure = 0L

    fun reset() {
        attempts = 0
    }

    fun pause(cause: IOException) {
        val config = context.config
        if (cause is DriveException) context.onRefusal(cause)
        if (attempts == 0) firstFailure = System.nanoTime()
        else if (elapsedMs() >= config.maxStallMs) throw StalledException(cause)
        val ceiling = (config.backoffBaseMs shl attempts.coerceAtMost(20)).coerceAtMost(config.backoffMaxMs)
        attempts++
        val delay = (ceiling * Random.nextDouble(0.5, 1.0)).toLong()
        val asked = (cause as? DriveException)?.retryAfterMs?.coerceAtMost(MAX_RETRY_AFTER_MS) ?: 0
        context.control.pause(maxOf(delay, asked))
    }

    private fun elapsedMs() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - firstFailure)

    private companion object {
        const val MAX_RETRY_AFTER_MS = 10 * 60_000L
    }
}

/**
 * Envoi avec reprise, selon https://developers.google.com/workspace/drive/api/guides/manage-uploads
 * Le fichier part en une seule requête en flux. Après toute interruption, on demande d'abord à
 * Drive où il en est : lui seul sait quels octets il a gardés.
 */
internal class ResumableUploader(private val context: UploadContext) {
    private sealed interface Answer {
        data class Finished(val fileId: String?) : Answer
        data class Confirmed(val bytes: Long) : Answer
        data object SessionLost : Answer
    }

    private val config = context.config
    private val control = context.control
    private val backoff = Backoff(context)
    private var bestConfirmed = 0L
    private var lostSessions = 0
    private var refusedTokens = 0
    private var stuckAtEnd = 0
    private var lastToken: String? = null

    /**
     * Toujours égal à l'état enregistré, même si une étape échoue juste après : sinon une coupure
     * pendant le premier envoi ouvrirait une seconde session.
     */
    private lateinit var state: UploadState
    private val total: Long get() = checkNotNull(state.size)

    /** Retourne l'état avec l'identifiant du fichier créé dans Drive. */
    fun send(initial: UploadState): UploadState {
        state = initial
        bestConfirmed = initial.confirmedBytes
        if (initial.sessionUri != null) {
            context.journal.log("upload_resumed", mapOf("confirmed_bytes" to initial.confirmedBytes))
        }
        while (state.fileId == null) {
            control.throwIfCancelled()
            control.consumeRestart()
            try {
                step()
            } catch (e: IOException) {
                recover(e)
            }
        }
        return state
    }

    private fun save(changed: UploadState) {
        state = context.save(changed)
    }

    private fun step() {
        val known = state.sessionUri?.toHttpUrlOrNull()?.takeIf { it.hasSameOrigin(context.baseUrl) }
        val session: HttpUrl
        if (known == null) {
            session = openSession()
        } else {
            session = known
            val answer = askPosition(session)
            handle(answer)
            if (answer !is Answer.Confirmed) return
        }
        val offset = state.confirmedBytes
        if (offset == total && total > 0) {
            // Tout est reçu mais Drive n'a pas terminé : attendre, sans rien renvoyer.
            if (++stuckAtEnd < MAX_STUCK_AT_END) throw notFinished()
            handle(Answer.SessionLost)
            return
        }
        val answer = putFile(session, offset)
        handle(answer)
        if (answer is Answer.Confirmed && answer.bytes <= offset) throw notFinished()
    }

    private fun notFinished() = DriveException(
        DriveErrorKind.TEMPORARY, "incomplete", "Drive n'a pas encore tout reçu.",
    )

    private fun handle(answer: Answer) = when (answer) {
        is Answer.Confirmed -> confirm(answer.bytes)
        is Answer.SessionLost -> replaceSession()
        is Answer.Finished -> finish(answer.fileId ?: findFinished() ?: throw unreadable())
    }

    private fun finish(fileId: String) {
        context.journal.log("upload_finished", mapOf("bytes" to total))
        save(state.copy(fileId = fileId, sessionUri = null, confirmedBytes = total))
    }

    private fun confirm(bytes: Long) {
        context.journal.log("bytes_confirmed", mapOf("confirmed_bytes" to bytes))
        if (bytes > bestConfirmed) {
            bestConfirmed = bytes
            refusedTokens = 0
            backoff.reset()
        }
        context.progress.onProgress(Phase.UPLOAD, bytes, total)
        save(state.copy(confirmedBytes = bytes))
    }

    /** Session expirée ou inconnue : peut-être parce que l'envoi était en fait terminé. */
    private fun replaceSession() {
        context.journal.log("session_lost", mapOf("confirmed_bytes" to state.confirmedBytes))
        val finished = try {
            findFinished()
        } catch (e: DriveException) {
            // Le dossier lui-même n'existe plus.
            if (e.httpCode != 404) throw e
            null
        }
        finished?.let { return finish(it) }
        if (context.client.folderState(state.parentId).losesCopies) {
            // Rouvrir ici enverrait tout dans la corbeille : l'arrivée doit être choisie de nouveau.
            context.abandon(state, state.redirected())
            throw DriveUpload.gone()
        }
        if (++lostSessions > config.maxLostSessions) {
            throw DriveException(
                DriveErrorKind.ACTION_REQUIRED, "sessionLost",
                "Drive a refusé plusieurs fois de poursuivre cet envoi. Réessayez plus tard.",
            )
        }
        bestConfirmed = 0
        stuckAtEnd = 0
        context.say("Drive ne connaît plus cet envoi. Ce fichier est repris au début.")
        // Introuvable à l'instant ne veut pas dire jamais créé : l'ancien envoi garde sa propre marque.
        context.abandon(state, state.redirected()).also { state = it }
    }

    private fun findFinished(): String? {
        repeat(config.searchAttempts) { attempt ->
            if (attempt > 0) control.pause(config.searchPauseMs)
            context.client.findUploaded(state.attemptId, state.parentId)?.let { return it.id }
        }
        return null
    }

    /** Attend avant un nouvel essai si l'erreur en vaut la peine. Sinon, la relance vers l'appelant. */
    private fun recover(error: IOException) {
        control.throwIfCancelled()
        when (error) {
            is StorageException, is SourceChangedException, is StateNotSavedException,
            is StalledException, is UploadCancelledException,
            -> throw error
            is DriveException -> {
                context.journal.log(
                    "drive_error",
                    mapOf("kind" to error.kind.name, "reason" to error.reason, "code" to error.httpCode),
                )
                when (error.kind) {
                    DriveErrorKind.AUTHORIZATION_REQUIRED -> throw error
                    DriveErrorKind.TOKEN_EXPIRED -> return renewToken(error)
                    DriveErrorKind.ACTION_REQUIRED -> return retryInNewSession(error)
                    DriveErrorKind.TEMPORARY -> context.say("${error.userMessage} Nouvel essai automatique.")
                }
            }
            else -> {
                context.journal.log("network_error", mapOf("type" to error.javaClass.simpleName))
                if (control.consumeRestart()) return
                context.say("Réseau coupé. L'envoi reprendra tout seul.")
            }
        }
        context.progress.onProgress(Phase.WAITING, state.confirmedBytes, total)
        backoff.pause(error)
    }

    /** Google : un 4xx sans autre explication pendant l'envoi demande d'ouvrir une nouvelle session. */
    private fun retryInNewSession(error: DriveException) {
        val worthTrying = error.isUnknown && error.httpCode != null && error.httpCode != 403 && state.sessionUri != null
        if (!worthTrying || lostSessions >= config.maxLostSessions) throw error
        try {
            replaceSession()
        } catch (e: IOException) {
            if (e is DriveException && e.kind == DriveErrorKind.ACTION_REQUIRED) throw e
            recover(e)
        }
    }

    private fun renewToken(error: DriveException) {
        if (++refusedTokens > MAX_REFUSED_TOKENS) {
            throw DriveException(
                DriveErrorKind.AUTHORIZATION_REQUIRED, error.reason, error.userMessage, error.httpCode, cause = error,
            )
        }
        lastToken?.let(context.tokens::invalidate)
        if (refusedTokens > 1) backoff.pause(error)
    }

    private fun openSession(): HttpUrl {
        val metadata = buildJsonObject {
            put("name", state.name)
            put("mimeType", state.mimeType)
            put("parents", buildJsonArray { add(JsonPrimitive(state.parentId)) })
            put("appProperties", buildJsonObject { put(DriveClient.ATTEMPT_KEY, state.attemptId) })
        }
        val url = context.baseUrl.newBuilder().addPathSegments("upload/drive/v3/files")
            .addQueryParameter("uploadType", "resumable")
            .addQueryParameter("supportsAllDrives", "true")
            .addQueryParameter("fields", "id")
            .build()
        val location = call(
            Request.Builder().url(url)
                .header("X-Upload-Content-Type", state.mimeType)
                .header("X-Upload-Content-Length", total.toString())
                .post(metadata.toString().toRequestBody(DriveClient.JSON)),
        ) { response ->
            val body = response.readText()
            if (!response.isSuccessful) throw response.toDriveException(body)
            response.header("Location") ?: throw unreadable()
        }
        val session = location.toHttpUrlOrNull()?.takeIf { it.hasSameOrigin(context.baseUrl) }
            ?: throw DriveException(
                DriveErrorKind.ACTION_REQUIRED, "unexpectedHost",
                "Google a répondu avec une adresse d'envoi inattendue. L'envoi est arrêté par prudence.",
            )
        context.journal.log("session_opened", mapOf("bytes" to total))
        // Enregistrée avant le premier octet : l'appli peut être tuée à tout moment.
        save(state.copy(sessionUri = location, confirmedBytes = 0))
        return session
    }

    private fun askPosition(session: HttpUrl): Answer = call(
        Request.Builder().url(session).header("Content-Range", "bytes */$total").put(ByteArray(0).toRequestBody()),
    ) { readAnswer(it) }

    private fun putFile(session: HttpUrl, offset: Long): Answer =
        context.reading { context.source.open() }.use { channel ->
            if (channel.size != total) throw SourceChangedException()
            if (offset > 0) context.reading { channel.seek(offset) }
            val body = FileBody(channel, offset, total, state.minDurationMs, state.mimeType.toMediaTypeOrNull())
            val request = Request.Builder().url(session).put(body)
            if (total > 0) request.header("Content-Range", "bytes $offset-${total - 1}/$total")
            context.say("Envoi en cours")
            val answer = try {
                call(request, config.finalAnswerTimeoutMs) { readAnswer(it) }
            } catch (e: IOException) {
                // Une erreur de lecture du SSD ne doit jamais passer pour une coupure du réseau.
                throw body.failure ?: e
            }
            body.failure?.let { throw it }
            answer
        }

    private fun readAnswer(response: Response): Answer {
        val body = response.readText()
        return when (response.code) {
            200, 201 -> Answer.Finished(parseObject(body)?.text("id"))
            308 -> Answer.Confirmed(readConfirmed(response.header("Range")))
            404, 410 -> Answer.SessionLost
            else -> throw response.toDriveException(body)
        }
    }

    /** « bytes=0-41 » : 42 octets reçus. Sans en-tête : aucun. */
    private fun readConfirmed(range: String?): Long {
        if (range == null) return 0
        val last = RANGE.matchEntire(range.trim())?.groupValues?.get(1)?.toLongOrNull() ?: throw unreadable()
        if (last >= total) throw unreadable()
        return last + 1
    }

    private fun <T> call(request: Request.Builder, readTimeoutMs: Long? = null, read: (Response) -> T): T {
        val token = context.tokens.current()
        lastToken = token
        val ready = request.authorize(token, context.baseUrl)
        return control.execute({
            val http = context.http()
            val patient = readTimeoutMs?.let { http.newBuilder().readTimeout(it, TimeUnit.MILLISECONDS).build() }
            (patient ?: http).newCall(ready)
        }, read)
    }

    /** Lit le SSD au fur et à mesure de l'envoi. Ne peut servir qu'une fois. */
    private inner class FileBody(
        private val channel: ReadChannel,
        private val offset: Long,
        private val total: Long,
        minDurationMs: Long,
        private val type: MediaType?,
    ) : RequestBody() {
        private val bytesPerSecond =
            if (minDurationMs > 0) (total * 1_000 / minDurationMs).coerceAtLeast(1) else null

        /** Cause de l'arrêt venue du SSD, et non du réseau. */
        var failure: IOException? = null
            private set

        override fun contentType(): MediaType? = type
        override fun contentLength() = total - offset
        override fun isOneShot() = true

        override fun writeTo(sink: BufferedSink) {
            val chunk = bytesPerSecond?.coerceIn(MIN_SLOW_CHUNK, config.bufferSize.toLong())?.toInt()
                ?: config.bufferSize
            val buffer = ByteBuffer.allocateDirect(chunk)
            val started = System.nanoTime()
            var position = offset
            while (position < total) {
                control.throwIfCancelled()
                buffer.clear().limit(minOf(chunk.toLong(), total - position).toInt())
                val read = readSource(buffer)
                buffer.flip()
                sink.write(buffer)
                sink.flush()
                position += read
                context.progress.onProgress(Phase.UPLOAD, position, total)
                if (position < total) slowDown(position - offset, started)
            }
            // Fichier agrandi pendant l'envoi : l'empreinte calculée avant ne vaut plus rien.
            if (sourceSize() != total) throw SourceChangedException().also { failure = it }
        }

        private fun readSource(buffer: ByteBuffer): Int {
            try {
                val read = context.reading { channel.read(buffer) }
                if (read <= 0) throw SourceChangedException()
                return read
            } catch (e: IOException) {
                failure = e
                throw e
            }
        }

        private fun sourceSize(): Long = try {
            context.reading { channel.size }
        } catch (e: IOException) {
            failure = e
            throw e
        }

        private fun slowDown(sent: Long, started: Long) {
            val rate = bytesPerSecond ?: return
            val dueMs = sent * 1_000 / rate
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            if (dueMs > elapsedMs) control.pause(dueMs - elapsedMs)
        }
    }

    private companion object {
        val RANGE = Regex("(?:bytes=)?0-(\\d{1,18})")
        const val MAX_REFUSED_TOKENS = 3
        const val MAX_STUCK_AT_END = 30
        const val MIN_SLOW_CHUNK = 16L * 1024
    }
}
