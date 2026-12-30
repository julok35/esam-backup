/* Ce que l'onglet Envoi dit de la file : pourquoi elle n'avance pas, et quoi faire de chaque échec. Sans écran, donc testable seul. */
package fr.julok.esamsauvegarde.send

import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.formatRemaining
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueRunner
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.QueueTotals
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files

/** Une cause d'échec, ce qu'il faut faire, et les fichiers concernés. */
internal data class FailureGroup(
    val cause: String,
    val advice: String,
    /** Faux : relancer l'envoi ne peut pas réussir. */
    val canRetry: Boolean,
    val items: List<QueueItem>,
    /** Vrai : le bon fichier est déjà dans Drive, il n'y a plus rien à réparer. */
    val settled: Boolean = false,
)

/** Même début que la phrase du moteur (DriveUpload), dont la file ne garde que le texte. Un test vérifie qu'elle n'a pas changé. */
private const val NOT_THE_CARD_COPY = "Ce fichier du SSD n'est plus identique à celui de la carte."

/** Le fichier du SSD a changé depuis la copie de la carte : seule la carte a encore le bon. */
internal val QueueItem.needsRecopy: Boolean
    get() = status == ItemStatus.FAILED && problem?.startsWith(NOT_THE_CARD_COPY) == true

/** Une ligne par cause : cent fichiers refusés pour la même raison ne demandent qu'un geste. Les fichiers à recopier d'abord. */
internal fun failureGroups(items: List<QueueItem>): List<FailureGroup> {
    // La nouvelle copie porte un autre nom sur le SSD, donc une autre ligne de la file : l'empreinte les relie. Arrivée
    // d'un envoi plus ancien, elle ne prouverait pas que le SSD a de nouveau le bon fichier.
    val arrivedAt = items.filter { it.status.isArrived }.groupBy({ it.upload.sha256 }, { it.upload.startedAtMs }).mapValues { it.value.max() }
    val (replaced, failed) = items.filter { it.status == ItemStatus.FAILED }.partition {
        it.needsRecopy && it.upload.expectedSha256 != null && (arrivedAt[it.upload.expectedSha256] ?: 0) > it.upload.startedAtMs
    }
    // Sans fichier rattaché : le bon peut être arrivé, et figure alors déjà parmi les arrivés.
    val damaged = QueueRunner.damagedInDrive(items)?.let {
        FailureGroup("Un fichier abîmé est resté dans Drive sous un nom normal.", it, canRetry = false, items = emptyList())
    }
    val groups = listOfNotNull(damaged) + failed.groupBy { it.problem.orEmpty() }.map { (problem, files) -> failureGroup(problem, files) }.sortedBy { it.canRetry }
    if (replaced.isEmpty()) return groups
    return groups + FailureGroup(
        "Copie abîmée sur le SSD, refaite depuis : le fichier de la carte est arrivé dans Drive.",
        "Rien à refaire. Vous pouvez retirer cette ligne de la file.",
        canRetry = false, items = replaced, settled = true,
    )
}

private fun failureGroup(problem: String, items: List<QueueItem>): FailureGroup {
    fun group(cause: String, advice: String, canRetry: Boolean = true) = FailureGroup(cause, advice, canRetry, items)
    return when {
        // L'envoi l'a retiré de l'index du SSD (BackupMemory.distrustChanged) : la sauvegarde le recopie donc, à côté.
        problem.startsWith(NOT_THE_CARD_COPY) -> group(
            "Le contenu sur le SSD n'est plus identique à celui de la carte. Rien n'est envoyé.",
            "Gardez la carte : relancer l'envoi ne sert à rien. Refaites la sauvegarde de cette carte dans l'onglet Carte.",
            canRetry = false,
        )
        problem == UNREADABLE_LINE -> group(
            problem,
            "Gardez la carte. Ajoutez de nouveau ce fichier à l'envoi : s'il est déjà arrivé, il ne sera pas envoyé en double. " +
                "Retirez ensuite cette ligne si elle est encore là.",
            canRetry = false,
        )
        problem.startsWith("Le fichier reçu par Drive était différent") -> group(
            "Le fichier reçu par Drive était différent de celui du SSD.",
            "Relancez : il sera renvoyé en entier. Si Drive montre un fichier marqué « (abîmé, ne pas utiliser) », ne vous en servez pas.",
        )
        problem.startsWith("Fichier introuvable sur le SSD") -> group(
            "Fichier introuvable sur le SSD.",
            "Il a été déplacé, renommé ou supprimé. Remettez-le à sa place, puis relancez. Gardez la carte en attendant.",
        )
        problem.startsWith("Lecture impossible sur le SSD") ->
            group("Lecture impossible sur le SSD.", "Débranchez puis rebranchez le SSD, et relancez. Gardez la carte en attendant.")
        problem.startsWith("Le fichier du SSD a changé") ->
            group(problem, "Fermez les applis qui l'utilisent, puis relancez.")
        problem.startsWith("Envoyé, mais Drive n'a pas confirmé") -> group(problem, "Relancez : il sera renvoyé en entier.")
        problem.startsWith("Google ne répond pas") -> group("Google ne répond pas correctement.", "Relancez quand le réseau est meilleur.")
        "econnectez-vous" in problem ->
            group(problem, "Dans les réglages, appuyez sur « Changer de compte ou de dossier », puis relancez.")
        problem.startsWith("Accès refusé") ->
            group(problem, "Demandez l'accès au responsable de Drive, puis relancez.")
        // Le dossier d'arrivée est gardé avec le fichier : relancer irait au même endroit.
        "hoisissez" in problem ->
            group(problem, "Relancer irait au même endroit : ajoutez de nouveau ces fichiers à l'envoi, vers un autre dossier.", canRetry = false)
        else -> group(
            problem.ifEmpty { "Cause inconnue." },
            "Relancez. Si l'échec revient, gardez la carte et envoyez ce fichier avec l'appli Google Drive.",
        )
    }
}

