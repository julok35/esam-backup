package fr.julok.esamsauvegarde.core.drive

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Collections
import javax.net.ServerSocketFactory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.HttpUrl
import okio.Buffer

/** Imitation de Drive, qui garde réellement les octets reçus pour comparer le contenu final. */
class FakeDrive(prompt: Boolean = false) : AutoCloseable {
    class StoredFile(
        val id: String, @Volatile var name: String, @Volatile var parent: String, val attempt: String?, val content: ByteArray,
        /** Dossier noté par l'appli au premier déplacement. */
        @Volatile var origin: String? = null, @Volatile var trashed: Boolean = false,
    ) {
        val properties get() = listOfNotNull(attempt?.let { "\"esamEssai\":\"$it\"" }, origin?.let { "\"esamOrigine\":\"$it\"" }).joinToString(",")
    }

    class Session(val name: String, val parent: String, val attempt: String, val total: Long) {
        val received = Buffer()
        var finishedId: String? = null
        var expired = false
    }

    class Folder(val id: String, val name: String, val parent: String, @Volatile var trashed: Boolean = false) {
        /** Faux : le compte n'a plus le droit d'y ajouter des fichiers. */
        @Volatile var open = true
    }

    data class Seen(val method: String, val url: HttpUrl, val token: String?, val contentRange: String?, val bodySize: Long)

    private val server = MockWebServer()
    private var nextId = 0

    val requests: MutableList<Seen> = Collections.synchronizedList(mutableListOf())
    val files = Collections.synchronizedMap(linkedMapOf<String, StoredFile>())
    val folders = Collections.synchronizedMap(linkedMapOf<String, Folder>())

    /** Nombre maximal d'éléments par page de liste. */
    var pageSize = 1000

    /** Crée le dossier, mais ne répond pas. */
    @Volatile var losesFolderAnswers = 0

    val sessions = Collections.synchronizedMap(linkedMapOf<String, Session>())

    @Volatile var validToken = "jeton-1"

    /** Réponses imposées au prochain envoi d'octets, dans l'ordre. Null : traitement normal. */
    val onData = ArrayDeque<(Session, ByteArray) -> MockResponse?>()

    /** Réponses imposées à la prochaine question d'état. */
    val onQuestion = ArrayDeque<(Session) -> MockResponse?>()
    val onOpen = ArrayDeque<() -> MockResponse>()

    /** Dossiers supprimés pour de bon, ou dont l'accès est perdu. */
    val lost: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** Coupe la connexion au milieu du corps des prochaines requêtes d'envoi. */
    @Volatile var cutsInsideBody = 0

    /** Transforme la fiche renvoyée par files.get. */
    var describe: (StoredFile) -> String = { file ->
        """{"id":"${file.id}","name":"${file.name}","mimeType":"video/mp4","driveId":"drive-1","parents":["${file.parent}"],"trashed":${file.trashed || isTrashed(file.parent)},"appProperties":{${file.properties}},
           "size":"${file.content.size}","sha256Checksum":"${sha256(file.content)}"}"""
    }
    var incompleteSearch = false
    var getFailure: (() -> MockResponse)? = null

    /** Fichiers bien enregistrés, mais que la liste ne montre pas encore. */
    val notListedYet: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    var renameFailure: (() -> MockResponse)? = null

    val url: HttpUrl get() = server.url("/")

