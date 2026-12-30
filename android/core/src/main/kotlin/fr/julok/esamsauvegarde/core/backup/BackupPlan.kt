package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardFile
import fr.julok.esamsauvegarde.core.card.CardFingerprint
import fr.julok.esamsauvegarde.core.card.CardRecord
import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.card.cardFingerprint
import fr.julok.esamsauvegarde.core.card.matchCard
import fr.julok.esamsauvegarde.core.index.DEFAULT_MTIME_TOLERANCE_MS
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.index.ImportPlan
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.index.planImport
import fr.julok.esamsauvegarde.core.index.sameMtime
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
    /** Parcours arrêté avant la fin : cette liste ne dit pas tout, rien ne peut être annoncé terminé. */
    val isPartial: Boolean = false,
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
            return CardScan(files.sortedWith(compareBy({ it.candidate.mtime }, { it.candidate.relativePath })), unreadable, isPartial = folders.isNotEmpty())
        }
    }
}

/** Ce que l'appli a trouvé sur la carte et sur le SSD, avant toute copie. */
class PreparedBackup(
    val scan: CardScan,
    val index: MediaIndex,
    val plan: ImportPlan,
    val fingerprint: CardFingerprint,
    /** Fiche telle qu'elle est écrite sur le SSD. */
    internal val record: CardRecord?,
    val warning: String?,
    /** Place libre sur le SSD, si le téléphone la connaît. */
    val freeBytes: Long?,
    /** Moment où la carte a été lue. */
    val readAtMs: Long = 0,
    /** Copies connues dont le dossier du SSD ne se lit pas pour l'instant : pas comptées, mais pas oubliées. */
    internal val unread: List<IndexEntry> = emptyList(),
) {
    val hasRoom: Boolean get() = freeBytes == null || freeBytes > plan.summary.copy.bytes

    /** Faux après [FRESH_MS] : la carte a pu repartir dans l'appareil et revenir avec d'autres fichiers. */
    fun isFresh(nowMs: Long): Boolean = nowMs - readAtMs in 0..FRESH_MS

    /** Même carte, avec le SSD tel qu'il est maintenant : il a pu changer depuis l'analyse. N'écrit rien. */
    fun against(ssd: BackupStore): PreparedBackup = build(scan, fingerprint, IndexStore(ssd).peek(), ssd, warning, readAtMs)

    /** Bilan de cette carte, telle qu'elle vient d'être lue. */
    val balance: CardBalance by lazy { CardBalance.of(this) }

    /**
     * Fiche de la carte si elle a déjà été sauvegardée. « Archivée » date du dernier envoi : ce statut n'est gardé
     * que si tout ce qui est sur la carte aujourd'hui a bien ses deux copies.
     */
    val known: CardRecord? by lazy {
        record?.let { if (it.status != CardStatus.SAVED && balance.state != CardState.TWO_COPIES) it.copy(status = CardStatus.SAVED) else it }
    }

    companion object {
        private const val FRESH_MS = 120_000L
        private const val CARDS_UNREADABLE = "Les fiches des cartes ne se lisent plus sur ce SSD : l'appli ne peut plus confirmer " +
            "les deux copies. Vos fichiers déjà copiés sont toujours là. Gardez toutes les cartes."

        /** Pour reconnaître la carte branchée et donner son bilan : n'écrit rien, même si l'index est abîmé. */
        fun inspect(card: CardSource, ssd: BackupStore, nowMs: Long, stop: () -> Boolean = { false }): PreparedBackup {
            val scan = CardScan.of(card, stop)
            return build(scan, fingerprint(card, scan), IndexStore(ssd).peek(), ssd, null, nowMs)
        }

        fun prepare(card: CardSource, ssd: BackupStore, nowMs: Long, stop: () -> Boolean = { false }): PreparedBackup {
            val scan = CardScan.of(card, stop)
            val loaded = IndexStore(ssd).load(nowMs)
            val warning = listOfNotNull(loaded.warning, CARDS_UNREADABLE.takeIf { CardBook(ssd).isUnreadable() }).joinToString(" ").ifEmpty { null }
            return build(scan, fingerprint(card, scan), loaded.index, ssd, warning, nowMs)
        }

        private fun fingerprint(card: CardSource, scan: CardScan) =
            cardFingerprint(card.label, scan.files.map { CardFile(it.candidate.name, it.candidate.size, it.candidate.mtime) })

        private fun build(
            scan: CardScan, fingerprint: CardFingerprint, stored: MediaIndex, ssd: BackupStore, warning: String?, readAtMs: Long,
        ): PreparedBackup {
            val checked = IndexStore(ssd).check(stored, scan.files.mapTo(HashSet()) { it.candidate.size })
            val index = checked.index
            val card = matchCard(CardBook(ssd).load().orEmpty(), fingerprint)?.card
            val proven = card?.proven.orEmpty().associateBy { it.relativePath }
            val plan = planImport(index, scan.files.map { it.candidate }) { file ->
                proven[file.relativePath]
                    ?.takeIf { file.mtime > 0 && it.size == file.size && sameMtime(it.mtime, file.mtime, DEFAULT_MTIME_TOLERANCE_MS) }
                    ?.let { index.bySha(it.sha256).firstOrNull { entry -> entry.size == file.size } }
            }
            return PreparedBackup(scan, index, plan, fingerprint, card, warning, ssd.freeBytes(), readAtMs, checked.unread)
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