internal enum class NetworkState { NONE, NO_WIFI, READY }

/** Ce qu'Android sait de l'envoi, demandé tant que l'écran est visible : il ne prévient pas de lui-même. */
internal data class Surroundings(
    /** Vrai si Android lancera ou relancera l'envoi tout seul. */
    val scheduled: Boolean,
    val network: NetworkState,
)

/** Pourquoi la file n'avance pas, et ce que Julok doit faire, ou qu'il n'a rien à faire. */
internal data class Standing(
    val text: String,
    val tone: Tone,
    /** Une phrase, pour le rappel des autres onglets. */
    val short: String,
    /** Rien ne repartira sans un appui. */
    val needsResume: Boolean = false,
    val needsLogin: Boolean = false,
    /** Le réseau autorisé manque : le réglage des données mobiles peut débloquer. */
    val needsWifi: Boolean = false,
    /** Android attend avant de relancer : un appui évite l'attente. */
    val canHurry: Boolean = false,
)

/**
 * État d'une file qui a encore du travail et qu'aucun envoi ne fait avancer. [suspended] : phrase du dernier
 * envoi, s'il a été interrompu depuis l'ouverture de l'appli. Null tant qu'Android n'a pas répondu.
 */
internal fun standingOf(
    queue: QueueSnapshot, coming: Coming?, running: Boolean, copying: Boolean, around: Surroundings?, suspended: String? = null,
): Standing? {
    val left = remaining(queue, coming)
    val blocked = queue.settings.blockedBy
    return when {
        blocked != null && "reconnectez-vous" in blocked.lowercase() -> Standing(
            "Google demande de nouveau votre accord. Appuyez sur « Se reconnecter à Drive »" +
                if (queue.settings.paused) ", puis sur « Reprendre l'envoi »." else " : l'envoi reprendra ensuite tout seul.",
            Tone.WARNING, "Envoi arrêté : reconnectez-vous à Drive. $left", needsResume = true, needsLogin = true,
        )
        blocked != null -> Standing(blocked, Tone.WARNING, "Envoi arrêté, action nécessaire. $left", needsResume = true)
        queue.settings.paused -> Standing(
            "Envoi en pause, à votre demande. Appuyez sur « Reprendre l'envoi » : il reprendra où il en était.",
            Tone.WARNING, "Envoi en pause. $left", needsResume = true,
        )
        coming != null -> waiting("L'envoi partira dès le premier fichier copié et vérifié. Rien à faire.")
        running && copying -> waiting("L'envoi commencera quand la carte sera copiée. Rien à faire.")
        running -> waiting("L'envoi démarre.")
        around == null -> null
        !around.scheduled -> Standing(
            "L'envoi est arrêté, sans doute parce que l'appli a été fermée. Il ne repartira pas tout seul. $left " +
                "Appuyez sur « Reprendre l'envoi » : il reprendra où il en était.",
            Tone.WARNING, "Envoi arrêté. $left", needsResume = true,
        )
        around.network == NetworkState.NONE ->
            waiting("Pas d'Internet pour le moment. L'envoi partira tout seul dès le retour du réseau. Rien à faire.")
        around.network == NetworkState.NO_WIFI && !queue.settings.allowMobileData -> waiting(
            "Pas de Wi-Fi pour le moment. L'envoi partira tout seul dès qu'il y en aura. Pour ne pas attendre, autorisez les données mobiles.",
        ).copy(needsWifi = true)
        else -> waiting(suspended ?: "Android reprendra l'envoi dans un moment. Rien à faire.").copy(canHurry = true)
    }
}

/** Pourquoi rien ne part en ce moment alors que l'envoi travaille, ou null s'il avance. */
internal fun pauseWhileSending(
    queue: QueueSnapshot, coming: Coming?, live: Map<Long, FileProgress>, network: NetworkState?, nowMs: Long,
): Standing? {
    if (network == NetworkState.NONE) return waiting("Plus d'Internet pour le moment. L'envoi reprendra tout seul. Rien à faire.")
    val pending = queue.items.filter { it.status == ItemStatus.PENDING }
    if (live.isNotEmpty() || coming != null || pending.isEmpty() || pending.any { it.retryAtMs <= nowMs }) return null
    val cause = pending.mapTo(HashSet()) { it.problem }.singleOrNull() ?: "Les derniers essais n'ont pas abouti."
    val delay = formatRemaining(pending.minOf { it.retryAtMs } - nowMs)
    return waiting("$cause Nouvel essai automatique dans $delay. Rien à faire.")
}

private fun waiting(text: String) = Standing(text, Tone.INFO, text)

private fun remaining(queue: QueueSnapshot, coming: Coming?): String {
    val left = queue.items.count { it.status == ItemStatus.PENDING } + (coming?.files ?: 0)
    val totals = QueueTotals.of(queue.items.filter { it.status == ItemStatus.PENDING }, coming = coming)
    return "Reste ${files(left)} à envoyer, ${formatBytes(totals.bytes - totals.bytesArrived)}."
}

/** Rappel du dossier d'arrivée quand son année surprendrait. Null si tout est de l'année en cours. */
internal fun otherYearNote(rootName: String, interventionYear: Int, thisYear: Int): String? = when {
    interventionYear == thisYear || rootName.trim() != interventionYear.toString() -> null
    else -> "Intervention de $interventionYear : l'envoi ira dans le dossier « $rootName », pas dans celui de $thisYear."
}
