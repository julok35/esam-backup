package fr.julok.esamsauvegarde.core.drive

import java.io.IOException
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Tout ce qu'il faut pour reprendre un envoi après l'arrêt de l'appli. Contient l'adresse de
 * session, qui permet d'écrire dans Drive sans autre preuve : stockage privé seulement, jamais
 * dans le journal.
 */
data class UploadState(
    val runId: String,
    /** Adresse du fichier du SSD, dans la forme utile à l'appli. */
    val sourceUri: String,
    val name: String,
    val mimeType: String,
    val parentId: String,
    val startedAtMs: Long,
    /** Durée minimale visée, ou zéro pour envoyer au plus vite. */
    val minDurationMs: Long = 0,
    val allowMobileData: Boolean = false,
    /** Taille et date du fichier au calcul de [sha256]. */
    val size: Long? = null,
    val lastModified: Long? = null,
    val sha256: String? = null,
    /**
     * Empreinte calculée à la copie de la carte, ou null si le fichier ne vient pas d'une sauvegarde. Un autre
     * contenu n'est jamais envoyé à sa place : il passerait pour la deuxième copie du fichier de la carte.
     */
    val expectedSha256: String? = null,
    /** Marque posée sur le fichier dans Drive, pour retrouver un envoi dont la réponse s'est perdue. */
    val attemptId: String = newAttemptId(),
    val sessionUri: String? = null,
    /** Dernier octet confirmé par Drive, jamais une estimation. */
    val confirmedBytes: Long = 0,
    /** Connu une fois l'envoi terminé : il ne reste qu'à vérifier. */
    val fileId: String? = null,
    /** Fichiers faux restés dans Drive sous un vrai nom, parce que Google a refusé de les renommer. */
    val damaged: List<DamagedCopy> = emptyList(),
) {
    /** Même fichier, envoi à refaire depuis le début. */
    fun restarted() =
        copy(attemptId = newAttemptId(), sessionUri = null, confirmedBytes = 0, fileId = null, sha256 = null)

    /** Même fichier, déjà lu, à envoyer dans un autre dossier : plus rien ne doit suivre l'envoi d'avant. */
    fun redirected() = restarted().copy(sha256 = sha256)

    /**
     * L'avancement de [sending], sans rien perdre de ce que la file sait par ailleurs : l'empreinte de la carte, les
     * exemplaires abîmés, la date. Elle a pu l'apprendre après le départ de cet envoi, qui ne le connaît pas.
     */
    fun withProgressOf(sending: UploadState) = copy(
        parentId = sending.parentId, name = sending.name, size = sending.size, lastModified = sending.lastModified,
        sha256 = sending.sha256, attemptId = sending.attemptId, sessionUri = sending.sessionUri,
        confirmedBytes = sending.confirmedBytes, fileId = sending.fileId,
    )

    /** Vrai si le contenu lu sur le SSD n'est pas celui de la carte. */
    val differsFromCard: Boolean get() = expectedSha256 != null && sha256 != null && expectedSha256 != sha256

    override fun toString() =
        "UploadState(taille=$size, confirmé=$confirmedBytes, session=${sessionUri != null}, terminé=${fileId != null})"

    fun toJson(): String = buildJsonObject {
        put("version", VERSION)
        put("runId", runId)
        put("sourceUri", sourceUri)
        put("name", name)
        put("mimeType", mimeType)
        put("parentId", parentId)
        put("startedAtMs", startedAtMs)
        put("minDurationMs", minDurationMs)
        put("allowMobileData", allowMobileData)
        put("size", size)
        put("lastModified", lastModified)
        put("sha256", sha256)
        put("expectedSha256", expectedSha256)
        put("attemptId", attemptId)
        put("sessionUri", sessionUri)
        put("confirmedBytes", confirmedBytes)
        put("fileId", fileId)
        if (damaged.isNotEmpty()) {
            putJsonArray("damaged") { damaged.forEach { addJsonObject { put("id", it.id); put("name", it.name) } } }
        }
    }.toString()

    companion object {
        private const val VERSION = 1L

        fun newAttemptId(): String = UUID.randomUUID().toString()

        /** Null si le texte est abîmé ou d'une autre version. */
        fun fromJson(text: String): UploadState? {
            val json = parseObject(text) ?: return null
            fun number(key: String) = (json[key] as? JsonPrimitive)?.longOrNull
            if (number("version") != VERSION) return null
            return UploadState(
                runId = json.text("runId") ?: return null,
                sourceUri = json.text("sourceUri") ?: return null,
                name = json.text("name") ?: return null,
                mimeType = json.text("mimeType") ?: return null,
                parentId = json.text("parentId") ?: return null,
                startedAtMs = number("startedAtMs") ?: return null,
                minDurationMs = number("minDurationMs") ?: 0,
                allowMobileData = (json["allowMobileData"] as? JsonPrimitive)?.booleanOrNull ?: false,
                size = number("size"),
                lastModified = number("lastModified"),
                sha256 = json.text("sha256"),
                expectedSha256 = json.text("expectedSha256"),
                attemptId = json.text("attemptId") ?: return null,
                sessionUri = json.text("sessionUri"),
                confirmedBytes = number("confirmedBytes") ?: 0,
                fileId = json.text("fileId"),
                damaged = (json["damaged"] as? JsonArray).orEmpty().mapNotNull {
                    val copy = it as? JsonObject ?: return@mapNotNull null
                    DamagedCopy(copy.text("id") ?: return@mapNotNull null, copy.text("name") ?: return@mapNotNull null)
                },
            )
        }
    }
}

/** Fichier de Drive au contenu faux, qui porte encore le nom [name]. */
data class DamagedCopy(val id: String, val name: String)

/** [save] doit être atomique et durable, ou lever [IOException]. */
interface UploadStateStore {
    fun load(): UploadState?

    @Throws(IOException::class)
    fun save(state: UploadState)

    fun clear()
}
