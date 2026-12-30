package fr.julok.esamsauvegarde.core.queue

import java.io.IOException

/** File enregistrée en mémoire. [saved] est ce qui survivrait à un arrêt brutal. */
class MemoryPersistence(@Volatile var saved: QueueSnapshot = QueueSnapshot()) : QueuePersistence {
    @Volatile var broken = false

    /** Écritures encore possibles avant que l'appli soit « tuée ». Null : sans limite. */
    var writesLeft: Int? = null

    @Synchronized
    private fun write(change: (QueueSnapshot) -> QueueSnapshot) {
        if (broken) throw IOException("disque plein")
        writesLeft?.let { if (it == 0) throw IOException("appli tuée") else writesLeft = it - 1 }
        saved = change(saved)
    }

    override fun load() = saved
    override fun add(batch: QueueBatch?, folders: List<QueueFolder>, items: List<QueueItem>, changed: List<QueueItem>, removed: Set<Long>) =
        write { old ->
            old.copy(
                batches = old.batches + listOfNotNull(batch), folders = old.folders + folders,
                // Relu dans l'ordre des numéros, comme la vraie base, qui refuse aussi deux fois le même.
                items = (old.items.filter { it.id !in removed }.map { item -> changed.firstOrNull { it.id == item.id } ?: item } + items).sortedBy { it.id }
                    .also { all -> check(all.distinctBy { it.id }.size == all.size) { "numéro en double" } },
            )
        }

    override fun save(items: List<QueueItem>) = write { old ->
        old.copy(items = old.items.map { item -> items.firstOrNull { it.id == item.id } ?: item })
    }

    override fun save(folder: QueueFolder) =
        write { old -> old.copy(folders = old.folders.map { if (it.id == folder.id) folder else it }) }

    override fun save(settings: QueueSettings) = write { it.copy(settings = settings) }
    override fun saveLoose(copies: List<LooseCopy>) = write { it.copy(loose = copies) }
    override fun remove(itemIds: Set<Long>, kept: Set<PastArrival>) =
        write { old -> old.copy(items = old.items.filterNot { it.id in itemIds }, past = old.past + kept) }
    override fun lose(itemIds: Set<Long>, past: Set<PastArrival>) =
        write { old -> old.copy(items = old.items.filterNot { it.id in itemIds }, past = old.past - past) }
    override fun relocate(folders: List<QueueFolder>, changed: List<QueueItem>, before: Set<PastArrival>, after: Set<PastArrival>) = write { old ->
        old.copy(folders = old.folders + folders, items = old.items.map { item -> changed.firstOrNull { it.id == item.id } ?: item }, past = old.past - before + after)
    }
    override fun clear(kept: Set<PastArrival>) = write { QueueSnapshot(past = it.past + kept, loose = it.loose) }
}
