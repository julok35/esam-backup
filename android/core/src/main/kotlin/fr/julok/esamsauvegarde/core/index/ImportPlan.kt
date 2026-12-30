package fr.julok.esamsauvegarde.core.index

import fr.julok.esamsauvegarde.core.card.ProvenFile
import fr.julok.esamsauvegarde.core.naming.resolveFileNameCollision
import kotlin.math.abs

/** Fichier vu sur la carte, avant toute lecture du contenu. */
data class ImportCandidate(
    val name: String,
    val size: Long,
    /** Date de modification, en millisecondes. */
    val mtime: Long,
    /** Chemin relatif à la racine de la carte (« DCIM/DJI_001/DJI_0001.JPG »). */
    val relativePath: String,
)

enum class PlanDecision { COPY, SKIP_QUICK, HASH_THEN_DECIDE }

enum class PlanReason {
    /** Inconnu de l'index : à copier, l'empreinte est calculée pendant la copie. */
    NEW,

    /** Mêmes nom, taille et date qu'une entrée de l'index : écarté sans relecture. */
    QUICK_MATCH,

    /** Mêmes nom et taille mais date différente : l'empreinte tranchera. */
    SAME_NAME_SIZE,

    /** Vérification complète : tout est relu. */
    FULL_VERIFICATION,
}

data class PlannedFile(
    val candidate: ImportCandidate,
    val decision: PlanDecision,
    val reason: PlanReason,
    /** Pour un fichier écarté : l'entrée qui dit où il est déjà sauvegardé. */
    val match: IndexEntry? = null,
)

data class DecisionTotals(val count: Int = 0, val bytes: Long = 0) {
    operator fun plus(other: DecisionTotals) = DecisionTotals(count + other.count, bytes + other.bytes)
}

data class PlanSummary(val copy: DecisionTotals, val skipQuick: DecisionTotals, val hashThenDecide: DecisionTotals) {
    val total: DecisionTotals get() = copy + skipQuick + hashThenDecide

    /** Octets à lire sur la carte, pour la copie et le calcul d'empreinte. */
    val bytesToRead: Long get() = copy.bytes + hashThenDecide.bytes
}

data class ImportPlan(val files: List<PlannedFile>, val summary: PlanSummary) {
    /** Vrai si rien n'est à lire sur la carte. */
    val nothingNew: Boolean get() = summary.copy.count == 0 && summary.hashThenDecide.count == 0
}

