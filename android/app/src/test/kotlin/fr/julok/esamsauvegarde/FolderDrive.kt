// Petit Drive simulé, sans réseau : dossiers, listes et envois, juste ce que les écrans et la file demandent.
package fr.julok.esamsauvegarde

import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.DriveClient
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject

internal class FolderDrive : Interceptor {
    class Folder(val id: String, val name: String, val parent: String?, var trashed: Boolean = false, var open: Boolean = true)
    class Stored(val id: String, val name: String, val parent: String, val bytes: ByteArray)

    val folders = CopyOnWriteArrayList<Folder>()
    val files = CopyOnWriteArrayList<Stored>()
    val methods = CopyOnWriteArrayList<String>()
    private val sessions = CopyOnWriteArrayList<JSONObject>()

    val http: OkHttpClient = OkHttpClient.Builder().addInterceptor(this).build()
    val tokens = object : AccessTokens {
        override fun current() = "jeton"
        override fun invalidate(rejected: String) = Unit
    }
    val client get() = DriveClient(tokens) { http }

    /** Contenu sous forme « 2026/Dolly/A.MP4 ». */
    fun paths(): Set<String> {
        fun path(id: String): String = folders.first { it.id == id }.let { (it.parent?.let(::path) ?: "") + it.name + "/" }
        return files.mapTo(HashSet()) { path(it.parent) + it.name }
    }

    override fun intercept(chain: Interceptor.Chain): Response = synchronized(this) { answer(chain.request()) }

    private fun answer(request: Request): Response {
        methods += request.method
        val url = request.url
        val body = Buffer().also { request.body?.writeTo(it) }
        val last = url.pathSegments.last()
        return when {
            request.method == "PUT" -> {
                val session = sessions[url.queryParameter("n")!!.toInt()]
                val file = Stored("fichier-${files.size}", session.getString("name"), session.getJSONArray("parents").getString(0), body.readByteArray())
                files += file
                reply(request, JSONObject().put("id", file.id))
            }
            request.method == "POST" && url.pathSegments.first() == "upload" -> {
                sessions += JSONObject(body.readUtf8())
                reply(request, JSONObject()).newBuilder().header("Location", "https://www.googleapis.com/session?n=${sessions.size - 1}").build()
            }
            request.method == "POST" -> {
                val asked = JSONObject(body.readUtf8())
                val folder = Folder("cree-${folders.size}", asked.getString("name"), asked.getJSONArray("parents").getString(0))
                folders += folder
                reply(request, folder.json())
            }
            last == "files" -> {
                val parent = Regex("'([^']+)' in parents").find(url.queryParameter("q").orEmpty())?.groupValues?.get(1)
                val found = folders.filter { it.parent == parent && !it.trashed }.map { it.json() } + files.filter { it.parent == parent }.map { it.json() }
                reply(request, JSONObject().put("files", JSONArray(found)))
            }
            else -> (folders.firstOrNull { it.id == last }?.json() ?: files.firstOrNull { it.id == last }?.json())
                ?.let { reply(request, it) } ?: reply(request, JSONObject(), 404)
        }
    }

    private fun Folder.json() = JSONObject().put("id", id).put("name", name).put("mimeType", DriveClient.FOLDER_TYPE).put("trashed", trashed)
        .put("parents", JSONArray(listOfNotNull(parent))).put("capabilities", JSONObject().put("canAddChildren", open))

    private fun Stored.json() = JSONObject().put("id", id).put("name", name).put("mimeType", "video/mp4").put("size", "${bytes.size}")
        .put("parents", JSONArray(listOf(parent)))
        .put("sha256Checksum", MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })

    private fun reply(request: Request, json: JSONObject, code: Int = 200) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(code).message("").body(json.toString().toResponseBody("application/json".toMediaType())).build()
}
