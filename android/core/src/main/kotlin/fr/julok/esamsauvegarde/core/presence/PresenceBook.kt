// Calcule les trois voyants d'un fichier, à partir des supports lus et des transferts en cours.
package fr.julok.esamsauvegarde.core.presence

import fr.julok.esamsauvegarde.core.backup.CopyStage
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.canComeFrom
import fr.julok.esamsauvegarde.core.metrics.percentDone
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.SendPlan

/** Fichier de la carte en cours de copie vers le SSD. */
data class CopyInProgress(val path: String, val stage: CopyStage)

/** Ce qui bouge depuis la lecture des supports. */
data class Activity(
    val copy: CopyInProgress? = null,
    val queue: List<QueueItem> = emptyList(),
    /** Envois en cours, par numéro de fichier dans la file. */
    val sending: Map<Long, FileProgress> = emptyMap(),
    /**
     * Envois ([fr.julok.esamsauvegarde.core.drive.UploadState.attemptId]) déjà arrivés avant la dernière
     * lecture de Drive. Un envoi arrivé depuis compte comme présent ; un ancien doit être dans la liste.
     * Null tant que Drive n'a jamais été lu : rien ne dit alors de quand datent ces envois.
     */
    val arrivedBefore: Set<String>? = null,
    /** Une sauvegarde de carte est en cours, même entre deux fichiers : ce qui manque encore attend son tour. */
    val backupRunning: Boolean = false,
)

/**
 * Le vert exige une preuve : empreinte identique, calculée à la lecture de la carte et relue sur le SSD,
 * ou donnée par Drive. Un support qui ne répond pas donne [Signal.UNKNOWN], jamais « absent ».
 */
class PresenceBook(private val inventory: Inventory, private val activity: Activity = Activity()) {
    private val queueBySha by lazy { activity.queue.filter { it.upload.sha256 != null }.groupBy { it.upload.sha256 } }
    private val queueByUri by lazy { activity.queue.groupBy { it.parts.first().uri } }
    private val queueByName by lazy { activity.queue.groupBy { it.name to it.size } }

    /** Au moins un fichier de la carte a déjà été copié sur ce SSD. */
    private val cardAlreadySaved by lazy {
        val card = inventory.card
        card != null && inventory.ssd?.index?.entries.orEmpty().any(card::hasOriginalOf)
    }

    /**
     * Le SSD est lu et rien n'y attendait ce fichier : carte jamais sauvegardée dessus, ou sauvegarde en cours. Une fois
     * la carte sauvegardée, un fichier sans copie est un manque. Au moindre doute, faux : mieux vaut alerter à tort.
     * Une carte réutilisée sans formatage garde donc du rouge sur ses nouveaux fichiers (décision de Julok, 30 décembre 2026).
     */
    private fun neverExpected(file: SeenFile): Boolean {
        val ssd = inventory.ssd ?: return false
        return file.place == Place.CARD && inventory.card != null && !ssd.indexLost &&
            ssd.index.byNameAndSize(file.name, file.size).isEmpty() && (activity.backupRunning || !cardAlreadySaved)
    }

    /** Ce qui relie un fichier vu à ses copies. */
    private class Trace(val file: SeenFile, val hashes: Set<String>, val entries: List<IndexEntry>)

    fun of(file: SeenFile): Map<Place, Presence> {
        val trace = trace(file)
        return mapOf(Place.CARD to card(trace), Place.SSD to ssd(trace), Place.DRIVE to drive(trace))
    }

    private fun trace(file: SeenFile): Trace {
        val index = inventory.ssd?.index
        val hashes = when (file.place) {
            Place.CARD -> file.mtime?.takeIf { it > 0 && (index == null || inventory.card?.isAmbiguous(file, index) != true) }
                ?.let { index?.quickMatches(file.name, file.size, it) }.orEmpty().filter { it.canComeFrom(file.path, file.mtime) }.map { it.sha256 }
            Place.SSD -> listOfNotNull(
                indexed(file)?.sha256
                    // Copié à la main : seule son empreinte calculée pour l'envoi est connue.
                    ?: queueByUri[file.key]?.lastOrNull { it.size == file.size && it.upload.lastModified == file.mtime }?.upload?.sha256,
            )
            Place.DRIVE -> listOfNotNull(file.sha256)
        }.toSet()
        return Trace(file, hashes, hashes.flatMap { index?.bySha(it).orEmpty() })
    }