    init {
        if (prompt) server.serverSocketFactory = PromptSockets
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = synchronized(this@FakeDrive) { answer(request) }

            override fun peek(): MockResponse =
                if (cutsInsideBody > 0) {
                    MockResponse.Builder().onRequestBody(SocketEffect.CloseSocket()).build()
                } else {
                    MockResponse()
                }
        }
        server.start()
    }

    private fun answer(request: RecordedRequest): MockResponse {
        val url = request.url
        val token = request.headers["Authorization"]?.removePrefix("Bearer ")
        requests += Seen(request.method, url, token, request.headers["Content-Range"], request.bodySize)
        if (token != validToken) return error(401, "authError")
        val body = request.body?.toByteArray() ?: ByteArray(0)
        val path = url.encodedPath
        return when {
            path == "/upload/drive/v3/files" && request.method == "POST" -> open(request, body)
            path == "/session" && request.method == "PUT" -> put(request, body)
            path == "/drive/v3/about" -> json("""{"user":{"emailAddress":"essai@example.org"}}""")
            path == "/drive/v3/files" && request.method == "GET" -> list(url)
            path == "/drive/v3/files" && request.method == "POST" -> createFolder(body)
            path.startsWith("/drive/v3/files/") && request.method == "PATCH" -> change(url, body)
            path.startsWith("/drive/v3/files/") && request.method == "GET" -> get(url.pathSegments.last())
            else -> error(400, "badRequest")
        }
    }

    private fun open(request: RecordedRequest, body: ByteArray): MockResponse {
        onOpen.removeFirstOrNull()?.let { return it() }
        val metadata = Json.parseToJsonElement(body.decodeToString()).jsonObject
        if (above(metadata.getValue("parents").jsonArray.single().jsonPrimitive.content).any { !it.open }) return error(403, "insufficientFilePermissions")
        val id = "session-${nextId++}"
        sessions[id] = Session(
            metadata.getValue("name").jsonPrimitive.content,
            metadata.getValue("parents").jsonArray.single().jsonPrimitive.content,
            metadata.getValue("appProperties").jsonObject.values.single().jsonPrimitive.content,
            request.headers["X-Upload-Content-Length"]!!.toLong(),
        )
        return MockResponse.Builder().code(200).setHeader("Location", "${url}session?upload_id=$id").build()
    }

    private fun put(request: RecordedRequest, body: ByteArray): MockResponse {
        val session = sessions[request.url.queryParameter("upload_id")] ?: return error(404, "notFound")
        val range = request.headers["Content-Range"].orEmpty()
        if (range.startsWith("bytes */") && session.total > 0) {
            onQuestion.removeFirstOrNull()?.invoke(session)?.let { return it }
            if (session.expired) return error(404, "notFound")
            return status(session)
        }
        onData.removeFirstOrNull()?.invoke(session, body)?.let { return it }
        if (session.expired) return error(404, "notFound")
        if (session.total > 0) {
            val start = range.removePrefix("bytes ").substringBefore('-').toLong()
            check(start == session.received.size) { "Reprise à $start au lieu de ${session.received.size}" }
        }
        session.received.write(body)
        if (session.received.size == session.total) finish(session)
        return status(session)
    }

    fun finish(session: Session): StoredFile {
        val id = "fichier-${nextId++}"
        val file = StoredFile(id, session.name, session.parent, session.attempt, session.received.copy().readByteArray())
        files[id] = file
        session.finishedId = id
        return file
    }

    fun status(session: Session): MockResponse {
        session.finishedId?.let { return json("""{"id":"$it"}""") }
        val answer = MockResponse.Builder().code(308)
        if (session.received.size > 0) answer.setHeader("Range", "bytes=0-${session.received.size - 1}")
        return answer.build()
    }

    private fun list(url: HttpUrl): MockResponse {
        val query = url.queryParameter("q").orEmpty()
        PARENT.find(query)?.let { return children(it.groupValues[1], url.queryParameter("pageToken")?.toInt() ?: 0) }
        ORIGIN.find(query)?.let { origin ->
            return page(synchronized(files) { files.values.filter { it.origin == origin.groupValues[1] && !it.trashed && !isTrashed(it.parent) && !isLost(it) }.map { describe(it) } }, 0)
        }
        if ("appProperties" !in query) return page(everything(), url.queryParameter("pageToken")?.toInt() ?: 0)
        val found = synchronized(files) { files.values.filter { it.attempt != null && !isLost(it) && query.contains("'${it.attempt}'") } }
        return json("""{"incompleteSearch":$incompleteSearch,"files":[${found.joinToString(",") { describe(it) }}]}""")
    }

    private fun everything() = synchronized(folders) { folders.values.filterNot { isTrashed(it.id) || isLost(it.id) }.map(::describe) } +
        synchronized(files) { files.values.filterNot(::isLost).map { describe(it) } }

    private fun children(parent: String, start: Int): MockResponse = page(
        synchronized(folders) { folders.values.filter { it.parent == parent && !isTrashed(it.id) && !isLost(it.id) }.map(::describe) } +
            synchronized(files) { files.values.filter { it.parent == parent && !it.trashed && !isLost(it) && it.id !in notListedYet }.map { describe(it) } },
        start,
    )

    private fun page(all: List<String>, start: Int): MockResponse {
        val end = minOf(start + pageSize, all.size)
        val next = if (end < all.size) """"nextPageToken":"$end",""" else ""
        return json("""{$next"incompleteSearch":$incompleteSearch,"files":[${all.subList(start, end).joinToString(",")}]}""")
    }

    private fun describe(folder: Folder) =
        """{"id":"${folder.id}","name":"${folder.name}","mimeType":"${DriveClient.FOLDER_TYPE}","driveId":"drive-1","parents":["${folder.parent}"],
           "trashed":${isTrashed(folder.id)},"capabilities":{"canAddChildren":${above(folder.id).all { it.open }}}}"""

    /** Ce dossier, puis ceux qui le contiennent : la corbeille et les droits d'un dossier valent pour tout son contenu. */
    private fun above(id: String) = generateSequence(folders[id]) { folders[it.parent] }
    fun isTrashed(file: StoredFile) = file.trashed || isTrashed(file.parent)

    /** À la corbeille ou introuvable, fichier ou dossier. */
    fun isGone(id: String) = files[id]?.let { isTrashed(it) || isLost(it) } ?: (isTrashed(id) || isLost(id))

    private fun isTrashed(id: String) = above(id).any { it.trashed }

    /** Supprimé, ou accès retiré, par lui-même ou par un dossier qui le contient : Google répond « introuvable ». */
    fun isLost(file: StoredFile) = file.id in lost || isLost(file.parent)

    private fun isLost(id: String) = id in lost || above(id).any { it.id in lost }

    private fun get(id: String): MockResponse {
        if (isLost(id) || files[id]?.let(::isLost) == true) return error(404, "notFound")
        folders[id]?.let { return json(describe(it)) }
        if (id in setOf("dossier-1", "dossier") || sessions.values.any { it.parent == id }) {
            return json("""{"id":"$id","name":"Dossier","mimeType":"${DriveClient.FOLDER_TYPE}","driveId":"drive-1"}""")
        }
        getFailure?.let { return it() }
        val file = files[id] ?: return error(404, "notFound")
        return json(describe(file))
    }

    /** Seuls le nom, le dossier et la corbeille peuvent changer : toute autre demande est une erreur de l'appli. */
    private fun change(url: HttpUrl, body: ByteArray): MockResponse {
        val id = url.pathSegments.last()
        renameFailure?.let { return it() }
        val change = Json.parseToJsonElement(body.decodeToString()).jsonObject
        check(change.keys.all { it in setOf("name", "appProperties", "trashed") }) { "Modification inattendue : ${change.keys}" }
        val file = files[id] ?: return error(404, "notFound")
        change["name"]?.let { file.name = it.jsonPrimitive.content }
        change["appProperties"]?.let { file.origin = it.jsonObject.getValue("esamOrigine").jsonPrimitive.content }
        change["trashed"]?.let { file.trashed = it.jsonPrimitive.content == "true" }
        url.queryParameter("addParents")?.let { file.parent = it }
        return json(describe(file))
    }

    private fun createFolder(body: ByteArray): MockResponse {
        val metadata: JsonObject = Json.parseToJsonElement(body.decodeToString()).jsonObject
        val parent = (metadata.getValue("parents") as JsonArray).single().jsonPrimitive.content
        val id = "dossier-cree-${nextId++}"
        folders[id] = Folder(id, metadata.getValue("name").jsonPrimitive.content, parent)
        if (losesFolderAnswers > 0) {
            losesFolderAnswers--
            return lostAnswer()
        }
        return json(
            """{"id":"$id","name":${metadata["name"]},"mimeType":${metadata["mimeType"]},
               "driveId":"$parent","capabilities":{"canAddChildren":true}}""",
        )
    }

    override fun close() = server.close()

    /** Répond sans attendre d'avoir plus à dire : sinon chaque réponse coûte 40 ms. */
    private object PromptSockets : ServerSocketFactory() {
        private class Prompt : ServerSocket() {
            override fun accept(): Socket = Socket().also {
                implAccept(it)
                it.tcpNoDelay = true
            }
        }
        override fun createServerSocket(): ServerSocket = Prompt()
        override fun createServerSocket(port: Int) = createServerSocket(port, 50, null)
        override fun createServerSocket(port: Int, backlog: Int) = createServerSocket(port, backlog, null)
        override fun createServerSocket(port: Int, backlog: Int, address: InetAddress?): ServerSocket =
            Prompt().apply { bind(InetSocketAddress(address, port), backlog) }
    }

    companion object {
        private val PARENT = Regex("'([^']+)' in parents")
        private val ORIGIN = Regex("esamOrigine' and value='([^']+)'")

        fun json(body: String) = MockResponse.Builder().code(200).body(body).build()

        fun error(code: Int, reason: String) = MockResponse.Builder().code(code)
            .body("""{"error":{"code":$code,"message":"secret","errors":[{"domain":"global","reason":"$reason"}]}}""")
            .build()

        /** La requête est reçue, mais la réponse n'arrive jamais. */
        fun lostAnswer() = MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()

        fun sha256(bytes: ByteArray) =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
