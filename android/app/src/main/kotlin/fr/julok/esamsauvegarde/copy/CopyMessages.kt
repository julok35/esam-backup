package fr.julok.esamsauvegarde.copy

import android.system.OsConstants
import fr.julok.esamsauvegarde.core.copy.CopyFailure
import fr.julok.esamsauvegarde.core.copy.FailureReason
import fr.julok.esamsauvegarde.core.copy.Leftover
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide

/** Phrases affichées telles quelles : dire quoi faire, sans jargon. */
internal object CopyMessages {
    const val BUSY = "Une copie est déjà en cours. Attendez sa fin ou arrêtez-la."
    const val KEEP_CARD = "C'est une seule copie : ne formatez pas la carte."
    const val UNPROVEN = "Copie identique à l'original, mais rien ne prouve encore qu'elle a été relue " +
        "sur le SSD. Laissez l'appli ouverte, débranchez le SSD, attendez que l'écran le constate, rebranchez-le, et appuyez sur " +
        "« Contrôler après rebranchement »."

    const val BOTH_GONE = "La carte et le SSD ne répondent plus. Rebranchez-les, puis recommencez la copie."

    fun copyMissing(name: String) = "« $name » n'est plus à sa place sur le SSD, qui répond pourtant. Il a pu être effacé, " +
        "déplacé ou renommé. Refaites une copie pour le contrôler."

    fun problem(side: StorageSide, problem: StorageProblem): String {
        val support = if (side == StorageSide.SOURCE) "la carte" else "le SSD"
        return when (problem) {
            StorageProblem.DISCONNECTED ->
                "Le téléphone ne trouve plus $support ou le fichier. Vérifiez le branchement, puis recommencez."
            StorageProblem.ACCESS_LOST ->
                "Android refuse l'accès. Choisissez de nouveau $support, puis recommencez."
            StorageProblem.NO_SPACE ->
                "Il n'y a pas assez de place sur le SSD. Utilisez un SSD avec plus de place libre."
            StorageProblem.NAME_TAKEN ->
                "Un fichier ou un dossier porte déjà ce nom sur le SSD. Rien n'a été remplacé. Recommencez."
            StorageProblem.IO_ERROR ->
                "Le téléphone n'arrive pas à utiliser $support. Vérifiez le câble, le hub et le lecteur, puis recommencez."
        }
    }

    fun failure(failure: CopyFailure): String = when {
        failure.reason == FailureReason.HASH_MISMATCH ->
            "Le fichier relu sur le SSD est différent de l'original. Cette copie n'est pas fiable. " +
                "Gardez la carte intacte et recommencez, si possible avec un autre câble."
        failure.reason == FailureReason.SIZE_MISMATCH && failure.side == StorageSide.SOURCE ->
            "Le fichier de la carte n'a pas la taille annoncée. Rebranchez la carte, choisissez-la de nouveau, puis recommencez."
        failure.reason == FailureReason.SIZE_MISMATCH ->
            "Le fichier du SSD n'a pas la bonne taille. Cette copie n'est pas fiable. Gardez la carte intacte et recommencez."
        failure.reason == FailureReason.INTERNAL ->
            "L'essai s'est arrêté à cause d'une erreur de l'appli. Gardez la carte intacte et exportez le journal."
        failure.cause?.findErrno()?.errno == OsConstants.EFBIG ->
            "Le format du SSD n'accepte pas un fichier aussi gros. Il faut un SSD au format exFAT."
        else -> problem(failure.side, failure.problem)
    }

    fun leftover(leftover: Leftover, folder: String?): String = when (leftover) {
        Leftover.Nothing -> ""
        Leftover.Deleted -> " La copie incomplète a été supprimée du SSD."
        is Leftover.Incomplete ->
            " Une copie incomplète, « ${leftover.name} », a pu rester sur le SSD dans ${folder.orEmpty()}. " +
                "Ne l'utilisez pas."
        is Leftover.VerifiedNotFinalized ->
            " La copie n'a pas pu être terminée. " +
                (if (leftover.proven) "Son contenu, relu sur le SSD, était identique à l'original. "
                else "Rien ne prouve qu'elle est bonne sur le SSD. ") +
                "Elle est conservée dans ${folder.orEmpty()}, sous le nom « ${leftover.name} » ou " +
                "« ${leftover.finalName} ». Ne vous y fiez pas : recommencez l'essai."
    }

    fun pending(pending: PendingCopy): String =
        "La dernière copie ne s'est pas terminée. Une copie incomplète, « ${pending.temporaryName} », a pu " +
            "rester sur le SSD dans ${pending.folder}. L'appli n'y touche pas : ne l'utilisez pas."
}