    /** Entrée de l'index qui décrit bien ce fichier du SSD. */
    private fun indexed(file: SeenFile): IndexEntry? =
        file.path?.let { inventory.ssd?.entryAt(it) }?.takeIf { it.size == file.size && (it.parts ?: 1) == file.parts }

    private fun card(trace: Trace): Presence {
        val file = trace.file
        if (file.place == Place.CARD) return Presence(Signal.CONFORM, "Fichier original.")
        val card = inventory.card ?: return Presence(Signal.UNKNOWN, "Carte non lue, présence inconnue.")
        return when {
            trace.entries.any(card::hasOriginalOf) -> Presence(Signal.CONFORM, "Original présent.")
            card.hasSimilar(file.name, file.size) || trace.entries.any { card.hasSimilar(it.name, it.size) } ->
                Presence(Signal.UNPROVEN, "Même nom et même taille, contenu jamais comparé.")
            else -> Presence(Signal.ABSENT, "Pas sur cette carte.")
        }
    }

    private fun ssd(trace: Trace): Presence {
        val file = trace.file
        val copy = activity.copy
        val copying = copy != null &&
            if (file.place == Place.CARD) file.path == copy.path else file.place == Place.SSD && SendPlan.isIncomplete(file.name)
        if (copying) {
            return if (copy.stage == CopyStage.CHECKING) Presence(Signal.CHECKING, "Relecture de contrôle en cours.")
            else Presence(Signal.TRANSFERRING, "Copie en cours.")
        }
        val ssd = inventory.ssd ?: return Presence(Signal.UNKNOWN, "SSD non lu, présence inconnue.")
        if (file.place == Place.SSD) {
            return when {
                SendPlan.isIncomplete(file.name) -> Presence(Signal.ABSENT, "Copie inachevée : elle ne compte pas.")
                indexed(file) != null -> VERIFIED_COPY
                file.path?.let(ssd::entryAt) != null -> Presence(Signal.DIFFERENT, "Présent, mais différent de la copie contrôlée.")
                else -> Presence(Signal.UNPROVEN, "Présent, mais pas copié ni contrôlé par l'appli.")
            }
        }
        val held = trace.entries.map(ssd::holds)
        return when {
            true in held -> VERIFIED_COPY
            null in held -> Presence(Signal.UNKNOWN, "Le SSD ne répond plus, présence inconnue.")
            held.isNotEmpty() -> Presence(Signal.ABSENT, "Copié auparavant, mais introuvable sur ce SSD.")
            ssd.index.byNameAndSize(file.name, file.size).any { ssd.holds(it) == true } ->
                Presence(Signal.UNPROVEN, "Même nom et même taille, contenu jamais comparé.")
            // Envoyé depuis un SSD, donc pas « absent », mais l'index ne dit pas lequel.
            trace.hashes.any { it in queueBySha } -> Presence(Signal.UNPROVEN, "Envoyé depuis un SSD, copie jamais contrôlée.")
            neverExpected(file) -> Presence(Signal.NOT_YET, "Pas encore copié sur ce SSD.")
            else -> Presence(Signal.ABSENT, "Pas copié par l'appli sur ce SSD.")
        }
    }

    private fun drive(trace: Trace): Presence {
        val file = trace.file
        if (file.place == Place.DRIVE) return onDrive(trace)
        val items = queued(trace)
        val before = activity.arrivedBefore
        val fresh = before != null && items.any { it.status.isArrived && it.upload.attemptId !in before }
        val drive = inventory.drive
        if (fresh || drive != null && trace.hashes.any { drive.hasContent(it, file.size) }) return VERIFIED_UPLOAD

        items.firstOrNull { it.id in activity.sending && !it.status.isArrived }?.let { return sending(it) }
        val waiting = items.firstOrNull { it.status == ItemStatus.PENDING }
        if (waiting?.upload?.fileId != null) return Presence(Signal.UNPROVEN, "Envoyé, contrôle à terminer.")
        val failed = items.firstOrNull { it.status == ItemStatus.FAILED }
        val arrived = items.any { it.status.isArrived }
        if (drive == null) {
            return Presence(
                Signal.UNKNOWN,
                if (arrived) "Envoyé et vérifié par l'appli, mais Drive n'a pas pu être relu."
                else if (waiting != null) "En attente d'envoi. Drive non lu." else "Drive non lu, présence inconnue.",
            )
        }
        val similar = drive.similar(file.name, file.size)
        return when {
            similar.any { it.sha256 == null } -> GOOGLE_CHECKING
            similar.isNotEmpty() && trace.hashes.isEmpty() ->
                Presence(Signal.UNPROVEN, "Même nom et même taille, contenu jamais comparé.")
            // Un premier envoi attend son tour. Déjà arrivé une fois, il devrait être là.
            waiting != null -> Presence(if (arrived || failed != null) Signal.ABSENT else Signal.NOT_YET, "En attente d'envoi.")
            failed != null -> Presence(Signal.ABSENT, listOfNotNull("Échec de l'envoi.", failed.problem).joinToString(" "))
            arrived || trace.hashes.any { it in inventory.ssd?.sentBefore.orEmpty() } -> Presence(Signal.ABSENT, "Envoyé auparavant, mais introuvable dans Drive.")
            neverSent(trace) && !drive.mayHaveReceived(file.name, file.size) -> Presence(Signal.NOT_YET, "Pas encore envoyé vers Drive.")
            else -> Presence(Signal.ABSENT, "Pas envoyé par l'appli.")
        }
    }

