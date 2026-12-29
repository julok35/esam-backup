package fr.julok.esamsauvegarde.core.queue

import java.io.IOException

/** File enregistrée en mémoire. [saved] est ce qui survivrait à un arrêt brutal. */
class MemoryPersistence(@Volatile var saved: QueueSnapshot = QueueSnapshot()) : QueuePersistence {
    @Volatile var broken = false

    private fun write(change: (QueueSnapshot) -> QueueSnapshot) {
        if (broken) throw IOException("disque plein")
        saved = change(saved)
    }

    override fun load() = saved
    override fun add(batch: QueueBatch?, folders: List<QueueFolder>, items: List<QueueItem>) =
        write { it.copy(batches = it.batches + listOfNotNull(batch), folders = it.folders + folders, items = it.items + items) }

    override fun save(items: List<QueueItem>) = write { old ->
        old.copy(items = old.items.map { item -> items.firstOrNull { it.id == item.id } ?: item })
    }

    override fun save(folder: QueueFolder) =
        write { old -> old.copy(folders = old.folders.map { if (it.id == folder.id) folder else it }) }

    override fun save(settings: QueueSettings) = write { it.copy(settings = settings) }
    override fun remove(itemIds: Set<Long>) = write { old -> old.copy(items = old.items.filterNot { it.id in itemIds }) }
    override fun clear() = write { QueueSnapshot() }
}
