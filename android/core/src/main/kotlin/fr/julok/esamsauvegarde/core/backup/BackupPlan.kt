package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardFile
import fr.julok.esamsauvegarde.core.card.CardFingerprint
import fr.julok.esamsauvegarde.core.card.CardRecord
import fr.julok.esamsauvegarde.core.card.cardFingerprint
import fr.julok.esamsauvegarde.core.card.matchCard
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.index.ImportPlan
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.index.planImport
import fr.julok.esamsauvegarde.core.naming.RESCUE_FOLDER
import fr.julok.esamsauvegarde.core.naming.fallbackInterventionName
import fr.julok.esamsauvegarde.core.naming.findNearbyInterventions
import fr.julok.esamsauvegarde.core.naming.nameKey
import fr.julok.esamsauvegarde.core.naming.nextFallbackNumber
import fr.julok.esamsauvegarde.core.naming.nextImportNumber
import fr.julok.esamsauvegarde.core.naming.normalizeInterventionName
import fr.julok.esamsauvegarde.core.naming.sourceFolderName
import fr.julok.esamsauvegarde.core.naming.yearFolder
import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.storage.StorageException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ISO_MILLIS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

/** Instant ISO 8601 à longueur fixe, comme l'appli web : l'ordre du texte est celui du temps. */
fun isoInstant(epochMs: Long): String = ISO_MILLIS.format(Instant.ofEpochMilli(epochMs))

/** Fichier de la carte, avec de quoi l'ouvrir. */
class ScannedFile(val candidate: ImportCandidate, val entry: LocalEntry)

/** Tout le contenu de la carte, parcourue une seule fois. */
class CardScan(
    /** Du plus ancien au plus récent. */
    val files: List<ScannedFile>,
    /** Dossiers et fichiers que le téléphone n'arrive pas à lire. */
    val unreadable: List<String>,
) {
    val bytes: Long get() = files.sumOf { it.candidate.size }

    companion object {
        /** Posés par les ordinateurs, sans aucun média. Tout le reste est copié. */
        private val SYSTEM_FOLDERS =
            setOf("system volume information", "\$recycle.bin", ".trashes", ".spotlight-v100", ".fseventsd", ".temporaryitems")
        private val SYSTEM_FILES = setOf(".ds_store", "thumbs.db", "desktop.ini")

        /** Une racine illisible lève StorageException ; un sous-dossier illisible est noté. */
        fun of(card: CardSource, stop: () -> Boolean = { false }): CardScan {
            val files = mutableListOf<ScannedFile>()
            val unreadable = mutableListOf<String>()
            val folders = ArrayDeque(listOf(card.rootId to ""))
            while (folders.isNotEmpty() && !stop()) {
                val (id, path) = folders.removeFirst()
                val entries = try {
                    card.children(id)
                } catch (e: StorageException) {
                    if (path.isEmpty()) throw e
                    unreadable += path
                    continue
                }
                for (entry in entries) {
                    val lower = entry.name.lowercase(Locale.ROOT)
                    val full = if (path.isEmpty()) entry.name else "$path/${entry.name}"
                    when {
                        entry.isFolder -> if (lower !in SYSTEM_FOLDERS) folders += entry.id to full
                        lower in SYSTEM_FILES || lower.startsWith("._") -> Unit
                        entry.size < 0 -> unreadable += full
                        else -> files += ScannedFile(ImportCandidate(entry.name, entry.size, entry.lastModified ?: 0, full), entry)
                    }
                }
            }
            // Android rend une liste vide, sans erreur, pour une carte retirée en cours de parcours.
            card.children(card.rootId)
            return CardScan(files.sortedWith(compareBy({ it.candidate.mtime }, { it.candidate.relativePath })), unreadable)
        }
    }
}

/** Ce que l'appli a trouvé sur la carte et sur le SSD, avant toute copie. */
class PreparedBackup(
    val scan: CardScan,
    val index: MediaIndex,
    val plan: ImportPlan,
    val fingerprint: CardFingerprint,
    /** Fiche de la carte si elle a déjà été sauvegardée. */
    val known: CardRecord?,
    val warning: String?,
    /** Place libre sur le SSD, si le téléphone la connaît. */
    val freeBytes: Long?,
) {
    val hasRoom: Boolean get() = freeBytes == null || freeBytes > plan.summary.copy.bytes

    companion object {
        fun prepare(card: CardSource, ssd: BackupStore, nowMs: Long, stop: () -> Boolean = { false }): PreparedBackup {
            val scan = CardScan.of(card, stop)
            val store = IndexStore(ssd)
            val loaded = store.load(nowMs)
            val index = store.dropMissing(loaded.index, scan.files.mapTo(HashSet()) { it.candidate.size })
            val fingerprint = cardFingerprint(card.label, scan.files.map { CardFile(it.candidate.name, it.candidate.size, it.candidate.mtime) })
            return PreparedBackup(
                scan, index, planImport(index, scan.files.map { it.candidate }), fingerprint,
                matchCard(CardBook(ssd).load().orEmpty(), fingerprint)?.card, loaded.warning, ssd.freeBytes(),
            )
        }
    }
}

/** Dossier d'arrivée sur le SSD. */
data class BackupTarget(val year: String, val intervention: String, val source: String) {
    /** Chemin depuis le dossier ESAM. */
    val path: List<String> get() = listOf(RESCUE_FOLDER, year, intervention, source)
}

data class ExistingIntervention(val year: String, val name: String)

/** Choix du dossier d'arrivée. Ne crée rien. */
class TargetFinder(private val ssd: BackupStore) {
    private fun folders(vararg path: String) =
        ssd.list(listOf(RESCUE_FOLDER) + path).filter { it.isFolder }.map { it.name }

    /** Interventions de la même date ou des trois jours précédents, y compris autour du 1er janvier. */
    fun nearby(date: LocalDate): List<ExistingIntervention> =
        listOf(date.year, date.minusDays(DAYS_BACK).year).distinct().flatMap { year ->
            val folder = yearFolder(LocalDate.of(year, 1, 1))
            findNearbyInterventions(folders(folder), date).map { ExistingIntervention(folder, it.name) }
        }

    /** Nouvelle intervention. Un dossier qui ne diffère que par la casse est repris : exFAT les confond. */
    fun create(date: LocalDate, animals: String, place: String, source: String): BackupTarget {
        val year = yearFolder(date)
        val names = folders(year)
        val wanted = normalizeInterventionName(date, animals, place) ?: fallbackInterventionName(date, nextFallbackNumber(names, date))
        return attach(ExistingIntervention(year, names.same(wanted)), source)
    }

    fun attach(existing: ExistingIntervention, source: String): BackupTarget {
        val sources = folders(existing.year, existing.name)
        return BackupTarget(existing.year, existing.name, sources.same(sourceFolderName(source, nextImportNumber(sources))))
    }

    private fun List<String>.same(wanted: String) = firstOrNull { nameKey(it) == nameKey(wanted) } ?: wanted

    private companion object {
        const val DAYS_BACK = 3L
    }
}
