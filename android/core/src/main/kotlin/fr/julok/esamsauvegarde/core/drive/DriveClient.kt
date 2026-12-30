package fr.julok.esamsauvegarde.core.drive

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Ajouté au nom d'un fichier de Drive qui ne doit pas servir. */
internal const val SET_ASIDE = " (abîmé, ne pas utiliser)"

data class DriveItem(
    val id: String,
    val name: String,
    val mimeType: String,
    /** Non nul seulement dans un Drive partagé. */
    val driveId: String?,
    val canAddChildren: Boolean?,
    val size: Long?,
    /** En minuscules. Peut manquer juste après l'envoi. */
    val sha256: String?,
    /** Lui-même, ou un dossier qui le contient. */
    val trashed: Boolean,
    /** Dossiers qui le contiennent, parmi ceux que l'appli peut voir. */
    val parents: List<String> = emptyList(),
) {
    val isFolder: Boolean get() = mimeType == DriveClient.FOLDER_TYPE

    /** Renommé par l'appli parce qu'il a paru faux. Même si son contenu est bon, personne ne s'en servira. */
    val isSetAside: Boolean get() = !isFolder && SET_ASIDE in name

    // Le journal et les messages d'erreur ne doivent jamais citer un identifiant de Drive.
    override fun toString() = "DriveItem(dossier=$isFolder)"
}

data class DriveAccount(val email: String)

enum class FolderState {
    OPEN,

    /** Présent, mais il n'accepte pas de fichiers. */
    REFUSED,

    /** Google supprime le contenu de la corbeille au bout de 30 jours. */
    TRASHED,

    /** Supprimé, ou accès perdu : Google répond la même chose. */
    MISSING;

    /**
     * Ce qui y était arrivé ne compte plus comme deuxième copie. Le seul endroit qui le décide. Une panne ou un droit
     * refusé ne disent rien des fichiers : ils n'en font pas partie.
     */
    val losesCopies: Boolean get() = this == TRASHED || this == MISSING

    /**
     * Ce que risquent les [arrived] fichiers déjà dans ce dossier. Null s'ils ne risquent rien. Zéro ne
     * dit pas qu'il n'y en avait pas : l'appli a pu cesser de les compter à un essai précédent.
     * [where] null : la phrase d'avant vient de nommer ce dossier.
     */
    fun danger(arrived: Int, where: String? = null): String? {
        if (!losesCopies) return null
        val one = arrived == 1
        val were = if (this == MISSING) (if (one) "était" else "étaient") else if (one) "est" else "sont"
        val lost = if (one) "ne compte plus comme copie. Ne formatez pas sa carte." else "ne comptent plus comme copie. Ne formatez pas leur carte."
        val who = when {
            where == null && arrived == 0 -> "Les fichiers qui y $were déjà arrivés $lost"
            where == null -> if (one) "1 fichier y $were déjà arrivé et $lost" else "$arrived fichiers y $were déjà arrivés et $lost"
            arrived == 0 -> "Les fichiers déjà arrivés dans $where $lost"
            else -> if (one) "1 fichier déjà arrivé dans $where $lost" else "$arrived fichiers déjà arrivés dans $where $lost"
        }
        return when {
            // Quoi faire de ce dossier est sur la ligne suivante.
            where == null -> who
            this == MISSING -> "$who Retrouvez ce dossier dans Drive, ou demandez-en l'accès."
            else -> "$who Sortez ce dossier de la corbeille de Drive, sinon Google ${if (one) "le" else "les"} supprime au bout de 30 jours."
        }
    }
}

/** Ce que Drive dit d'un envoi commencé. */
internal sealed interface SessionState {
    data class Finished(val fileId: String) : SessionState

    /** Il manque des octets : sans eux, le fichier n'existera jamais. */
    data object Partial : SessionState

    /** Tout est reçu, le fichier peut apparaître d'un instant à l'autre. */
    data object Full : SessionState
    data object Lost : SessionState
}

/**
 * Appels simples à l'API Drive v3. Aucune méthode de suppression ni de mise à la corbeille : [rename] ne
 * change que le nom.
 * [http] est relu à chaque appel, pour suivre un changement de réseau.
 */
