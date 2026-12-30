package fr.julok.esamsauvegarde.drive

import android.content.Context
import android.util.AtomicFile
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.drive.UploadStateStore
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Fichier de texte du stockage privé, remplacé en entier ou pas du tout. */
private class PrivateFile(context: Context, name: String) {
    private val file = AtomicFile(File(File(context.noBackupFilesDir, "drive").apply { mkdirs() }, name))

    @Synchronized
    fun read(): String? = try {
        file.readFully().decodeToString()
    } catch (_: FileNotFoundException) {
        null
    } catch (_: IOException) {
        null
    }

    @Synchronized
    fun write(text: String) {
        val stream = file.startWrite()
        try {
            stream.write(text.encodeToByteArray())
        } catch (e: IOException) {
            file.failWrite(stream)
            throw e
        }
        file.finishWrite(stream)
        // finishWrite ne signale pas un échec : seule une relecture le montre.
        if (read() != text) throw IOException("Écriture non confirmée")
    }

    @Synchronized
    fun delete() = file.delete()
}

/** État de l'envoi en cours ou à reprendre. */
class UploadStateFile private constructor(context: Context) : UploadStateStore {
    private val file = PrivateFile(context, "envoi.json")
    private val mutable = MutableStateFlow(file.read()?.let(UploadState::fromJson))
    val state: StateFlow<UploadState?> = mutable.asStateFlow()

    override fun load(): UploadState? = mutable.value

    @Synchronized
    override fun save(state: UploadState) {
        file.write(state.toJson())
        mutable.value = state
    }

    @Synchronized
    override fun clear() {
        file.delete()
        mutable.value = null
    }

    companion object {
        @Volatile private var instance: UploadStateFile? = null

        fun get(context: Context): UploadStateFile = instance ?: synchronized(this) {
            instance ?: UploadStateFile(context.applicationContext).also { instance = it }
        }
    }
}

enum class CheckStatus { TODO, OK, FAILED }

/** Résultat d'une des quatre vérifications de la section 8 du cahier des charges. */
data class Check(val status: CheckStatus = CheckStatus.TODO, val detail: String = "")

data class DriveFolder(val id: String, val name: String, val driveId: String?)

data class ChosenFile(val uri: String, val name: String, val mimeType: String, val size: Long)

private const val MAX_RECENTS = 5

internal const val RENEWAL_FAILED = "échec:"

data class DriveSettings(
    /** Compte choisi. Reste sur le téléphone, jamais dans le journal. */
    val email: String? = null,
    val consentAtMs: Long? = null,
    val folder: DriveFolder? = null,
    /** Dossiers désignés avant [folder] avec le même compte, du plus récent au plus ancien. */
    val olderFolders: List<DriveFolder> = emptyList(),
    val testFolder: DriveFolder? = null,
    val file: ChosenFile? = null,
    val foldersAccepted: Check = Check(),
    val inSharedDrive: Check = Check(),
    val lastsSevenDays: Check = Check(),
    val renewsAlone: Check = Check(),
    /**
     * Envoi pendant lequel un jeton a été renouvelé écran éteint. Précédé de [RENEWAL_FAILED] si
     * Google a demandé une action : cet envoi ne pourra plus jamais valider le point 4.
     */
    val renewedScreenOffRunId: String? = null,
    /** Dossiers gardés par Julok, dont ceux créés par un autre bénévole et désignés une fois. */
    val favorites: List<DriveFolder> = emptyList(),
    /** Derniers dossiers ouverts, le plus récent d'abord. */
    val recents: List<DriveFolder> = emptyList(),
) {
    /**
     * Dossier où ranger une intervention de cette année : celui de son année s'il a déjà été désigné, même
     * si un autre l'a remplacé depuis. À défaut le dossier actuel : un envoi mal rangé vaut mieux que pas d'envoi.
     */
    fun folderFor(year: Int): DriveFolder? =
        (listOfNotNull(folder) + olderFolders).firstOrNull { it.name.trim() == year.toString() } ?: folder

    /** Remplace le dossier de l'année sans oublier les précédents. */
    fun choosing(next: DriveFolder): DriveSettings = copy(
        folder = next,
        olderFolders = (listOfNotNull(folder) + olderFolders).distinctBy { it.id }.filter { it.id != next.id },
    )

    fun withRecent(folder: DriveFolder) =
        if (folder.id == this.folder?.id) this else copy(recents = (listOf(folder) + recents.filter { it.id != folder.id }).take(MAX_RECENTS))

    /** Remplace aussi l'ancien nom d'un dossier déjà en favori. */
    fun withFavorite(folder: DriveFolder) = copy(favorites = favorites.filter { it.id != folder.id } + folder)

    fun withoutFavorite(id: String) = copy(favorites = favorites.filter { it.id != id })

    /** Oublie un ancien dossier qui ne reçoit plus rien : il reviendrait sinon pour les interventions de son année. */
    fun forgetting(id: String): DriveSettings = copy(olderFolders = olderFolders.filter { it.id != id })

    override fun toString() = "DriveSettings(connecté=${email != null})"
}

