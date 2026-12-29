package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.index.INDEX_FILE_NAME
import fr.julok.esamsauvegarde.core.index.IndexException
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.index.parseIndex
import fr.julok.esamsauvegarde.core.index.serializeIndex
import fr.julok.esamsauvegarde.core.index.storedPaths

/**
 * Index des empreintes sur le SSD, en deux exemplaires écrits l'un après l'autre : une coupure
 * n'en abîme qu'un. Mêmes noms que l'appli web.
 */
class IndexStore(private val ssd: BackupStore) {
    /** [warning] : à afficher si l'index était abîmé et n'a pas pu être récupéré. */
    class Loaded(val index: MediaIndex, val warning: String?)

    /** Un SSD illisible lève une erreur : il ne doit pas passer pour un index vide. */
    fun load(nowMs: Long): Loaded {
        var damaged: String? = null
        for (name in listOf(INDEX_FILE_NAME, COPY_NAME)) {
            val text = ssd.readSystem(name) ?: continue
            try {
                return Loaded(parseIndex(text), null)
            } catch (_: IndexException) {
                damaged = damaged ?: text
            }
        }
        if (damaged == null) return Loaded(MediaIndex(), null)
        ssd.writeSystem("index-empreintes abîmé ${isoInstant(nowMs).take(19).replace(':', '-')}.json", damaged)
        return Loaded(
            MediaIndex(),
            "La liste des fichiers déjà sauvegardés était abîmée : tous les fichiers de cette carte seront relus. Rien n'est perdu.",
        )
    }

    /** Index lisible, ou vide. N'écrit rien : à utiliser pour consulter seulement. */
    fun peek(): MediaIndex {
        for (name in listOf(INDEX_FILE_NAME, COPY_NAME)) {
            try {
                return parseIndex(ssd.readSystem(name) ?: continue)
            } catch (_: IndexException) {
                continue
            }
        }
        return MediaIndex()
    }

    fun save(index: MediaIndex) {
        val text = serializeIndex(index)
        ssd.writeSystem(INDEX_FILE_NAME, text)
        ssd.writeSystem(COPY_NAME, text)
    }

    /**
     * Retire les entrées dont le fichier n'est plus sur le SSD à la bonne taille. Sans ce contrôle,
     * un fichier effacé du SSD serait annoncé « déjà sauvegardé ». Seules les tailles présentes sur
     * la carte sont contrôlées : les autres entrées ne peuvent pas correspondre.
     */
    fun dropMissing(index: MediaIndex, cardSizes: Set<Long>): MediaIndex {
        val folders = HashMap<List<String>, Map<String, Long>>()
        fun sizeOf(path: String): Long? {
            val steps = path.split('/')
            return folders.getOrPut(steps.dropLast(1)) {
                ssd.list(steps.dropLast(1)).filterNot { it.isFolder }.associate { it.name to it.size }
            }[steps.last()]
        }
        return MediaIndex(
            index.entries.filter { entry ->
                entry.size !in cardSizes || storedPaths(entry).map(::sizeOf).let { sizes ->
                    null !in sizes && sizes.sumOf { it ?: 0 } == entry.size
                }
            },
        )
    }

    private companion object {
        val COPY_NAME = INDEX_FILE_NAME.replace(".json", ".copie.json")
    }
}
