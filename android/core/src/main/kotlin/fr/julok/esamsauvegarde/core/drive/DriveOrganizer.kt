/* Rangement dans Drive : renommer, déplacer et mettre à la corbeille, pour les seuls fichiers envoyés par l'appli. */
package fr.julok.esamsauvegarde.core.drive

import fr.julok.esamsauvegarde.core.naming.cleanText
import fr.julok.esamsauvegarde.core.naming.nameKey
import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Fichier relu dans Drive juste avant d'y toucher. */
class SentFile internal constructor(
    val id: String,
    val name: String,
    /** En minuscules. Null tant que Drive ne l'a pas calculée. */
    val sha256: String?,
    internal val driveId: String?,
    internal val parents: List<String>,
    /** Dossier où l'appli l'avait envoyé, s'il a déjà été déplacé. */
    internal val origin: String?,
    internal val refusal: String?,
    internal val trashed: Boolean,
    internal val canRename: Boolean,
    internal val canMove: Boolean,
    internal val canTrash: Boolean,
) {
    // Ni nom ni identifiant de Drive dans un journal.
    override fun toString() = "SentFile"
}

/** Élément montré dans l'écran de rangement. [sent] : envoyé par l'appli, donc modifiable par elle. */
class DriveEntry(val id: String, val name: String, val isFolder: Boolean, val size: Long?, val sent: Boolean, val sha256: String? = null) {
    override fun toString() = "DriveEntry(dossier=$isFolder)"
}

/** Résultat d'un rangement portant sur plusieurs fichiers. [problems] : phrases affichées telles quelles. */
data class OrganizeReport(val done: Int, val problems: List<String>)

/**
 * Chaque fichier est relu avant d'être modifié. Refusés, quoi que demande l'écran : un dossier, et un
 * fichier que l'appli n'a pas envoyé elle-même. Aucune suppression définitive, aucun écrasement.
 */
