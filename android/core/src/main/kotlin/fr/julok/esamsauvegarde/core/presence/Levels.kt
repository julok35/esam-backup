// Contenu d'un dossier de la carte, du SSD ou de Drive, sous une forme commune pour l'écran.
package fr.julok.esamsauvegarde.core.presence

import fr.julok.esamsauvegarde.core.copy.VolumeRules
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.queue.SendPlan
import fr.julok.esamsauvegarde.core.queue.SplitFiles
import java.util.Locale

/** Dossier à ouvrir. [key] : chemin, adresse ou identifiant, jamais affiché. */
data class SeenFolder(val key: String, val name: String) {
    override fun toString() = "SeenFolder"
}

data class Level(val folders: List<SeenFolder> = emptyList(), val files: List<SeenFile> = emptyList()) {
    internal fun sorted() = Level(folders.sortedBy { it.name.lowercase(Locale.ROOT) }, files.sortedBy { it.name.lowercase(Locale.ROOT) })
}

private const val SYSTEM_FOLDER = "_systeme"
private const val ESAM_FOLDER = "ESAM"

/** [folder] : chemin depuis la racine de la carte, vide pour la racine. */
fun cardLevel(card: List<ImportCandidate>, folder: String): Level {
    val prefix = if (folder.isEmpty()) "" else "$folder/"
    val (files, deeper) = card.filter { it.relativePath.startsWith(prefix) }
        .partition { '/' !in it.relativePath.substring(prefix.length) }
    return Level(
        deeper.map { it.relativePath.substring(prefix.length).substringBefore('/') }.distinct().map { SeenFolder(prefix + it, it) },
        files.map { SeenFile(Place.CARD, it.relativePath, it.name, it.size, it.mtime, it.relativePath) },
    ).sorted()
}

/**
 * Chemin depuis le dossier ESAM, ou null pour un dossier du SSD qui n'est pas dedans. [names] : dossiers
 * ouverts depuis la racine choisie. [rootIsEsam] : cette racine est déjà le dossier ESAM.
 */
fun pathInEsam(names: List<String>, rootIsEsam: Boolean): String? = when {
    rootIsEsam -> names.joinToString("/")
    names.isNotEmpty() && VolumeRules.sameName(names.first(), ESAM_FOLDER) -> names.drop(1).joinToString("/")
    else -> null
}

/** [entries] : contenu du dossier du SSD. Une vidéo découpée par l'appli web compte pour un seul fichier. */
fun ssdLevel(entries: List<LocalEntry>, pathInEsam: String?): Level {
    val (folders, files) = entries.filterNot { SendPlan.isIgnored(it.name) }.partition { it.isFolder }
    return Level(
        // Dossier de travail de l'appli : aucun média dedans.
        folders.filterNot { it.name == SYSTEM_FOLDER && pathInEsam == "" }.map { SeenFolder(it.id, it.name) },
        SplitFiles.group(files).map { group ->
            val first = group.parts.first()
            SeenFile(
                Place.SSD, first.id, group.name, group.parts.sumOf { it.size }, group.parts.mapNotNull { it.lastModified }.maxOrNull(),
                pathInEsam?.let { if (it.isEmpty()) first.name else "$it/${first.name}" },
                parts = group.parts.size,
            )
        },
    ).sorted()
}

/** [items] : tout ce que l'appli voit dans Drive. */
fun driveLevel(items: List<DriveItem>, folderId: String): Level {
    val (folders, files) = items.filter { folderId in it.parents }.partition { it.isFolder }
    return Level(
        folders.map { SeenFolder(it.id, it.name) },
        // Un document Google n'a ni taille ni empreinte : ce n'est pas un rush.
        files.filter { it.size != null }.map { SeenFile(Place.DRIVE, it.id, it.name, it.size ?: 0, sha256 = it.sha256) },
    ).sorted()
}
