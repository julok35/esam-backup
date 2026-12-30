package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.index.INDEX_FILE_NAME
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.IndexException
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.index.mergeIndexes
import fr.julok.esamsauvegarde.core.index.parseIndex
import fr.julok.esamsauvegarde.core.index.serializeIndex
import fr.julok.esamsauvegarde.core.index.storedPaths
import fr.julok.esamsauvegarde.core.index.withoutConflicts
import fr.julok.esamsauvegarde.core.storage.StorageException

/**
 * Index des empreintes sur le SSD, en deux exemplaires écrits l'un après l'autre : une coupure
 * n'en abîme qu'un. Mêmes noms que l'appli web.
 */
class IndexStore(private val ssd: BackupStore) {
    /** [warning] : à afficher si l'index était abîmé et n'a pas pu être récupéré. */
    class Loaded(val index: MediaIndex, val warning: String?)

    /** Vrai une fois les deux exemplaires écrits en entier par cette instance. */
    private var bothGood = false

    /** Un SSD illisible lève une erreur : il ne doit pas passer pour un index vide. */
    fun load(nowMs: Long): Loaded {
        val (index, damaged) = read()
        if (index != null) return Loaded(index, null)
        if (damaged == null) return Loaded(MediaIndex(), null)
        ssd.writeSystem("index-empreintes abîmé ${isoInstant(nowMs).take(19).replace(':', '-')}.json", damaged)
        return Loaded(
            MediaIndex(),
            "La liste des fichiers déjà sauvegardés était abîmée : tous les fichiers de cette carte seront relus. Rien n'est perdu.",
        )
    }

    /** Index lisible, ou vide. N'écrit rien : à utiliser pour consulter seulement. */
    fun peek(): MediaIndex = peekOrNull() ?: MediaIndex()

    /** Comme [peek], mais null si l'index existe et qu'aucun exemplaire ne se lit. */
    fun peekOrNull(): MediaIndex? = read().let { (index, damaged) -> index ?: if (damaged == null) MediaIndex() else null }

    /**
     * Réunion des exemplaires lisibles, ou null, et texte du premier exemplaire abîmé. Une coupure entre les
     * deux écritures laisse deux exemplaires différents : ce que l'un ou l'autre connaît est gardé.
     */
    private fun read(): Pair<MediaIndex?, String?> {
        var damaged: String? = null
        val texts = listOf(INDEX_FILE_NAME, COPY_NAME).mapNotNull(ssd::readSystem).distinct()
        val readable = texts.mapNotNull { text ->
            try {
                parseIndex(text)
            } catch (_: IndexException) {
                damaged = damaged ?: text
                null
            }
        }
        return readable.reduceOrNull { a, b -> withoutConflicts(mergeIndexes(a, b)) } to damaged
    }

    /** L'exemplaire abîmé est réécrit en premier : à tout instant, l'un des deux au moins est entier. */
    fun save(index: MediaIndex) {
        val text = serializeIndex(index)
        val copyFirst = !bothGood && !isReadable(COPY_NAME)
        bothGood = false
        for (name in if (copyFirst) listOf(COPY_NAME, INDEX_FILE_NAME) else listOf(INDEX_FILE_NAME, COPY_NAME)) ssd.writeSystem(name, text)
        bothGood = true
    }

    private fun isReadable(name: String): Boolean = try {
        ssd.readSystem(name)?.let(::parseIndex) != null
    } catch (_: IndexException) {
        false
    }

    /**
     * Retire les entrées dont le fichier n'est plus sur le SSD à la bonne taille. Sans ce contrôle,
     * un fichier effacé du SSD serait annoncé « déjà sauvegardé ». Seules les tailles présentes sur
     * la carte sont contrôlées : les autres entrées ne peuvent pas correspondre.
     */
    fun dropMissing(index: MediaIndex, cardSizes: Set<Long>): MediaIndex = check(index, cardSizes).index

    /** [unread] : entrées écartées seulement parce que leur dossier ne s'est pas laissé lire. À garder dans l'index écrit. */
    class Checked(val index: MediaIndex, val unread: List<IndexEntry>, /** Le reste : fichiers disparus. */ val gone: List<IndexEntry>)

    /** Comme [dropMissing], sans confondre un fichier disparu et un dossier illisible pour l'instant. */
    fun check(index: MediaIndex, cardSizes: Set<Long>): Checked {
        val unreadFolders = HashSet<List<String>>()
        val folders = HashMap<List<String>, Map<String, Long>>()
        fun sizeOf(path: String): Long? {
            val steps = path.split('/')
            return folders.getOrPut(steps.dropLast(1)) {
                try {
                    ssd.list(steps.dropLast(1)).filterNot { it.isFolder }.associate { it.name to it.size }
                } catch (e: StorageException) {
                    // Un seul dossier illisible : ses fichiers ne comptent plus comme sauvegardés, et seront recopiés.
                    if (!ssd.isReachable()) throw e
                    unreadFolders += steps.dropLast(1)
                    emptyMap()
                }
            }[steps.last()]
        }
        val (kept, dropped) = index.entries.partition { entry ->
            entry.size !in cardSizes || storedPaths(entry).map(::sizeOf).let { sizes ->
                null !in sizes && sizes.sumOf { it ?: 0 } == entry.size
            }
        }
        val (unread, gone) = dropped.partition { entry -> storedPaths(entry).any { it.split('/').dropLast(1) in unreadFolders } }
        return Checked(MediaIndex(kept), unread, gone)
    }

    private companion object {
        val COPY_NAME = INDEX_FILE_NAME.replace(".json", ".copie.json")
    }
}
