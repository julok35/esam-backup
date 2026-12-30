package fr.julok.esamsauvegarde.send

import android.content.Context
import android.database.SQLException
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.LooseCopy
import fr.julok.esamsauvegarde.core.queue.PastArrival
import fr.julok.esamsauvegarde.core.queue.QueueBatch
import fr.julok.esamsauvegarde.core.queue.QueueFolder
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueuePersistence
import fr.julok.esamsauvegarde.core.queue.QueueSettings
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.queue.SplitFiles
import fr.julok.esamsauvegarde.core.queue.UploadQueue
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

@Entity(tableName = "batches")
data class BatchRow(@PrimaryKey val id: Long, val title: String, val createdAtMs: Long)

@Entity(tableName = "folders")
data class FolderRow(@PrimaryKey val id: Long, val parentId: Long?, val name: String, val driveId: String?)

@Entity(tableName = "items")
data class ItemRow(
    @PrimaryKey val id: Long,
    val batchId: Long,
    val folderId: Long,
    val name: String,
    val location: String,
    /** Morceaux du fichier, en JSON. */
    val parts: String,
    val size: Long,
    /** Avancement complet de l'envoi, en JSON. Donne accès à Drive : jamais dans un journal. */
    val upload: String,
    val status: String,
    val attempts: Int,
    val retryAtMs: Long,
    val problem: String?,
    val lastPassDone: Boolean,
)

@Entity(tableName = "settings")
data class SettingsRow(
    /**
     * 0 : les réglages. 1 : les exemplaires de [LooseCopy], en JSON dans [blockedBy]. Une ligne de plus dans une table déjà
     * là : la base installée s'ouvre telle quelle, sans migration.
     */
    @PrimaryKey val id: Int,
    val allowMobileData: Boolean,
    val paused: Boolean,
    val runId: String?,
    val blockedBy: String?,
)

/** Voir [PastArrival]. Donne accès à Drive : jamais dans un journal. */
@Entity(tableName = "past", primaryKeys = ["sha256", "fileId", "folders"])
data class PastRow(
    val sha256: String,
    /** Vide si Drive avait déjà ce contenu. */
    val fileId: String,
    /** Identifiants des dossiers, séparés par une espace. */
    val folders: String,
)

@Dao
abstract class QueueDao {
    @Query("SELECT * FROM batches ORDER BY id") abstract fun batches(): List<BatchRow>
    @Query("SELECT * FROM folders ORDER BY id") abstract fun folders(): List<FolderRow>
    @Query("SELECT * FROM items ORDER BY id") abstract fun items(): List<ItemRow>
    @Query("SELECT * FROM settings WHERE id = :id") abstract fun settings(id: Int): SettingsRow?

    @Query("SELECT * FROM past") abstract fun past(): List<PastRow>