class DriveClient(
    private val tokens: AccessTokens,
    private val baseUrl: HttpUrl = GOOGLE_URL,
    private val control: UploadControl = UploadControl(),
    /** Attente avant de croire Google qui répond « introuvable ». */
    private val confirmMs: Long = CONFIRM_MS,
    private val http: () -> OkHttpClient,
) {
    fun getItem(id: String): DriveItem = readItem(
        callJson {
            url(files().addPathSegment(id).addQueryParameter("fields", ITEM_FIELDS).build())
        },
    )

    /**
     * Null si Google répond deux fois de suite que [id] est introuvable : un élément tout juste créé peut l'être un
     * instant, et ce qu'il contient ne doit pas être décompté pour si peu.
     */
    fun findItem(id: String): DriveItem? = itemOrNull(id) ?: control.pause(confirmMs).let { itemOrNull(id) }

    /**
     * Pareil pour plusieurs, avec une seule attente pour tous. [each] reçoit chaque réponse dès qu'elle est sûre. Une erreur sur
     * un élément n'empêche pas de trancher les autres : elle est levée à la fin. Seuls un réseau coupé ou un jeton refusé
     * arrêtent tout de suite.
     */
    fun findItems(ids: Collection<String>, each: (String, Found) -> Unit) {
        var failure: DriveException? = null
        fun ask(id: String): Found? = try {
            itemOrNull(id)?.let(Found::Item) ?: Found.Missing
        } catch (e: DriveException) {
            if (e.httpCode == null || e.kind == DriveErrorKind.TOKEN_EXPIRED) throw e
            if (e.refusesItem) Found.Refused else null.also { failure = failure ?: e }
        }
        val missing = ids.filter { id -> ask(id).also { if (it != null && it != Found.Missing) each(id, it) } == Found.Missing }
        if (missing.isNotEmpty()) control.pause(confirmMs)
        for (id in missing) ask(id)?.let { each(id, it) }
        failure?.let { throw it }
    }

    private fun itemOrNull(id: String): DriveItem? = try {
        getItem(id)
    } catch (e: DriveException) {
        if (!e.isNotFound) throw e
        null
    }

    /** Ce que Drive dit d'un dossier. Une panne lève une erreur : elle ne dit rien du dossier. */
    fun folderState(id: String): FolderState {
        val item = findItem(id)
        return when {
            item == null -> FolderState.MISSING
            item.trashed -> FolderState.TRASHED
            !item.isFolder || item.canAddChildren == false -> FolderState.REFUSED
            else -> FolderState.OPEN
        }
    }

    fun createFolder(parentId: String, name: String): DriveItem {
        val metadata = buildJsonObject {
            put("name", name)
            put("mimeType", FOLDER_TYPE)
            put("parents", buildJsonArray { add(JsonPrimitive(parentId)) })
        }
        return readItem(
            callJson {
                url(files().addQueryParameter("fields", ITEM_FIELDS).build())
                post(metadata.toString().toRequestBody(JSON))
            },
        )
    }

    fun rename(id: String, name: String) {
        callJson {
            url(files().addPathSegment(id).addQueryParameter("fields", "id").build())
            patch(buildJsonObject { put("name", name) }.toString().toRequestBody(JSON))
        }
    }

    /**
     * Dossiers et fichiers contenus dans [folder], du plus ancien au plus récent. Avec l'accès
     * `drive.file`, Google ne montre que ce que l'appli a créé ou ce que Julok lui a désigné.
     */
    fun listChildren(folder: DriveItem): List<DriveItem> {
        require(ITEM_ID.matches(folder.id)) { "Identifiant de dossier incorrect" }
        return search("'${folder.id}' in parents and trashed = false", folder.driveId)
    }

    /**
     * Tout ce que l'appli voit dans le Drive de [folder], à tous les niveaux, en une seule recherche :
     * bien plus rapide que d'ouvrir chaque dossier.
     */
    fun listVisible(folder: DriveItem): List<DriveItem> = search("trashed = false", folder.driveId)

    private fun search(query: String, driveId: String?): List<DriveItem> {
        val found = mutableListOf<DriveItem>()
        var page: String? = null
        do {
            val answer = callJson {
                url(
                    files()
                        .addQueryParameter("q", query)
                        .searchIn(driveId)
                        .addQueryParameter("orderBy", "createdTime")
                        .addQueryParameter("pageSize", "1000")
                        .addQueryParameter("fields", "nextPageToken,incompleteSearch,files($ITEM_FIELDS)")
                        .apply { page?.let { addQueryParameter("pageToken", it) } }
                        .build(),
                )
            }
            // Une liste partielle ferait renvoyer un fichier déjà présent, ou créer un dossier en double.
            if (answer.isIncomplete()) throw incomplete()
            (answer["files"] as? JsonArray).orEmpty().mapNotNullTo(found) { (it as? JsonObject)?.let(::readItem) }
            page = answer.text("nextPageToken")
        } while (page != null)
        return found.filterNot { it.trashed }
    }

    /** Fichiers que l'appli a déplacés, dans ce Drive, hors du dossier [folder] où elle les avait envoyés. */
    fun listMovedFrom(folder: DriveItem): List<DriveItem> {
        require(ITEM_ID.matches(folder.id)) { "Identifiant incorrect" }
        return search("appProperties has { key='$ORIGIN_KEY' and value='${folder.id}' } and trashed = false", folder.driveId)
    }

    /** Fichier complet déjà créé par l'envoi [attemptId], ou null. Google ne liste que des envois terminés. */
    fun findUploaded(attemptId: String, parentId: String): DriveItem? {
        require(ATTEMPT_ID.matches(attemptId)) { "Identifiant d'essai incorrect" }
        // Chercher dans le seul Drive concerné : une recherche dans tous peut rester partielle.
        val driveId = getItem(parentId).driveId
        val answer = callJson {
            url(
                files()
                    .addQueryParameter("q", "appProperties has { key='$ATTEMPT_KEY' and value='$attemptId' }")
                    .searchIn(driveId)
                    .addQueryParameter("pageSize", "10")
                    .addQueryParameter("fields", "incompleteSearch,files($ITEM_FIELDS)")
                    .build(),
            )
        }
        val found = (answer["files"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.let(::readItem) }
            .firstOrNull { !it.trashed }
        // Recherche partielle : conclure « absent » créerait un doublon.
        if (found == null && answer.isIncomplete()) throw incomplete()
        return found
    }

    /** Où en est l'envoi ouvert à l'adresse [session]. Ne lui envoie aucun octet. */
    internal fun sessionState(session: String, total: Long): SessionState {
        val url = session.toHttpUrlOrNull()?.takeIf { it.hasSameOrigin(baseUrl) } ?: return SessionState.Lost
        // La question elle-même terminerait un envoi vide, et créerait le fichier.
        if (total == 0L) return SessionState.Partial
        return withFreshToken(tokens) { token ->
            val request = Request.Builder().url(url).header("Content-Range", "bytes */$total").put(ByteArray(0).toRequestBody())
                .authorize(token, baseUrl)
            control.execute({ http().newCall(request) }) { response ->
                val body = response.readText()
                when (response.code) {
                    200, 201 -> SessionState.Finished(parseObject(body)?.text("id") ?: throw unreadable())
                    308 -> if (response.header("Range")?.trim()?.endsWith("-${total - 1}") == true) SessionState.Full else SessionState.Partial
                    404, 410 -> SessionState.Lost
                    else -> throw response.toDriveException(body)
                }
            }
        }
    }

    /** Compte auquel appartient le jeton. À garder en stockage privé, jamais dans le journal. */
    fun about(): DriveAccount {
        val answer = callJson {
            url(
                baseUrl.newBuilder().addPathSegments("drive/v3/about")
                    .addQueryParameter("fields", "user(emailAddress)").build(),
            )
        }
        val email = (answer["user"] as? JsonObject)?.text("emailAddress") ?: throw unreadable()
        return DriveAccount(email)
    }

    private fun HttpUrl.Builder.searchIn(driveId: String?) = apply {
        if (driveId == null) addQueryParameter("corpora", "user")
        else addQueryParameter("corpora", "drive").addQueryParameter("driveId", driveId)
        addQueryParameter("includeItemsFromAllDrives", "true")
    }

    private fun JsonObject.isIncomplete() = (get("incompleteSearch") as? JsonPrimitive)?.booleanOrNull == true

    private fun incomplete() =
        DriveException(DriveErrorKind.TEMPORARY, "incompleteSearch", "Recherche incomplète dans Drive.")

    private fun files() = baseUrl.newBuilder().addPathSegments("drive/v3/files")
        .addQueryParameter("supportsAllDrives", "true")

    private fun callJson(prepare: Request.Builder.() -> Unit): JsonObject = withFreshToken(tokens) { token ->
        val request = Request.Builder().apply(prepare).authorize(token, baseUrl)
        control.execute({ http().newCall(request) }) { response ->
            val body = response.readText()
            if (!response.isSuccessful) throw response.toDriveException(body)
            parseObject(body) ?: throw unreadable()
        }
    }

    private fun readItem(json: JsonObject) = DriveItem(
        id = json.text("id") ?: throw unreadable(),
        name = json.text("name").orEmpty(),
        mimeType = json.text("mimeType").orEmpty(),
        driveId = json.text("driveId"),
        canAddChildren = ((json["capabilities"] as? JsonObject)?.get("canAddChildren") as? JsonPrimitive)?.booleanOrNull,
        size = (json["size"] as? JsonPrimitive)?.longOrNull,
        sha256 = json.text("sha256Checksum")?.lowercase(),
        trashed = (json["trashed"] as? JsonPrimitive)?.booleanOrNull ?: false,
        parents = (json["parents"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
    )

    companion object {
        const val CONFIRM_MS = 1_000L
        val GOOGLE_URL: HttpUrl = "https://www.googleapis.com/".toHttpUrl()
        const val FOLDER_TYPE = "application/vnd.google-apps.folder"
        internal const val ATTEMPT_KEY = "esamEssai"

        /** Dossier où l'appli avait envoyé un fichier qu'elle a déplacé depuis. */
        internal const val ORIGIN_KEY = "esamOrigine"
        internal val JSON = "application/json; charset=UTF-8".toMediaType()
        private val ATTEMPT_ID = Regex("[0-9a-f-]{8,64}")
        private val ITEM_ID = Regex("[A-Za-z0-9_-]{1,200}")
        private const val ITEM_FIELDS =
            "id,name,mimeType,driveId,capabilities/canAddChildren,size,sha256Checksum,trashed,parents"

        /**
         * Réglages communs. Aucune nouvelle tentative ni redirection automatique : un fichier envoyé
         * en flux ne peut pas être rejoué, et le jeton ne doit pas suivre une redirection.
         * HTTP/1.1 : une connexion par envoi, dont un blocage se voit au délai d'écriture.
         */
        fun newHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}

internal fun unreadable(cause: Throwable? = null) = DriveException(
    DriveErrorKind.TEMPORARY, "unreadableAnswer", "Réponse de Google illisible.", cause = cause,
)

/** Exécute [call], et une seconde fois avec un jeton neuf si le premier est refusé. */
internal fun <T> withFreshToken(tokens: AccessTokens, call: (String) -> T): T {
    val token = tokens.current()
    try {
        return call(token)
    } catch (e: DriveException) {
        if (e.kind != DriveErrorKind.TOKEN_EXPIRED) throw e
    }
    tokens.invalidate(token)
    try {
        return call(tokens.current())
    } catch (e: DriveException) {
        if (e.kind != DriveErrorKind.TOKEN_EXPIRED) throw e
        throw DriveException(
            DriveErrorKind.AUTHORIZATION_REQUIRED, e.reason, e.userMessage, e.httpCode, cause = e,
        )
    }
}

/** Ajoute le jeton, après avoir vérifié que la requête part bien vers l'hôte attendu. */
internal fun Request.Builder.authorize(token: String, expected: HttpUrl): Request {
    val request = header("Authorization", "Bearer $token").build()
    check(request.url.hasSameOrigin(expected)) { "Adresse inattendue : jeton non envoyé" }
    return request
}

internal fun HttpUrl.hasSameOrigin(other: HttpUrl) =
    scheme == other.scheme && host == other.host && port == other.port

internal fun Response.toDriveException(body: String) = DriveErrors.fromResponse(code, body, header("Retry-After"))

/** Corps de réponse, limité : Drive ne renvoie ici que de petits textes. */
internal fun Response.readText(): String {
    val source = body.source()
    if (source.request(MAX_ANSWER + 1)) throw IOException("Réponse trop longue")
    return source.readUtf8()
}

private const val MAX_ANSWER = 1L shl 20

/** Réponse sûre de Drive sur un élément. Une panne n'en est pas une. */
sealed interface Found {
    class Item(val item: DriveItem) : Found

    /** Introuvable, deux fois de suite. */
    data object Missing : Found

    /** Google refuse durablement de répondre pour lui : voir [DriveException.refusesItem]. */
    data object Refused : Found
}
