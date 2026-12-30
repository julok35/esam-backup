/* Bilan de chaque carte, recalculé à partir de ce qui est vraiment sur la carte et sur le SSD. */
package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.card.CardRecord
import fr.julok.esamsauvegarde.core.index.PlanDecision

enum class CardState {
    /** Carte branchée sans aucun fichier. */
    EMPTY,

    /** Aucun de ses fichiers n'est sur ce SSD. */
    NEVER_SAVED,

    /** Il manque des fichiers sur le SSD, ou certains ne sont pas lisibles ou pas contrôlés. */
    INCOMPLETE,

    /** Tout est sur le SSD, mais pas tout dans Drive. */
    ONE_COPY,

    /** Tout est sur le SSD et dans Drive, empreintes comparées. */
    TWO_COPIES,
}

/**
 * Bilan d'une carte. [plugged] : calculé avec la carte branchée. Sinon, il vient de sa fiche : la carte a pu
 * resservir depuis, et rien n'autorise alors à la formater.
 */
data class CardBalance(
    /** Identifiant de la fiche, ou empreinte de la carte si elle n'a pas de fiche. */
    val cardId: String,
    /** Nom de l'appareil à la dernière sauvegarde. Null : carte sans fiche. */
    val label: String?,
    val lastImportAt: String?,
    val plugged: Boolean,
    val state: CardState,
    val files: Int,
    /** Fichiers absents du SSD, illisibles, ou à contrôler. */
    val missing: Int = 0,
    /** Fichiers sur le SSD, mais sans copie vérifiée dans Drive. */
    val notOnDrive: Int = 0,
) {
    val copies: Int
        get() = when (state) {
            CardState.EMPTY, CardState.NEVER_SAVED, CardState.INCOMPLETE -> 0
            CardState.ONE_COPY -> 1
            CardState.TWO_COPIES -> 2
        }

    /** Seul cas où l'écran peut dire « peut être formatée ». */
    val canFormat: Boolean get() = plugged && state == CardState.TWO_COPIES

    val advice: String
        get() = when (state) {
            CardState.EMPTY -> "Rien à sauvegarder : cette carte est vide."
            CardState.NEVER_SAVED -> "Ne pas formater : aucun fichier de cette carte n'est sur ce SSD."
            CardState.INCOMPLETE ->
                if (plugged) "Ne pas formater : ${files(missing)} de cette carte ${if (missing > 1) "ne sont pas sauvegardés" else "n'est pas sauvegardé"}."
                else "Ne pas formater : sauvegarde à refaire, des fichiers de cette carte manquent sur le SSD."
            CardState.ONE_COPY -> "Ne pas formater la carte : ${files(notOnDrive)} ${if (notOnDrive > 1) "n'ont" else "n'a"} qu'une copie vérifiée, sur le SSD."
            CardState.TWO_COPIES ->
                if (plugged) "Deux copies vérifiées, SSD et Drive : la carte peut être formatée dans l'appareil."
                else "Deux copies vérifiées, SSD et Drive. Rebranchez la carte avant de la formater : elle a pu resservir."
        }

    private fun files(n: Int) = "$n ${if (n > 1) "fichiers" else "fichier"}"

    companion object {
        /** Carte branchée et parcourue. Une carte inconnue dont tout est déjà sur le SSD a une copie. */
        fun of(prepared: PreparedBackup): CardBalance {
            val matched = prepared.plan.files.filter { it.decision == PlanDecision.SKIP_QUICK }.mapNotNull { it.match }
            val unreadable = prepared.scan.unreadable.size
            val missing = prepared.scan.files.size - matched.size + unreadable
            val card = prepared.record
            val onDrive = card?.onDrive.orEmpty()
            val notOnDrive = matched.count { it.sha256 !in onDrive }
            val files = prepared.scan.files.size + unreadable
            val state = when {
                prepared.scan.isPartial -> CardState.INCOMPLETE
                files == 0 -> CardState.EMPTY
                matched.isEmpty() && card == null -> CardState.NEVER_SAVED
                missing > 0 -> CardState.INCOMPLETE
                notOnDrive > 0 -> CardState.ONE_COPY
                else -> CardState.TWO_COPIES
            }
            return CardBalance(
                card?.id ?: prepared.fingerprint.id, card?.label, card?.lastImportAt,
                plugged = true, state, files, missing, notOnDrive,
            )
        }

        /** Toutes les cartes connues de ce SSD, contrôlées fichier par fichier, la plus récente d'abord. N'écrit rien. */
        fun all(ssd: BackupStore): List<CardBalance> {
            val cards = CardBook(ssd).load().orEmpty()
            val wanted = cards.flatMapTo(HashSet()) { it.contents.orEmpty() }
            val indexes = IndexStore(ssd)
            val index = indexes.peek()
            val sizes = index.entries.filter { it.sha256 in wanted }.mapTo(HashSet()) { it.size }
            val present = indexes.dropMissing(index, sizes).entries.mapTo(HashSet()) { it.sha256 }
            return cards.sortedByDescending { it.lastImportAt.orEmpty() }.map { of(it, present) }
        }

        private fun of(card: CardRecord, present: Set<String>): CardBalance {
            // Fiche d'une version plus ancienne, sans la liste des fichiers : rien à contrôler, donc rien à promettre.
            val contents = card.contents.orEmpty()
            val missing = contents.count { it !in present }
            val notOnDrive = contents.count { it !in card.onDrive.orEmpty() }
            val state = when {
                contents.isEmpty() || missing > 0 || card.pendingNewContent -> CardState.INCOMPLETE
                notOnDrive > 0 -> CardState.ONE_COPY
                else -> CardState.TWO_COPIES
            }
            return CardBalance(card.id, card.label, card.lastImportAt, plugged = false, state, contents.size, missing, notOnDrive)
        }
    }
}