    @Insert abstract fun insertBatch(row: BatchRow)
    @Insert abstract fun insertFolders(rows: List<FolderRow>)
    @Insert abstract fun insertItems(rows: List<ItemRow>)
    @Update abstract fun updateItems(rows: List<ItemRow>)
    @Update abstract fun updateFolder(row: FolderRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract fun saveSettings(row: SettingsRow)

    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract fun insertPast(rows: List<PastRow>)
    @Delete abstract fun deletePast(rows: List<PastRow>)

    @Query("DELETE FROM items WHERE id = :id") abstract fun deleteItem(id: Long)
    @Query("DELETE FROM items") abstract fun deleteItems()
    @Query("DELETE FROM folders") abstract fun deleteFolders()
    @Query("DELETE FROM batches") abstract fun deleteBatches()
    @Query("DELETE FROM settings WHERE id = 0") abstract fun deleteSettings()

    @Transaction
    open fun add(batch: BatchRow?, folders: List<FolderRow>, items: List<ItemRow>, changed: List<ItemRow>, removed: Set<Long>) {
        if (batch != null) insertBatch(batch)
        insertFolders(folders)
        insertItems(items)
        updateItems(changed)
        removed.forEach(::deleteItem)
    }

    @Transaction
    open fun remove(ids: Set<Long>, kept: List<PastRow>) {
        insertPast(kept)
        ids.forEach(::deleteItem)
    }

    @Transaction
    open fun lose(ids: Set<Long>, past: List<PastRow>) {
        deletePast(past)
        ids.forEach(::deleteItem)
    }

    @Transaction
    open fun relocate(folders: List<FolderRow>, changed: List<ItemRow>, before: List<PastRow>, after: List<PastRow>) {
        insertFolders(folders)
        updateItems(changed)
        deletePast(before)
        insertPast(after)
    }

    @Transaction
    open fun clear(kept: List<PastRow>) {
        insertPast(kept)
        deleteItems()
        deleteFolders()
        deleteBatches()
        deleteSettings()
    }
}

@Database(
    entities = [BatchRow::class, FolderRow::class, ItemRow::class, SettingsRow::class, PastRow::class], version = 2, exportSchema = false,
)
abstract class QueueDatabase : RoomDatabase() {
    abstract fun queue(): QueueDao
}

/** Téléphone plein, le plus souvent. Rien à voir avec le réseau. */
internal class QueueNotSavedException(cause: Throwable) : IOException("File non enregistrée", cause)

/** File d'envoi en base, dans le stockage privé et hors de toute sauvegarde d'Android. */
private class RoomPersistence(private val dao: QueueDao) : QueuePersistence {
    override fun load(): QueueSnapshot {
        val batches = dao.batches().map { QueueBatch(it.id, it.title, it.createdAtMs) }
        val folders = dao.folders().map { QueueFolder(it.id, it.parentId, it.name, it.driveId) }
        val settings = dao.settings(0)?.let { QueueSettings(it.allowMobileData, it.paused, it.runId, it.blockedBy) }
        return QueueSnapshot(
            batches, folders, dao.items().map { it.toItem() }, settings ?: QueueSettings(),
            past = dao.past().mapTo(HashSet()) { row -> PastArrival(row.sha256, row.fileId.ifEmpty { null }, row.folders.split(' ').filter { it.isNotEmpty() }) },
            loose = LooseCopy.fromJson(dao.settings(1)?.blockedBy.orEmpty()),
        )
    }

    override fun add(
        batch: QueueBatch?, folders: List<QueueFolder>, items: List<QueueItem>, changed: List<QueueItem>, removed: Set<Long>,
    ) = saving {
        dao.add(
            batch?.let { BatchRow(it.id, it.title, it.createdAtMs) }, folders.map { it.toRow() }, items.map { it.toRow() },
            changed.map { it.toRow() }, removed,
        )
    }

    override fun save(items: List<QueueItem>) = saving { dao.updateItems(items.map { it.toRow() }) }
    override fun save(folder: QueueFolder) = saving { dao.updateFolder(folder.toRow()) }
    override fun save(settings: QueueSettings) = saving {
        dao.saveSettings(SettingsRow(0, settings.allowMobileData, settings.paused, settings.runId, settings.blockedBy))
    }

    override fun saveLoose(copies: List<LooseCopy>) = saving {
        dao.saveSettings(SettingsRow(1, allowMobileData = false, paused = false, runId = null, blockedBy = LooseCopy.toJson(copies)))
    }

    override fun remove(itemIds: Set<Long>, kept: Set<PastArrival>) = saving { dao.remove(itemIds, kept.map { it.toRow() }) }
    override fun lose(itemIds: Set<Long>, past: Set<PastArrival>) = saving { dao.lose(itemIds, past.map { it.toRow() }) }
    override fun relocate(folders: List<QueueFolder>, changed: List<QueueItem>, before: Set<PastArrival>, after: Set<PastArrival>) =
        saving { dao.relocate(folders.map { it.toRow() }, changed.map { it.toRow() }, before.map { it.toRow() }, after.map { it.toRow() }) }
    override fun clear(kept: Set<PastArrival>) = saving { dao.clear(kept.map { it.toRow() }) }

