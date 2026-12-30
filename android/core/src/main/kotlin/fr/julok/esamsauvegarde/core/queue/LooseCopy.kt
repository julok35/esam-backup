package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.drive.DamagedCopy
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.SessionState
import fr.julok.esamsauvegarde.core.drive.UploadCancelledException
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.drive.parseObject
import fr.julok.esamsauvegarde.core.drive.text
import fr.julok.esamsauvegarde.core.journal.Journal
import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Envoi commencé dont la ligne est retirée, ou part vers un autre dossier. Drive a pu tout recevoir quand même, avec des
 * octets faux et un vrai nom : la file s'en souvient jusqu'à ce que ce soit tranché. Ne compte pour aucune carte.
 */
data class LooseCopy(
    val upload: UploadState,
    /** Vrai : contenu faux, et Google a refusé de le renommer. Faux : pas encore contrôlé. */
    val isWrong: Boolean = false,
) {
    fun isSameAs(other: UploadState) =
        upload.attemptId == other.attemptId || upload.fileId != null && upload.fileId == other.fileId

    val asDamaged: DamagedCopy? get() = upload.fileId?.let { DamagedCopy(it, upload.name) }

    // L'adresse de l'envoi ne doit pas finir dans un journal.
    override fun toString() = "LooseCopy(faux=$isWrong)"

    companion object {
        /** Contient des adresses d'envoi : stockage privé seulement. */
        fun toJson(copies: List<LooseCopy>): String = buildJsonObject {
            putJsonArray("copies") { copies.forEach { addJsonObject { put("upload", it.upload.toJson()); put("wrong", it.isWrong) } } }
        }.toString()

        /** Une ligne illisible est ignorée : elle n'empêche pas la file de s'ouvrir. */
        fun fromJson(text: String): List<LooseCopy> = (parseObject(text)?.get("copies") as? JsonArray).orEmpty().mapNotNull {
            val copy = it as? JsonObject ?: return@mapNotNull null
            LooseCopy(UploadState.fromJson(copy.text("upload") ?: return@mapNotNull null) ?: return@mapNotNull null, (copy["wrong"] as? JsonPrimitive)?.booleanOrNull ?: false)
        }
    }
}

/** Tranche le sort des [LooseCopy] en fin de file : le contenu est bon, ou il perd le nom du vrai. Rien n'est supprimé. */
internal class LooseCheck(
    private val queue: UploadQueue, private val client: DriveClient, private val destination: Destination, private val journal: Journal,
    private val waitMs: Long, private val pollMs: Long, private val clock: () -> Long,
) {
    /** [PARTIAL] : il manque des octets, peut-être encore en route. [ABSENT] : Drive ne connaît pas ce fichier, ou pas encore. */
    private enum class Answer { SETTLED, PARTIAL, ABSENT, UNKNOWN }

    /** Premier contrôle de chaque exemplaire : un retardataire n'hérite pas du délai déjà usé par un autre. */
    private val since = HashMap<String, Long>()
    private var nextAt = 0L

    /** Vrai s'il n'y a plus rien à attendre : tout est tranché, ou Drive a eu assez de temps pour répondre. */
    @Throws(IOException::class)
    fun isOver(): Boolean {
        val waiting = queue.state.value.loose.filterNot { it.isWrong }
        if (waiting.isEmpty()) return true
        if (clock() < nextAt) return false
        // Une seule mesure par exemplaire, prise avant la question : « oublié » et « fini » ne se contredisent jamais.
        val expired = HashSet<String>()
        for (copy in waiting) {
            val waited = clock() - since.getOrPut(copy.upload.attemptId, clock)
            if (waited >= waitMs) expired += copy.upload.attemptId
            val answer = try {
                check(copy)
            } catch (_: UploadCancelledException) {
                return false
            } catch (e: DriveException) {
                journal.log("loose_error", mapOf("reason" to e.reason, "code" to e.httpCode))
                Answer.UNKNOWN
            }
            val forgotten = when (answer) {
                Answer.SETTLED -> true
                Answer.PARTIAL -> waited >= minOf(waitMs, LAST_BYTES_MS)
                Answer.ABSENT -> waited >= waitMs
                Answer.UNKNOWN -> false
            }
            if (forgotten) queue.settled(copy.upload)
        }
        nextAt = clock() + pollMs
        return queue.state.value.loose.all { it.isWrong || it.upload.attemptId in expired }
    }

    private fun check(copy: LooseCopy): Answer {
        val found = try {
            find(copy.upload)
        } catch (e: UploadCancelledException) {
            throw e
        } catch (e: DriveException) {
            throw e
        } catch (_: IOException) {
            return Answer.UNKNOWN
        } ?: return Answer.SETTLED
        val (answer, id) = found
        if (id == null) return answer
        val upload = copy.upload.copy(fileId = id, sessionUri = null)
        if (upload != copy.upload) queue.leave(upload)
        val item = try {
            client.getItem(id)
        } catch (e: DriveException) {
            if (e.httpCode == 404) return Answer.ABSENT
            throw e
        } catch (e: UploadCancelledException) {
            throw e
        } catch (_: IOException) {
            return Answer.UNKNOWN
        }
        // Même à la corbeille : l'appli conseille d'en sortir un dossier d'arrivée, et ce fichier reviendrait avec lui.
        val wanted = upload.expectedSha256 ?: upload.sha256
        // Rien à quoi le comparer : ni bon ni faux, donc jamais renommé.
        if (wanted == null || upload.size == null) return Answer.UNKNOWN
        val differs = item.size != null && item.size != upload.size || item.sha256 != null && item.sha256 != wanted
        if (!differs) return if (item.sha256 == null) Answer.UNKNOWN else Answer.SETTLED
        val renamed = destination.setAside(DamagedCopy(id, upload.name))
        journal.log("loose_set_aside", mapOf("renamed" to renamed))
        if (!renamed) queue.leave(upload, isWrong = true)
        return if (renamed) Answer.SETTLED else Answer.UNKNOWN
    }

    /** Null si Drive ne créera jamais ce fichier. */
    private fun find(upload: UploadState): Pair<Answer, String?>? {
        upload.fileId?.let { return Answer.UNKNOWN to it }
        return when (val state = client.sessionState(upload.sessionUri ?: return null, upload.size ?: return null)) {
            is SessionState.Finished -> Answer.UNKNOWN to state.fileId
            SessionState.Partial -> if (upload.size == 0L) null else Answer.PARTIAL to null
            SessionState.Full -> Answer.UNKNOWN to null
            SessionState.Lost -> try {
                Answer.ABSENT to client.findUploaded(upload.attemptId, upload.parentId)?.id
            } catch (e: DriveException) {
                // Le dossier lui-même n'existe plus.
                if (e.httpCode != 404) throw e
                null
            }
        }
    }

    private companion object {
        /** Une connexion coupée livre ses derniers octets en quelques secondes : inutile de retenir la fin d'envoi plus longtemps. */
        const val LAST_BYTES_MS = 60_000L
    }
}
