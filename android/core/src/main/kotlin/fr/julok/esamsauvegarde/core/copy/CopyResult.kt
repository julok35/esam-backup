package fr.julok.esamsauvegarde.core.copy

import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide

enum class CopyStep { OPENING, CREATING, COPYING, SYNCING, VERIFYING, COMMITTING }

/** Mesures d'un essai, pour le journal. Une valeur null n'a pas été atteinte ou est inconnue. */
data class CopyReport(
    val size: Long? = null,
    val bytesRead: Long? = null,
    val bytesVerified: Long? = null,
    val sha256: String? = null,
    val freeBytes: Long? = null,
    val copyMs: Long? = null,
    val syncMs: Long? = null,
    val verifyMs: Long? = null,
    val commitMs: Long? = null,
    /** Temps de travail de chaque fil pendant la copie : le plus élevé est le frein. */
    val readBusyMs: Long? = null,
    val hashBusyMs: Long? = null,
    val writeBusyMs: Long? = null,
    val verificationMethod: String? = null,
    val bytesFromDevice: Long? = null,
)

/** Ce qui reste sur le SSD après un échec ou une annulation. */
sealed interface Leftover {
    /** Aucun fichier n'a été créé. */
    data object Nothing : Leftover

    /** La copie incomplète a été supprimée. */
    data object Deleted : Leftover

    /** La copie incomplète est restée, ou rien ne prouve qu'elle a disparu. */
    data class Incomplete(val name: String) : Leftover

    /**
     * Empreintes identiques, mais le nom définitif n'est pas confirmé : le fichier est conservé, sous
     * [name] ou déjà sous [finalName]. [proven] : la relecture venait bien du SSD.
     */
    data class VerifiedNotFinalized(val name: String, val finalName: String, val proven: Boolean) : Leftover
}

enum class FailureReason { STORAGE, SIZE_MISMATCH, HASH_MISMATCH, INTERNAL }

data class CopyFailure(
    val step: CopyStep,
    val reason: FailureReason,
    val side: StorageSide,
    val problem: StorageProblem,
    val detail: String,
    val cause: Throwable? = null,
)

/** Résultat d'une copie. Les constructeurs sont internes : seul le moteur peut annoncer une réussite. */
sealed interface CopyResult {
    val report: CopyReport

    /** Copie identique, et relecture prouvée depuis le SSD. */
    class Verified internal constructor(
        val finalName: String,
        val sha256: String,
        override val report: CopyReport,
    ) : CopyResult

    /** Copie identique, mais rien ne prouve que la relecture vient du SSD. */
    class MatchUnproven internal constructor(
        val finalName: String,
        val sha256: String,
        override val report: CopyReport,
    ) : CopyResult

    class Cancelled internal constructor(
        val step: CopyStep,
        val leftover: Leftover,
        override val report: CopyReport,
    ) : CopyResult

    class Failed internal constructor(
        val failure: CopyFailure,
        val leftover: Leftover,
        override val report: CopyReport,
    ) : CopyResult
}

/** Résultat du contrôle d'une copie déjà faite. */
sealed interface RecheckResult {
    val report: CopyReport

    /** Contenu identique. [proven] : la lecture vient du SSD, par le compteur ou par le débranchement. */
    class Match internal constructor(val proven: Boolean, override val report: CopyReport) : RecheckResult

    class Cancelled internal constructor(override val report: CopyReport) : RecheckResult

    class Failed internal constructor(val failure: CopyFailure, override val report: CopyReport) : RecheckResult
}

object ReadProof {
    /** Vrai si au moins 99 % du fichier est venu du support. Compteur inconnu : pas de preuve. */
    fun isFromDevice(size: Long, bytesFromDevice: Long?): Boolean =
        bytesFromDevice != null && bytesFromDevice >= size - size / 100
}