    private fun PastArrival.toRow() = PastRow(sha256, fileId.orEmpty(), folders.joinToString(" "))

    private fun saving(action: () -> Unit) = try {
        action()
    } catch (e: SQLException) {
        throw QueueNotSavedException(e)
    }

    private fun QueueFolder.toRow() = FolderRow(id, parentId, name, driveId)

    private fun QueueItem.toRow() = ItemRow(
        id, batchId, folderId, name, location,
        JSONArray().apply { parts.forEach { put(JSONObject().put("uri", it.uri).put("size", it.size)) } }.toString(),
        size, upload.toJson(), status.name, attempts, retryAtMs, problem, lastPassDone,
    )

    /**
     * Une ligne illisible n'empêche pas les autres de partir, mais reste dans la file, en échec : retirée sans rien
     * dire, son fichier manquerait dans Drive et l'envoi serait annoncé complet.
     */
    private fun ItemRow.toItem(): QueueItem {
        val readParts = try {
            val list = JSONArray(parts)
            List(list.length()) { list.getJSONObject(it).let { part -> SourcePart(part.getString("uri"), part.getLong("size")) } }
        } catch (_: JSONException) {
            emptyList()
        }
        val readUpload = UploadState.fromJson(upload)
        val readStatus = ItemStatus.entries.firstOrNull { it.name == status }
        if (readParts.isNotEmpty() && readUpload != null && readStatus != null) {
            return QueueItem(
                id, batchId, folderId, name, location, readParts, size, readUpload, readStatus, attempts, retryAtMs, problem, lastPassDone,
            )
        }
        val known = readParts.ifEmpty { listOf(SourcePart("illisible:$id", size)) }
        val state = readUpload ?: UploadState(
            runId = "", sourceUri = known.first().uri, name = name, mimeType = SplitFiles.mimeType(name), parentId = "", startedAtMs = 0,
        )
        return QueueItem(
            id, batchId, folderId, name, location, known, size, state, ItemStatus.FAILED, attempts, 0, UNREADABLE_LINE, lastPassDone = true,
        )
    }
}

/** Début de la phrase d'une ligne abîmée, reconnue par [failureGroups]. */
internal const val UNREADABLE_LINE = "Cette ligne de la file ne se lit plus. Impossible de savoir si ce fichier est arrivé dans Drive."

internal fun openPersistence(context: Context, file: File): QueuePersistence =
    RoomPersistence(Room.databaseBuilder(context, QueueDatabase::class.java, file.absolutePath).addMigrations(REMEMBER_ARRIVALS).build().queue())

/** Une file commencée avec la version 0.8 ou avant est gardée telle quelle : seule la table des arrivées passées s'ajoute. */
private val REMEMBER_ARRIVALS = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(
        "CREATE TABLE IF NOT EXISTS `past` (`sha256` TEXT NOT NULL, `fileId` TEXT NOT NULL, `folders` TEXT NOT NULL, PRIMARY KEY(`sha256`, `fileId`, `folders`))",
    )
}

internal const val QUEUE_CLOSED = "La file d'envoi ne s'ouvre pas : rien ne part vers Drive. Gardez les cartes."

/** La file, une seule pour toute l'appli. */
internal object QueueStore {
    @Volatile private var instance: UploadQueue? = null

    /** File déjà ouverte, sans attendre. */
    val opened: UploadQueue? get() = instance

    /** Ouvre la base : hors du fil de l'écran. */
    fun get(context: Context): UploadQueue = instance ?: synchronized(this) {
        instance ?: run {
            val app = context.applicationContext
            UploadQueue(openPersistence(app, File(app.noBackupFilesDir, "envoi.db"))).also { instance = it }
        }
    }

    /**
     * Null si la file ne s'ouvre pas : téléphone plein, le plus souvent, ou base illisible. La copie vers le SSD s'en
     * passe, et l'appli reste ouverte. L'appel suivant réessaie.
     */
    fun getOrNull(context: Context): UploadQueue? = try {
        get(context)
    } catch (_: RuntimeException) {
        null
    }
}
