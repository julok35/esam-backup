package fr.julok.esamsauvegarde.core.card

/*
 * Fiche et statut d'une carte : sauvegardée, puis archivée (confirmation à la main), puis libre.
 * Tant qu'une carte n'est pas libre : « Ne pas formater ».
 */

enum class CardStatus { SAVED, ARCHIVED, FREE }

data class ImportStats(
    /** Instant de fin de la sauvegarde, ISO 8601. */
    val at: String,
    val files: Int,
    val bytes: Long,
    val durationMs: Long,
    val readErrors: Int,
)

/**
 * Fichier de la carte dont le contenu est sur le SSD à un autre titre : même contenu deux fois sur la carte, ou
 * autre nom, autre date. Son empreinte a été calculée à la lecture de la carte.
 */
data class ProvenFile(val relativePath: String, val size: Long, val mtime: Long, val sha256: String)

data class CardRecord(
    /** Identifiant de la première empreinte : reste le même si l'empreinte évolue. */
    val id: String,
    override val fingerprint: CardFingerprint,
    /** Nom donné par l'utilisateur (« Carte drone 1 »). */
    val label: String? = null,
    val status: CardStatus,
    val statusChangedAt: String,
    /** Vrai si de nouveaux fichiers ont été vus et pas encore sauvegardés. */
    val pendingNewContent: Boolean = false,
    val lastImportAt: String? = null,
    val archivedConfirmedAt: String? = null,
    /** Sauvegardes de cette carte, de la plus ancienne à la plus récente. */
    val history: List<ImportStats> = emptyList(),
    /** Empreintes SHA-256 de tous ses fichiers à la dernière sauvegarde complète. Null : fiche d'une version plus ancienne. */
    val contents: Set<String>? = null,
    /** Empreintes confirmées par Drive pour les fichiers de cette carte. Null : fiche d'une version plus ancienne. */
    val onDrive: Set<String>? = null,
    /** Fichiers que leur nom, leur taille et leur date ne suffisent pas à retrouver dans l'index. */
    val proven: List<ProvenFile> = emptyList(),
) : KnownCard

/** Nombre de sauvegardes gardées dans l'historique. */
const val MAX_HISTORY = 50

/** Nouvelle fiche, à la fin de la première sauvegarde réussie. */
fun createCardRecord(fingerprint: CardFingerprint, at: String, label: String? = null): CardRecord =
    CardRecord(fingerprint.id, fingerprint, label, CardStatus.SAVED, statusChangedAt = at, lastImportAt = at)

/** Ajoute une sauvegarde à l'historique, limité aux [MAX_HISTORY] dernières. */
fun recordImportStats(card: CardRecord, stats: ImportStats): CardRecord =
    card.copy(history = (card.history + stats).takeLast(MAX_HISTORY))

sealed interface CardAction {
    val at: String

    /** Sauvegarde terminée sans erreur bloquante. [newFiles] : fichiers réellement copiés. */
    data class ImportDone(override val at: String, val newFiles: Int) : CardAction

    /** Passage à « archivée », à la main : exige la confirmation. */
    data class MarkArchived(override val at: String, val confirmed: Boolean) : CardAction

    /** Passage à « libre » (formatable), seulement depuis « archivée ». */
    data class MarkFree(override val at: String) : CardAction

    /** De nouveaux fichiers ont été vus sur la carte, avant leur copie. */
    data class NewContentSeen(override val at: String) : CardAction
}

enum class CardRefusal(val userMessage: String) {
    CONFIRMATION_REQUIRED("Confirmez d'abord que les médias de cette carte sont copiés ailleurs que sur le SSD."),
    NOT_ARCHIVED("Cette carte doit d'abord être marquée « archivée » avant de pouvoir être formatée."),
    ALREADY_FREE("Cette carte est déjà marquée « libre »."),
    PENDING_NEW_CONTENT("De nouveaux fichiers sont présents sur cette carte : sauvegardez-la d'abord, puis marquez-la archivée."),
}

/** Changement de statut interdit. [userMessage] est affiché tel quel. */
class CardTransitionException(val refusal: CardRefusal, val from: CardStatus, val action: CardAction) :
    Exception("$refusal : ${action::class.java.simpleName} depuis $from") {
    val userMessage: String get() = refusal.userMessage
}

/**
 * Applique [action] et retourne la nouvelle fiche, ou lève [CardTransitionException] :
 * - sauvegarde terminée : repasse à « sauvegardée » si des fichiers ont été copiés ou attendaient
 *   de l'être, sinon statut inchangé ;
 * - nouveau contenu : une carte archivée ou libre repasse aussitôt à « sauvegardée » ;
 * - archivée : sur confirmation, refusé depuis « libre » ou si du nouveau contenu attend ;
 * - libre : seulement depuis « archivée ».
 */
fun transitionCard(card: CardRecord, action: CardAction): CardRecord {
    fun refuse(refusal: CardRefusal): Nothing = throw CardTransitionException(refusal, card.status, action)
    return when (action) {
        is CardAction.ImportDone -> {
            val changed = action.newFiles > 0 || card.pendingNewContent
            val next = if (changed) card.withStatus(CardStatus.SAVED, action.at) else card
            next.copy(pendingNewContent = false, lastImportAt = action.at)
        }
        is CardAction.NewContentSeen -> card.withStatus(CardStatus.SAVED, action.at).copy(pendingNewContent = true)
        is CardAction.MarkArchived -> when {
            !action.confirmed -> refuse(CardRefusal.CONFIRMATION_REQUIRED)
            card.status == CardStatus.FREE -> refuse(CardRefusal.ALREADY_FREE)
            card.pendingNewContent -> refuse(CardRefusal.PENDING_NEW_CONTENT)
            card.status == CardStatus.ARCHIVED -> card
            else -> card.withStatus(CardStatus.ARCHIVED, action.at).copy(archivedConfirmedAt = action.at)
        }
        is CardAction.MarkFree -> when (card.status) {
            CardStatus.FREE -> refuse(CardRefusal.ALREADY_FREE)
            CardStatus.SAVED -> refuse(CardRefusal.NOT_ARCHIVED)
            CardStatus.ARCHIVED -> card.withStatus(CardStatus.FREE, action.at)
        }
    }
}

private fun CardRecord.withStatus(status: CardStatus, at: String) =
    if (status == this.status) this else copy(status = status, statusChangedAt = at)

data class StatusDisplay(val label: String, val canFormat: Boolean, /** Phrase d'explication courte. */ val detail: String) {
    val advice: String get() = if (canFormat) "Formatable" else "Ne pas formater"
}

/** Textes pour l'écran. Seul le statut « libre », sans nouveau contenu, autorise le formatage. */
fun displayStatus(card: CardRecord): StatusDisplay = when {
    card.pendingNewContent ->
        StatusDisplay("Sauvegarde à terminer", false, "De nouveaux fichiers sont sur la carte : lancez la sauvegarde.")
    card.status == CardStatus.SAVED -> StatusDisplay(
        "Sauvegardée",
        false,
        "Copiée sur le SSD seulement. Gardez la carte tant que les médias ne sont pas copiés ailleurs.",
    )
    card.status == CardStatus.ARCHIVED -> StatusDisplay(
        "Archivée",
        false,
        "Copiée sur le SSD et ailleurs. Marquez-la libre quand vous voulez la réutiliser.",
    )
    else -> StatusDisplay("Libre", true, "La carte peut être formatée dans l'appareil.")
}
