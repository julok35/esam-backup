// Ce qui a été lu sur les trois supports, rangé pour retrouver vite un même fichier de l'un à l'autre.
package fr.julok.esamsauvegarde.core.presence

import fr.julok.esamsauvegarde.core.copy.VolumeRules
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.index.DEFAULT_MTIME_TOLERANCE_MS
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.index.canComeFrom
import fr.julok.esamsauvegarde.core.index.lookAlikes
import fr.julok.esamsauvegarde.core.index.sameMtime
import fr.julok.esamsauvegarde.core.index.storedPaths
import fr.julok.esamsauvegarde.core.storage.StorageException

/** Fichiers de la carte. */
class CardFiles(val files: List<ImportCandidate>) {
    private val byNameAndSize by lazy { files.groupBy { it.name to it.size } }

    fun hasSimilar(name: String, size: Long) = (name to size) in byNameAndSize

    /** Plusieurs fichiers de la carte se ressemblent, et trop peu de contenus sont connus pour dire lequel est sauvegardé. */
    fun isAmbiguous(file: SeenFile, index: MediaIndex): Boolean {
        val group = byNameAndSize[file.name to file.size].orEmpty()
        return group.size > 1 && lookAlikes(index, group).any { it.relativePath == file.path }
    }

    /** Mêmes nom, taille et date que le fichier dont l'empreinte est connue, et même chemin s'il a été noté. */
    fun hasOriginalOf(entry: IndexEntry) = byNameAndSize[entry.name to entry.size].orEmpty()
        .any { it.mtime > 0 && sameMtime(it.mtime, entry.mtime, DEFAULT_MTIME_TOLERANCE_MS) && entry.canComeFrom(it.relativePath, it.mtime) }
}

/**
 * SSD vu à travers son index. [sizeAt] : taille du fichier réellement présent à ce chemin depuis le
 * dossier ESAM, ou null s'il n'y est pas. Lève StorageException si le SSD ne répond plus.
 * [indexLost] : l'index existe mais ne se lit pas. Il semble vide, sans prouver que rien n'a été copié.
 * [sentBefore] : empreintes déjà confirmées par Drive, d'après les fiches des cartes. Null si elles ne se lisent pas.
 */
class SsdFiles(
    val index: MediaIndex, val indexLost: Boolean = false, val sentBefore: Set<String>? = emptySet(), private val sizeAt: (String) -> Long?,
) {
    private val byPath by lazy { index.entries.associateBy { VolumeRules.foldName(storedPaths(it).first()) } }

    /** [path] : premier morceau, si la vidéo est découpée. */
    fun entryAt(path: String): IndexEntry? = byPath[VolumeRules.foldName(path)]

    /** Vrai si la copie est toujours là, en entier. Null si le SSD ne répond pas. */
    fun holds(entry: IndexEntry): Boolean? = try {
        val sizes = storedPaths(entry).map(sizeAt)
        null !in sizes && sizes.sumOf { it ?: 0 } == entry.size
    } catch (_: StorageException) {
        null
    }

    /** Avec les copies terminées depuis la lecture du SSD, que [sizeAt] ne connaît pas encore. */
    fun with(saved: List<IndexEntry>): SsdFiles {
        if (saved.isEmpty()) return this
        val fresh = saved.associate { VolumeRules.foldName(it.path) to it.size }
        return SsdFiles(MediaIndex(index.entries + saved), indexLost, sentBefore) { fresh[VolumeRules.foldName(it)] ?: sizeAt(it) }
    }
}

/** Fichiers de Drive visibles par l'appli : avec `drive.file`, ceux qu'elle a envoyés ou qu'on lui a désignés. */
class DriveFiles(val items: List<DriveItem>) {
    private val files = items.filterNot { it.isFolder }
    private val bySha by lazy { files.filter { it.sha256 != null && !it.isSetAside }.groupBy { it.sha256 } }
    private val byNameAndSize by lazy { files.groupBy { it.name to it.size } }

    fun hasContent(sha256: String, size: Long) = bySha[sha256].orEmpty().any { it.size == size }

    /** Un fichier du même nom, ou une copie écartée de cette taille : il a pu être envoyé, et n'est donc pas « pas encore envoyé ». */
    fun mayHaveReceived(name: String, size: Long) = similar(name, size).isNotEmpty() || files.any { it.isSetAside && it.size == size }

    fun similar(name: String, size: Long): List<DriveItem> = byNameAndSize[name to size].orEmpty()
}

/** Null : support pas encore lu, débranché ou injoignable. */
data class Inventory(val card: CardFiles? = null, val ssd: SsdFiles? = null, val drive: DriveFiles? = null)