    /** Ce fichier n'est pas dans la file. Sur la carte : s'il manque déjà sur le SSD, il manque aussi dans Drive. */
    private fun neverSent(trace: Trace): Boolean {
        val file = trace.file
        // La file a pu être vidée depuis : la fiche de la carte, elle, garde ce que Drive a confirmé.
        val sent = inventory.ssd?.sentBefore ?: return false
        if (trace.hashes.any { it in sent }) return false
        return when (file.place) {
            Place.CARD -> when {
                // Sans empreinte, un envoi du même nom et de la même taille était peut-être le sien.
                file.name to file.size in queueByName -> false
                trace.entries.isNotEmpty() -> true
                else -> neverExpected(file)
            }
            Place.SSD -> !SendPlan.isIncomplete(file.name)
            Place.DRIVE -> false
        }
    }

    /** Fichier vu dans Drive : son empreinte doit être celle d'un original connu. */
    private fun onDrive(trace: Trace): Presence {
        val uploading = activity.queue.any { it.status == ItemStatus.PENDING && it.upload.fileId == trace.file.key }
        return when {
            uploading -> Presence(Signal.CHECKING, "Contrôle de conformité en cours.")
            trace.hashes.isEmpty() -> GOOGLE_CHECKING
            trace.entries.isNotEmpty() || queued(trace).any { it.status.isArrived } -> VERIFIED_UPLOAD
            inventory.ssd == null -> Presence(Signal.UNPROVEN, "Présent. Branchez le SSD pour contrôler sa conformité.")
            else -> Presence(Signal.UNPROVEN, "Présent, mais aucun original connu pour le comparer.")
        }
    }

    private fun queued(trace: Trace): List<QueueItem> {
        val file = trace.file
        val byUri = if (file.place == Place.SSD) queueByUri[file.key].orEmpty().filter { it.size == file.size } else emptyList()
        // Sans empreinte d'un côté ou de l'autre, le nom suffit pour suivre un envoi, jamais pour le dire vérifié.
        val byName = if (file.place != Place.CARD) emptyList()
        else queueByName[file.name to file.size].orEmpty().filter { !it.status.isArrived && (it.upload.sha256 == null || trace.hashes.isEmpty()) }
        return (trace.hashes.flatMap { queueBySha[it].orEmpty() } + byUri + byName).distinctBy { it.id }
    }

    private fun sending(item: QueueItem): Presence {
        val progress = activity.sending.getValue(item.id)
        return when (progress.stage) {
            FileProgress.Stage.PREPARING -> Presence(Signal.TRANSFERRING, "Envoi en préparation.")
            FileProgress.Stage.SENDING ->
                Presence(Signal.TRANSFERRING, "Envoi en cours : ${percentDone(progress.bytesDone, item.size) ?: 0} %.")
            FileProgress.Stage.CHECKING -> Presence(Signal.CHECKING, "Contrôle de conformité en cours.")
        }
    }

    private companion object {
        val VERIFIED_COPY = Presence(Signal.CONFORM, "Copie présente et vérifiée.")
        val VERIFIED_UPLOAD = Presence(Signal.CONFORM, "Présent, empreinte identique.")
        val GOOGLE_CHECKING = Presence(Signal.CHECKING, "Google calcule encore l'empreinte de ce fichier.")
    }
}