class DriveOrganizer(
    private val client: DriveClient,
    private val tokens: AccessTokens,
    private val baseUrl: HttpUrl = DriveClient.GOOGLE_URL,
    /** Un fichier affiché est en fait déjà à la corbeille, ou introuvable : il ne doit plus compter comme copie. Son empreinte, si Google la donne encore. */
    private val onGone: (String, String?) -> Unit = { _, _ -> },
    private val http: () -> OkHttpClient,
) {
    /** Dossiers puis fichiers de [folder] visibles par l'appli, les interventions récentes d'abord. */
    fun browse(folderId: String, driveId: String?): List<DriveEntry> {
        require(ITEM_ID.matches(folderId)) { "Identifiant incorrect" }
        return list("'$folderId' in parents and trashed = false", driveId)
    }

    /** Éléments visibles par l'appli dont le nom contient les mots de [text]. [driveId] : Drive partagé où chercher. */
    fun search(text: String, driveId: String?): List<DriveEntry> {
        val words = text.trim().replace("\\", "\\\\").replace("'", "\\'")
        return if (words.isEmpty()) emptyList() else list("name contains '$words' and trashed = false", driveId)
    }

    private fun list(query: String, driveId: String?): List<DriveEntry> {
        val found = mutableListOf<DriveEntry>()
        var page: String? = null
        do {
            val answer = call(null, {
                addQueryParameter("q", query)
                addQueryParameter("corpora", if (driveId == null) "user" else "drive")
                if (driveId != null) addQueryParameter("driveId", driveId)
                addQueryParameter("includeItemsFromAllDrives", "true")
                addQueryParameter("pageSize", "1000")
                addQueryParameter("fields", "nextPageToken,files(id,name,mimeType,size,sha256Checksum,appProperties)")
                page?.let { addQueryParameter("pageToken", it) }
            }) { get() }
            (answer["files"] as? JsonArray).orEmpty().mapNotNullTo(found) { (it as? JsonObject)?.let(::entry) }
            page = answer.text("nextPageToken")
        } while (page != null)
        val (folders, files) = found.partition { it.isFolder }
        return folders.sortedByDescending { nameKey(it.name) } + files.sortedBy { nameKey(it.name) }
    }

    private fun entry(json: JsonObject): DriveEntry? {
        val folder = json.text("mimeType") == DriveClient.FOLDER_TYPE
        return DriveEntry(
            json.text("id") ?: return null, json.text("name").orEmpty(), folder, json.text("size")?.toLongOrNull(),
            sent = !folder && json.isSent(), sha256 = json.text("sha256Checksum")?.lowercase(),
        )
    }

    private fun JsonObject.isSent() = (get("appProperties") as? JsonObject)?.text(DriveClient.ATTEMPT_KEY) != null

    /** Retourne le nom réellement donné. L'extension d'origine est gardée : sans elle, la vidéo ne s'ouvrirait plus. */
    fun rename(id: String, input: String): String {
        val file = checked(id)
        // Sous un autre nom, quelqu'un s'en servirait, et l'appli le compterait de nouveau comme une copie.
        if (SET_ASIDE in file.name) throw refused("Ce fichier est abîmé : il garde son nom pour que personne ne s'en serve. Mettez-le à la corbeille.")
        val name = keepExtension(input.trim(), file.name)
        if (SET_ASIDE in name) throw refused("Ce nom est réservé aux fichiers abîmés. Choisissez-en un autre.")
        if (name == file.name) return name
        if (!file.canRename) throw refused("Votre compte n'a pas le droit de renommer ce fichier.")
        val others = file.parents.firstOrNull()?.let { client.listChildren(client.getItem(it)) }.orEmpty()
        if (others.any { it.id != id && nameKey(it.name) == nameKey(name) }) {
            throw refused("« $name » existe déjà dans ce dossier. Choisissez un autre nom.")
        }
        patch(id, buildJsonObject { put("name", name) })
        return name
    }

    /**
     * Déplace dans [folder]. Un nom déjà pris n'arrête que le fichier concerné. [note] est appelé avant chaque demande, et
     * doit avoir enregistré où le fichier va peut-être ; ce qu'il rend est appelé après, avec vrai si le fichier y est, faux
     * si Drive a refusé, et jamais si la réponse s'est perdue.
     */
    fun move(ids: List<String>, folder: DriveItem, note: (SentFile) -> (Boolean) -> Unit = { {} }): OrganizeReport {
        if (!folder.isFolder) throw refused("Choisissez un dossier d'arrivée.")
        if (folder.trashed) throw refused("Le dossier d'arrivée est dans la corbeille.")
        if (folder.canAddChildren == false) throw refused("Votre compte n'a pas le droit d'ajouter des fichiers dans « ${folder.name} ».")
        val taken = client.listChildren(folder).associateTo(HashMap()) { nameKey(it.name) to it.id }
        return each(ids) { file ->
            if (file.parents == listOf(folder.id)) return@each note(file)(true)
            if (file.driveId != folder.driveId) throw refused("« ${folder.name} » est dans un autre Drive. Déplacez-le avec Google Drive.")
            if (!file.canMove) throw refused("votre compte n'a pas le droit de le déplacer. $MANAGER_NEEDED")
            if (nameKey(file.name) in taken) throw refused("un élément du même nom est déjà dans « ${folder.name} ».")
            // Noté sur le fichier : renvoyé un jour vers son premier dossier, il sera reconnu au lieu d'arriver en double.
            val origin = file.origin ?: file.parents.singleOrNull()
            val origins = if (origin == null) JsonObject(emptyMap()) else buildJsonObject {
                put("appProperties", buildJsonObject { put(DriveClient.ORIGIN_KEY, origin) })
            }
            val settle = note(file)
            try {
                patch(file.id, origins) {
                    addQueryParameter("addParents", folder.id)
                    if (file.parents.isNotEmpty()) addQueryParameter("removeParents", file.parents.joinToString(","))
                }
            } catch (e: DriveException) {
                if (e.kind == DriveErrorKind.ACTION_REQUIRED) settle(false)
                throw e
            }
            settle(true)
            taken[nameKey(file.name)] = file.id
        }
    }

    /**
     * Met à la corbeille de Drive, d'où le fichier peut être ressorti. [beforeEach] est appelé, et doit être
     * enregistré, **avant** la demande : si la réponse se perd, l'appli ne doit déjà plus compter cette copie.
     */
    fun trash(ids: List<String>, beforeEach: (SentFile) -> Unit): OrganizeReport = each(ids) { file ->
        if (!file.canTrash) throw refused("votre compte n'a pas le droit de le mettre à la corbeille. $MANAGER_NEEDED")
        // Sans empreinte, impossible de savoir quelle carte perd une copie.
        if (file.sha256 == null) throw refused("Drive contrôle encore ce fichier. Réessayez dans quelques minutes.")
        beforeEach(file)
        patch(file.id, buildJsonObject { put("trashed", true) })
    }

    /** Un refus ne concerne qu'un fichier ; une panne de réseau ou d'autorisation arrête tout. */
    private fun each(ids: List<String>, action: (SentFile) -> Unit): OrganizeReport {
        val problems = mutableListOf<String>()
        var done = 0
        for (id in ids.distinct()) {
            var name = "Fichier"
            try {
                val file = read(id)
                name = file.name
                action(accepted(file))
                done++
            } catch (e: DriveException) {
                if (e.kind != DriveErrorKind.ACTION_REQUIRED) return OrganizeReport(done, problems + stopped(e.userMessage))
                problems += "$name : ${explain(e)}"
            } catch (_: IOException) {
                return OrganizeReport(done, problems + stopped("Pas de réponse de Drive. Vérifiez le réseau."))
            }
        }
        return OrganizeReport(done, problems)
    }

    private fun stopped(cause: String) = "$cause Rangement arrêté : rouvrez le dossier pour voir où il en est."

    private fun explain(e: DriveException) = when (e.reason) {
        "insufficientFilePermissions", "insufficientParentPermissions" -> "votre compte n'a pas ce droit. $MANAGER_NEEDED"
        "notFound" -> "introuvable dans Drive, ou accès retiré : il ne compte plus comme copie."
        else -> e.userMessage
    }

    private fun checked(id: String) = accepted(read(id))

    private fun accepted(file: SentFile): SentFile {
        file.refusal?.let { throw refused(it) }
        if (file.trashed) {
            onGone(file.id, file.sha256)
            throw refused("déjà dans la corbeille de Drive.")
        }
        return file
    }

    private fun read(id: String): SentFile {
        val json = try {
            call(id, { addQueryParameter("fields", FIELDS) }) { get() }
        } catch (e: DriveException) {
            // Demandé une seconde fois : un fichier tout juste envoyé peut être introuvable un instant.
            if (e.isNotFound && client.findItem(id) == null) onGone(id, null)
            throw e
        }
        fun allowed(key: String) = ((json["capabilities"] as? JsonObject)?.get(key) as? JsonPrimitive)?.booleanOrNull
        val shared = json.text("driveId") != null
        return SentFile(
            id = json.text("id") ?: throw unreadable(),
            name = json.text("name").orEmpty(),
            sha256 = json.text("sha256Checksum")?.lowercase(),
            driveId = json.text("driveId"),
            parents = (json["parents"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            origin = (json["appProperties"] as? JsonObject)?.text(DriveClient.ORIGIN_KEY),
            refusal = when {
                json.text("mimeType") == DriveClient.FOLDER_TYPE -> "c'est un dossier. Ouvrez Google Drive pour le modifier."
                !json.isSent() -> "pas envoyé par l'appli. Ouvrez Google Drive pour le modifier."
                else -> null
            },
            trashed = (json["trashed"] as? JsonPrimitive)?.booleanOrNull == true,
            // Droit non précisé : essayer. Drive refusera de lui-même si besoin.
            canRename = allowed("canRename") != false,
            canMove = !shared || allowed("canMoveItemWithinDrive") != false,
            canTrash = allowed("canTrash") != false,
        )
    }

    private fun patch(id: String, change: JsonObject, query: HttpUrl.Builder.() -> Unit = {}) {
        call(id, {
            addQueryParameter("fields", "id")
            query()
        }) { patch(change.toString().toRequestBody(DriveClient.JSON)) }
    }

    /** [id] null : liste de fichiers. */
    private fun call(id: String?, query: HttpUrl.Builder.() -> Unit, prepare: Request.Builder.() -> Unit): JsonObject {
        require(id == null || ITEM_ID.matches(id)) { "Identifiant incorrect" }
        val url = baseUrl.newBuilder().addPathSegments("drive/v3/files").apply { if (id != null) addPathSegment(id) }
            .addQueryParameter("supportsAllDrives", "true").apply(query).build()
        return withFreshToken(tokens) { token ->
            http().newCall(Request.Builder().url(url).apply(prepare).authorize(token, baseUrl)).execute().use { response ->
                val body = response.readText()
                if (!response.isSuccessful) throw response.toDriveException(body)
                parseObject(body) ?: throw unreadable()
            }
        }
    }

    private fun refused(message: String) = DriveException(DriveErrorKind.ACTION_REQUIRED, "refusedByApp", message)

    companion object {
        private const val MANAGER_NEEDED = "Dans un Drive partagé, il faut être « Gestionnaire de contenu »."
        private val ITEM_ID = Regex("[A-Za-z0-9_-]{1,200}")
        private val EXTENSION = Regex("\\.[A-Za-z0-9]{1,8}$")
        private const val FIELDS = "id,name,mimeType,driveId,parents,sha256Checksum,trashed,appProperties," +
            "capabilities(canRename,canTrash,canMoveItemWithinDrive)"

        internal fun keepExtension(name: String, original: String): String {
            val extension = EXTENSION.find(original)?.value.orEmpty()
            val clean = cleanText(if (name.endsWith(extension, ignoreCase = true)) name.dropLast(extension.length) else name)
            if (clean.isEmpty()) throw DriveException(DriveErrorKind.ACTION_REQUIRED, "refusedByApp", "Donnez un nom au fichier.")
            return clean + extension
        }

        /** Adresse à ouvrir dans l'appli Google Drive, pour tout ce que l'appli ne fait pas. */
        fun webAddress(id: String, isFolder: Boolean): String =
            if (isFolder) "https://drive.google.com/drive/folders/$id" else "https://drive.google.com/file/d/$id/view"
    }
}
