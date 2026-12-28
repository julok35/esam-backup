package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.copy.TEMPORARY_SUFFIX

/** Élément d'un dossier du SSD. [id] : adresse utile à l'appli, jamais affichée. */
data class LocalEntry(
    val id: String,
    val name: String,
    val isFolder: Boolean,
    val size: Long = 0,
    val lastModified: Long? = null,
    val mimeType: String = "application/octet-stream",
) {
    override fun toString() = "LocalEntry(dossier=$isFolder)"
}

/** Ce que l'index du SSD sait d'un fichier. [parts] : nombre de morceaux attendus, si la vidéo est découpée. */
data class KnownFile(val sha256: String, val parts: Int? = null)

fun interface LocalFolders {
    /** Contenu direct d'un dossier, ou [fr.julok.esamsauvegarde.core.storage.StorageException]. */
    fun children(folderId: String): List<LocalEntry>
}

/** Que faire des dossiers choisis. */
enum class FolderMode {
    /** Recréer chaque dossier choisi, avec le même nom. Proposé d'office. */
    KEEP_FOLDER,

    /** Envoyer seulement son contenu dans le dossier d'arrivée. */
    CONTENTS_ONLY,
}

data class PlannedFile(
    /** Dossiers à recréer sous le dossier d'arrivée. */
    val path: List<String>,
    val name: String,
    val parts: List<SourcePart>,
    val size: Long,
    val lastModified: Long?,
    val mimeType: String,
    /** Empreinte déjà connue, par exemple calculée à la copie de la carte. */
    val sha256: String? = null,
) {
    /** Distingue deux fichiers de même nom dans la liste à cocher. */
    val key: String get() = parts.first().uri

    override fun toString() = "PlannedFile(taille=$size, morceaux=${parts.size})"
}

/** Ce qui sera envoyé, à montrer avant de démarrer. */
data class SendPlan(
    val title: String,
    val files: List<PlannedFile>,
    /** Copies jamais terminées, écartées : elles ne se lisent pas. */
    val incomplete: List<String> = emptyList(),
    /** Vidéos découpées dont un morceau manque : écartées aussi. */
    val broken: List<String> = emptyList(),
    val emptyFolders: Int = 0,
) {
    val bytes: Long get() = files.sumOf { it.size }

    fun without(keys: Set<String>) = copy(files = files.filterNot { it.key in keys })

    companion object {
        private val SYSTEM_NAMES = setOf(
            "system volume information", "\$recycle.bin", "thumbs.db", "desktop.ini", "lost.dir",
        )

        fun isIgnored(name: String) = name.startsWith(".") || name.lowercase() in SYSTEM_NAMES

        fun isIncomplete(name: String) = name.endsWith(TEMPORARY_SUFFIX, ignoreCase = true)

        /**
         * Parcourt en une fois les dossiers et fichiers [chosen]. [known] : ce que l'index du SSD dit
         * d'un fichier, ou de la vidéo dont il est le premier morceau.
         */
        fun build(
            chosen: List<LocalEntry>,
            mode: FolderMode,
            folders: LocalFolders,
            stop: () -> Boolean = { false },
            known: (LocalEntry) -> KnownFile? = { null },
        ): SendPlan {
            val files = mutableListOf<PlannedFile>()
            val incomplete = mutableListOf<String>()
            val broken = mutableListOf<String>()
            var empty = 0

            /** Retourne vrai si ce dossier contient, à n'importe quel niveau, un fichier à envoyer. */
            fun visit(path: List<String>, entries: List<LocalEntry>): Boolean {
                var useful = false
                val (directories, plain) = entries.filterNot { isIgnored(it.name) }.partition { it.isFolder }
                val (cut, complete) = plain.partition { isIncomplete(it.name) }
                cut.mapTo(incomplete) { it.name }
                for (group in SplitFiles.group(complete)) {
                    val first = group.parts.first()
                    val indexed = known(first)
                    if (!group.isComplete || (indexed?.parts ?: group.parts.size) != group.parts.size) {
                        broken += group.name
                        continue
                    }
                    files += PlannedFile(
                        path, group.name, group.parts.map { SourcePart(it.id, it.size) }, group.parts.sumOf { it.size },
                        group.parts.mapNotNull { it.lastModified }.maxOrNull(),
                        // Un morceau « .001 » n'a pas de type connu : sans lui, Drive ne lirait pas la vidéo.
                        if (group.parts.size > 1) SplitFiles.mimeType(group.name) else first.mimeType,
                        indexed?.sha256,
                    )
                    useful = true
                }
                for (directory in directories.sortedBy { it.name.lowercase() }) {
                    if (stop()) return useful
                    if (visit(path + directory.name, folders.children(directory.id))) useful = true else empty++
                }
                return useful
            }

            val (directories, plain) = chosen.partition { it.isFolder }
            visit(emptyList(), plain)
            for (directory in directories) {
                val path = if (mode == FolderMode.KEEP_FOLDER) listOf(directory.name) else emptyList()
                if (!visit(path, folders.children(directory.id))) empty++
            }
            val title = when {
                chosen.size == 1 -> chosen.single().name
                directories.isEmpty() -> "${files.size} fichiers"
                else -> "${directories.first().name} et ${chosen.size - 1} de plus"
            }
            return SendPlan(title, files, incomplete, broken, empty)
        }
    }
}

/**
 * Vidéos que l'appli web a dû découper : « DJI_0001.MP4.001 », « .002 »... Elles repartent vers Drive
 * comme un seul fichier.
 */
object SplitFiles {
    data class Group(val name: String, val parts: List<LocalEntry>, val isComplete: Boolean)

    // Une extension avant le numéro : « DJI_0001.MP4.001 », mais pas « rapport.001 ».
    private val PART = Regex("(.+\\.[A-Za-z0-9]{1,5})\\.(\\d{3})")

    fun mimeType(name: String) = when (name.substringAfterLast('.').lowercase()) {
        "mp4", "m4v", "lrv" -> "video/mp4"
        "mov" -> "video/quicktime"
        else -> "application/octet-stream"
    }

    fun group(files: List<LocalEntry>): List<Group> {
        val names = files.mapTo(HashSet()) { it.name.lowercase() }
        val split = LinkedHashMap<String, MutableList<Pair<Int, LocalEntry>>>()
        val groups = mutableListOf<Group>()
        for (file in files) {
            val match = PART.matchEntire(file.name)
            // Le fichier entier est là aussi : les morceaux sont envoyés tels quels, rien n'est deviné.
            if (match == null || match.groupValues[1].lowercase() in names) {
                groups += Group(file.name, listOf(file), true)
            } else {
                split.getOrPut(match.groupValues[1]) { mutableListOf() } += match.groupValues[2].toInt() to file
            }
        }
        for ((name, numbered) in split) {
            val sorted = numbered.sortedBy { it.first }
            val parts = sorted.map { it.second }
            groups += when {
                // Un seul morceau « .001 » est un fichier entier : l'appli web écrit aussi ce cas.
                sorted.map { it.first } != (1..sorted.size).toList() -> Group(name, parts, false)
                // Tous les morceaux ont la même taille, sauf le dernier, plus court ou égal.
                parts.dropLast(1).any { it.size != parts.first().size } || parts.last().size > parts.first().size ->
                    Group(name, parts, false)
                else -> Group(name, parts, true)
            }
        }
        return groups.sortedBy { it.name.lowercase() }
    }
}
