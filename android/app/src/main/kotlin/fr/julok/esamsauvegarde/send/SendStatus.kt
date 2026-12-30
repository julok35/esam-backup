/* Ce que l'onglet Envoi dit de la file : pourquoi elle n'avance pas, et quoi faire de chaque échec. Sans écran, donc testable seul. */
package fr.julok.esamsauvegarde.send

import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.formatRemaining
import fr.julok.esamsauvegarde.core.queue.Coming
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.NOT_THE_CARD_COPY
import fr.julok.esamsauvegarde.core.queue.LooseCopy
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.QueueRunner
import fr.julok.esamsauvegarde.core.queue.QueueSnapshot
import fr.julok.esamsauvegarde.core.queue.QueueTotals
import fr.julok.esamsauvegarde.core.queue.replacedCopies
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
    /** Vrai : seule une nouvelle sauvegarde de la carte répare, dans l'onglet Carte. */
    val needsBackup: Boolean = false,
    /** Vrai : aucun fichier de la file n'est en cause, seulement un exemplaire en trop dans Drive, faux ou pas contrôlé. */
    val onlyCleaning: Boolean = false,
    /** Vrai : c'est le dossier d'arrivée qui refuse, un autre peut convenir. */
    val otherFolder: Boolean = false,
)

/** Une ligne par cause : cent fichiers refusés pour la même raison ne demandent qu'un geste. Les fichiers à recopier d'abord. */
internal fun failureGroups(items: List<QueueItem>, loose: List<LooseCopy> = emptyList()): List<FailureGroup> {
    val settled = replacedCopies(items)
    val (replaced, failed) = items.filter { it.status == ItemStatus.FAILED }.partition { it.id in settled }
    // Sans fichier rattaché : le bon peut être arrivé, et figure alors déjà parmi les arrivés.
    val damaged = QueueRunner.damagedInDrive(items, loose.filter { it.isWrong })?.let {
        val arrived = items.all { item -> item.status.isArrived }
        val many = items.sumOf { item -> item.upload.damaged.size } + loose.count { copy -> copy.isWrong } > 1
        FailureGroup(
            if (!arrived) "Un fichier abîmé est resté dans Drive."
            else if (many) "Vos fichiers sont arrivés. D'autres, abîmés, sont à supprimer dans Drive."
            else "Vos fichiers sont arrivés. Un autre, abîmé, est à supprimer dans Drive.",
            it, canRetry = false, items = emptyList(), onlyCleaning = arrived,
        )
    }
    val unchecked = QueueRunner.uncheckedInDrive(loose)?.let {
        val arrived = items.all { item -> item.status.isArrived }
        FailureGroup(
            if (arrived) "Vos fichiers sont arrivés. Un envoi abandonné n'est pas contrôlé." else "Un envoi abandonné n'est pas contrôlé.",
            it, canRetry = false, items = emptyList(), onlyCleaning = true,
        )
    }
    val groups = listOfNotNull(damaged, unchecked) + failed.groupBy { it.problem.orEmpty() }.map { (problem, files) -> failureGroup(problem, files) }.sortedBy { it.canRetry }
    if (replaced.isEmpty()) return groups
    return groups + FailureGroup(
        "Rien à refaire : le fichier de la carte est arrivé dans Drive.",
        "Sa copie abîmée sur le SSD a été refaite depuis. Vous pouvez retirer cette ligne de la file.",
        canRetry = false, items = replaced, settled = true,
    )
}

private fun failureGroup(problem: String, items: List<QueueItem>): FailureGroup {
    fun group(cause: String, advice: String, canRetry: Boolean = true) = FailureGroup(cause, advice, canRetry, items)
    return when {
        // L'envoi l'a retiré de l'index du SSD (BackupMemory.distrustChanged) : la sauvegarde le recopie donc, à côté.
        problem.startsWith(NOT_THE_CARD_COPY) -> group(
            "Le contenu sur le SSD n'est plus identique à celui de la carte. Rien n'est envoyé.",
            "Gardez la carte. Refaites sa sauvegarde dans l'onglet Carte : relancer l'envoi ne sert à rien.",
            canRetry = false,
        ).copy(needsBackup = true)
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
            group(problem, "Appuyez sur « Choisir un autre dossier » : la liste est gardée. Relancer irait au même endroit.", canRetry = false)
                .copy(otherFolder = true)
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
    /** Le dossier d'arrivée est perdu : en choisir un autre passe avant la reprise. */
    val needsFolder: Boolean = false,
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
            // Le geste est le bouton du bas, « Se reconnecter à Drive » : le redire remplirait l'écran en grands caractères.
            "Google demande de nouveau votre accord. " +
                if (queue.settings.paused) "Ensuite, appuyez sur « Reprendre l'envoi »." else "L'envoi reprendra ensuite tout seul.",
            Tone.WARNING, "Envoi arrêté : reconnectez-vous à Drive. $left", needsResume = true, needsLogin = true,
        )
        blocked != null -> Standing(blocked, Tone.WARNING, "Envoi arrêté, action nécessaire. $left", needsResume = true, needsFolder = queue.settings.needsAnotherFolder)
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