/** Pour chaque fichier de la carte : le copier, l'écarter, ou calculer son empreinte pour décider. */
fun planImport(
    index: MediaIndex,
    candidates: List<ImportCandidate>,
    /** Relit tous les fichiers, même ceux déjà connus. */
    fullVerification: Boolean = false,
    mtimeToleranceMs: Long = DEFAULT_MTIME_TOLERANCE_MS,
    /** Copie d'un fichier dont l'empreinte a déjà été calculée sur cette carte, ou null. */
    proven: (ImportCandidate) -> IndexEntry? = { null },
    /** Faux : seul [proven] écarte un fichier sans le relire. Le nom, la taille et la date ne suffisent plus. */
    trustNames: Boolean = true,
): ImportPlan {
    val known = if (fullVerification) emptyList() else candidates.map(proven)
    // Un contenu ne justifie qu'un seul fichier de la carte : deux fichiers de mêmes nom, taille et date, dans
    // deux dossiers, peuvent avoir des contenus différents. Les fichiers vides, eux, sont tous pareils.
    val claimed = known.mapNotNullTo(HashSet()) { it?.sha256 }
    val ambiguous = if (fullVerification || !trustNames) emptySet() else {
        lookAlikes(index, candidates.filterIndexed { i, _ -> known[i] == null }, claimed, mtimeToleranceMs)
    }
    val files = candidates.mapIndexed { i, candidate ->
        if (fullVerification) return@mapIndexed PlannedFile(candidate, PlanDecision.HASH_THEN_DECIDE, PlanReason.FULL_VERIFICATION)
        known[i]?.let { return@mapIndexed PlannedFile(candidate, PlanDecision.SKIP_QUICK, PlanReason.QUICK_MATCH, it) }
        val sameNameSize = index.byNameAndSize(candidate.name, candidate.size)
        val match = sameNameSize.filter { (it.size == 0L || it.sha256 !in claimed) && sameMtime(it.mtime, candidate.mtime, mtimeToleranceMs) }
            .minByOrNull { abs(it.mtime - candidate.mtime) }
        when {
            // Sans date, le nom et la taille ne suffisent pas : l'empreinte tranchera.
            trustNames && match != null && candidate.mtime > 0 && candidate !in ambiguous -> {
                claimed += match.sha256
                PlannedFile(candidate, PlanDecision.SKIP_QUICK, PlanReason.QUICK_MATCH, match)
            }
            sameNameSize.isNotEmpty() -> PlannedFile(candidate, PlanDecision.HASH_THEN_DECIDE, PlanReason.SAME_NAME_SIZE)
            else -> PlannedFile(candidate, PlanDecision.COPY, PlanReason.NEW)
        }
    }
    fun totals(decision: PlanDecision) = files.filter { it.decision == decision }
        .let { list -> DecisionTotals(list.size, list.sumOf { it.candidate.size }) }
    return ImportPlan(
        files,
        PlanSummary(totals(PlanDecision.COPY), totals(PlanDecision.SKIP_QUICK), totals(PlanDecision.HASH_THEN_DECIDE)),
    )
}

/**
 * Plan pour une carte. Un fichier n'est écarté sans être relu que si l'empreinte de ce fichier précis a déjà été
 * calculée : même carte, même chemin, même taille, et exactement la même date. Tout le reste est relu, puis reconnu
 * par son contenu : ailleurs, un fichier de mêmes nom, taille et date peut être un autre.
 */
fun planCard(index: MediaIndex, candidates: List<ImportCandidate>, cardId: String, proven: List<ProvenFile> = emptyList()): ImportPlan {
    val noted = proven.associateBy { it.relativePath }
    val copied = index.entries.filter { it.cardId == cardId && it.cardPath != null }.groupBy { it.cardPath }
    return planImport(
        index, candidates, trustNames = false,
        proven = { file ->
            val hashes = if (file.mtime <= 0) emptySet() else {
                copied[file.relativePath].orEmpty().filter { it.size == file.size && it.mtime == file.mtime }.mapTo(HashSet()) { it.sha256 } +
                    listOfNotNull(noted[file.relativePath]?.takeIf { it.size == file.size && it.mtime == file.mtime }?.sha256)
            }
            // Deux contenus pour un même fichier : l'un des deux est périmé, et rien ne dit lequel.
            hashes.singleOrNull()?.let { sha256 -> index.bySha(sha256).firstOrNull { it.size == file.size } }
        },
    )
}

/**
 * Fichiers de la carte qui se ressemblent (mêmes nom, taille et date) sans qu'il y ait un contenu connu pour chacun.
 * Lequel est déjà sauvegardé ? Au hasard, celui qui manque passerait pour l'autre et ne serait jamais copié : tous sont
 * relus, y compris ceux qui ne se ressemblent que de proche en proche.
 */