class DriveSettingsStore private constructor(context: Context) {
    private val file = PrivateFile(context, "reglages.json")
    private val mutable = MutableStateFlow(file.read()?.let(::decode) ?: DriveSettings())
    val settings: StateFlow<DriveSettings> = mutable.asStateFlow()

    @Synchronized
    fun update(change: (DriveSettings) -> DriveSettings) {
        val next = change(mutable.value)
        file.write(encode(next))
        mutable.value = next
    }

    private fun encode(settings: DriveSettings): String = JSONObject().apply {
        put("email", settings.email)
        put("consentAtMs", settings.consentAtMs)
        put("folder", settings.folder?.let(::encodeFolder))
        put("olderFolders", JSONArray(settings.olderFolders.map(::encodeFolder)))
        put("testFolder", settings.testFolder?.let(::encodeFolder))
        put(
            "file",
            settings.file?.let {
                JSONObject().put("uri", it.uri).put("name", it.name).put("mimeType", it.mimeType).put("size", it.size)
            },
        )
        put("foldersAccepted", encodeCheck(settings.foldersAccepted))
        put("inSharedDrive", encodeCheck(settings.inSharedDrive))
        put("lastsSevenDays", encodeCheck(settings.lastsSevenDays))
        put("renewsAlone", encodeCheck(settings.renewsAlone))
        put("renewedScreenOffRunId", settings.renewedScreenOffRunId)
        put("favorites", JSONArray(settings.favorites.map(::encodeFolder)))
        put("recents", JSONArray(settings.recents.map(::encodeFolder)))
    }.toString()

    private fun decode(text: String): DriveSettings? = try {
        val json = JSONObject(text)
        DriveSettings(
            email = json.textOrNull("email"),
            consentAtMs = if (json.has("consentAtMs")) json.getLong("consentAtMs") else null,
            folder = json.optJSONObject("folder")?.let(::decodeFolder),
            // Absent des réglages d'une version plus ancienne.
            olderFolders = json.optJSONArray("olderFolders")?.let { list ->
                List(list.length()) { decodeFolder(list.getJSONObject(it)) }
            }.orEmpty(),
            testFolder = json.optJSONObject("testFolder")?.let(::decodeFolder),
            file = json.optJSONObject("file")?.let {
                ChosenFile(it.getString("uri"), it.getString("name"), it.getString("mimeType"), it.getLong("size"))
            },
            foldersAccepted = decodeCheck(json.optJSONObject("foldersAccepted")),
            inSharedDrive = decodeCheck(json.optJSONObject("inSharedDrive")),
            lastsSevenDays = decodeCheck(json.optJSONObject("lastsSevenDays")),
            renewsAlone = decodeCheck(json.optJSONObject("renewsAlone")),
            renewedScreenOffRunId = json.textOrNull("renewedScreenOffRunId"),
            favorites = decodeFolders(json.optJSONArray("favorites")),
            recents = decodeFolders(json.optJSONArray("recents")),
        )
    } catch (_: JSONException) {
        null
    }

    private fun encodeFolder(folder: DriveFolder) =
        JSONObject().put("id", folder.id).put("name", folder.name).put("driveId", folder.driveId)

    private fun decodeFolder(json: JSONObject) =
        DriveFolder(json.getString("id"), json.getString("name"), json.textOrNull("driveId"))

    private fun decodeFolders(json: JSONArray?) = List(json?.length() ?: 0) { decodeFolder(checkNotNull(json).getJSONObject(it)) }

    private fun encodeCheck(check: Check) = JSONObject().put("status", check.status.name).put("detail", check.detail)

    private fun decodeCheck(json: JSONObject?): Check {
        val status = CheckStatus.entries.firstOrNull { it.name == json?.optString("status") } ?: return Check()
        return Check(status, json?.optString("detail").orEmpty())
    }

    private fun JSONObject.textOrNull(key: String): String? = if (isNull(key)) null else getString(key)

    companion object {
        @Volatile private var instance: DriveSettingsStore? = null

        fun get(context: Context): DriveSettingsStore = instance ?: synchronized(this) {
            instance ?: DriveSettingsStore(context.applicationContext).also { instance = it }
        }
    }
}