internal fun lookAlikes(
    index: MediaIndex,
    files: List<ImportCandidate>,
    /** Contenus déjà attribués à d'autres fichiers de la carte. */
    claimed: Set<String> = emptySet(),
    toleranceMs: Long = DEFAULT_MTIME_TOLERANCE_MS,
): Set<ImportCandidate> {
    val ambiguous = HashSet<ImportCandidate>()
    for (group in files.filter { it.size > 0 && it.mtime > 0 }.groupBy { it.name to it.size }.values) {
        if (group.size < 2) continue
        val contents = group.associateWith { file ->
            index.quickMatches(file.name, file.size, file.mtime, toleranceMs).mapNotNullTo(HashSet()) { entry -> entry.sha256.takeIf { it !in claimed } }
        }.filterValues { it.isNotEmpty() }
        val left = contents.keys.toMutableSet()
        while (left.isNotEmpty()) {
            val linked = ArrayDeque(listOf(left.first().also { left -= it }))
            val rivals = ArrayList<ImportCandidate>()
            while (linked.isNotEmpty()) {
                val file = linked.removeFirst().also { rivals += it }
                val near = left.filter { other -> contents.getValue(other).any { it in contents.getValue(file) } }
                left -= near.toSet()
                linked += near
            }
            if (!eachHasItsContent(rivals.map { contents.getValue(it) })) ambiguous += rivals
        }
    }
    return ambiguous
}

/** Vrai si chaque fichier peut recevoir un contenu différent de tous les autres. */
private fun eachHasItsContent(choices: List<Set<String>>): Boolean {
    val owner = HashMap<String, Int>()
    fun place(file: Int, tried: MutableSet<String>): Boolean = choices[file].any { content ->
        tried.add(content) && (owner[content]?.let { place(it, tried) } ?: true).also { if (it) owner[content] = file }
    }
    return choices.indices.all { place(it, HashSet()) }
}

sealed interface HashDecision {
    /** Contenu déjà sauvegardé : pas de copie. [existing] est le premier des emplacements. */
    data class Duplicate(val existing: IndexEntry, val locations: List<IndexEntry>) : HashDecision

    /** Nom déjà pris dans le dossier cible par un autre contenu : copier sous [targetName]. */
    data class CopyAs(val targetName: String) : HashDecision

    /** Nouveau contenu, nom libre : copier sous le nom d'origine. */
    data class Copy(val targetName: String) : HashDecision
}

/**
 * Décision une fois l'empreinte connue. [existingNamesInTarget] : noms présents dans le
 * sous-dossier source cible, ou réservés par la sauvegarde en cours.
 */
fun decideAfterHash(index: MediaIndex, name: String, sha256: String, existingNamesInTarget: Iterable<String>): HashDecision {
    val locations = index.bySha(sha256)
    if (locations.isNotEmpty()) return HashDecision.Duplicate(locations.first(), locations)
    val targetName = resolveFileNameCollision(name, existingNamesInTarget)
    return if (targetName == name) HashDecision.Copy(targetName) else HashDecision.CopyAs(targetName)
}

data class SizedFile(val path: String, val size: Long)

data class SizeMismatch(val path: String, val expected: Long, val actual: Long)

data class ConsistencyReport(
    val expectedCount: Int,
    val actualCount: Int,
    val expectedBytes: Long,
    val actualBytes: Long,
    /** Attendus mais absents de la copie. */
    val missing: List<String>,
    /** Présents dans la copie mais non attendus. */
    val unexpected: List<String>,
    val sizeMismatches: List<SizeMismatch>,
) {
    val ok: Boolean
        get() = missing.isEmpty() && unexpected.isEmpty() && sizeMismatches.isEmpty() && expectedCount == actualCount
}

/** Contrôle de fin de sauvegarde : mêmes fichiers, mêmes tailles. */
fun verifyConsistency(expected: List<SizedFile>, actual: List<SizedFile>): ConsistencyReport {
    val actualSizes = actual.associate { it.path to it.size }
    val expectedPaths = expected.mapTo(HashSet()) { it.path }
    return ConsistencyReport(
        expectedCount = expected.size,
        actualCount = actual.size,
        expectedBytes = expected.sumOf { it.size },
        actualBytes = actual.sumOf { it.size },
        missing = expected.map { it.path }.filter { it !in actualSizes },
        unexpected = actual.map { it.path }.filter { it !in expectedPaths },
        sizeMismatches = expected.mapNotNull { file ->
            actualSizes[file.path]?.takeIf { it != file.size }?.let { SizeMismatch(file.path, file.size, it) }
        },
    )
}
