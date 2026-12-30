package fr.julok.esamsauvegarde.copy

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import fr.julok.esamsauvegarde.core.copy.PickedFolder
import fr.julok.esamsauvegarde.core.copy.VolumeRules
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import fr.julok.esamsauvegarde.files.SupportNames
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class CopyUiState(
    val hasCard: Boolean = false,
    val hasSsd: Boolean = false,
    /** Noms donnés par Android aux supports choisis, si l'appli les a déjà vus branchés. */
    val cardName: String? = null,
    val ssdName: String? = null,
    val checking: Boolean = false,
    /** Null : carte pas encore parcourue. */
    val videos: List<CardVideo>? = null,
    val selected: CardVideo? = null,
    val done: DoneCopy? = null,
    val pending: PendingCopy? = null,
    val error: String? = null,
    /** SSD choisi mais pas encore accepté : question à poser, et dossier concerné. */
    val ssdQuestion: Pair<String, Uri>? = null,
)

/** État de l'écran de copie, gardé tant que l'appli vit. */
internal object CopyModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(CopyUiState())
    private val scans = AtomicInteger()
    private val reads = AtomicInteger()

    /** Numéro de la lecture affichée. Gardé par [publishing]. */
    private var shown = 0
    private val publishing = Any()
    val state: StateFlow<CopyUiState> = mutable.asStateFlow()

    /**
     * Relit ce qui est enregistré. Ne parcourt pas la carte. Deux lectures peuvent se croiser : la plus lente
     * n'efface pas ce qu'une lecture commencée après elle a montré. Aucune n'attend l'autre, car le fil de l'écran
     * appelle aussi ceci.
     */
    fun refresh(context: Context) {
        val read = reads.incrementAndGet()
        val app = context.applicationContext
        val memory = CopyMemory(app)
        val card = memory.card?.takeIf { app.contentResolver.canRead(it) }
        val ssd = memory.ssd?.takeIf { app.contentResolver.canRead(it) && app.contentResolver.canWrite(it) }
        val pending = if (CopyService.isBusy) null else memory.pending
        val cardName = card?.let { SupportNames.of(app, it) }
        val ssdName = ssd?.let { SupportNames.of(app, it) }
        val done = memory.done
        synchronized(publishing) {
            if (read < shown) return
            shown = read
            mutable.update {
                it.copy(hasCard = card != null, hasSsd = ssd != null, cardName = cardName, ssdName = ssdName, done = done, pending = pending)
            }
        }
    }

    fun error(message: String?) = mutable.update { it.copy(error = message) }

    fun select(video: CardVideo) = mutable.update { it.copy(selected = video) }

    fun forgetPending(context: Context) {
        CopyMemory(context).pending = null
        refresh(context)
    }

    fun pickCard(context: Context, tree: Uri) = check(context) { app, resolver, memory ->
        val picked = Documents.describe(resolver, tree, StorageSide.SOURCE)
        val ssd = memory.ssd?.let { pickedVolume(it) }
        VolumeRules.cardProblem(picked, ssd)?.let { return@check it }
        resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Une ancienne autorisation d'écriture sur ce support, même sur un autre dossier, est rendue.
        resolver.persistedUriPermissions
            .filter { it.isWritePermission && it.uri.volumeId().equals(picked.volume, ignoreCase = true) }
            .forEach { resolver.releasePersistableUriPermission(it.uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        if (resolver.canWrite(tree)) return@check "La carte n'a pas pu être mise en lecture seule. Elle n'est pas utilisée."
        memory.card = tree
        mutable.update { it.copy(videos = null, selected = null) }
        refresh(app)
        null
    }

    fun forgetSsdQuestion() = mutable.update { it.copy(ssdQuestion = null) }

    fun pickSsd(context: Context, tree: Uri, confirmed: Boolean = false) = check(context) { app, resolver, memory ->
        val picked = Documents.describe(resolver, tree, StorageSide.DESTINATION)
        val card = memory.card?.let { pickedVolume(it) }
        mutable.update { it.copy(ssdQuestion = null) }
        VolumeRules.ssdProblem(picked, card)?.let { return@check it }
        val question = if (confirmed) null else VolumeRules.ssdConfirmation(picked)
        if (question != null) {
            mutable.update { it.copy(ssdQuestion = question to tree) }
            return@check null
        }
        resolver.takePersistableUriPermission(
            tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        memory.ssd = tree
        refresh(app)
        null
    }

    fun rescan(context: Context) = check(context) { _, resolver, memory ->
        val card = memory.card ?: return@check "Choisissez d'abord la carte."
        scan(resolver, card)
        null
    }

    private fun scan(resolver: ContentResolver, tree: Uri) {
        val videos = Card(resolver, tree).listVideos()
        mutable.update { it.copy(videos = videos, selected = videos.firstOrNull()) }
    }

    /** Travail sur les dossiers, hors du fil principal. [block] retourne un refus, ou null. */
    private fun check(context: Context, block: (Context, ContentResolver, CopyMemory) -> String?) {
        val app = context.applicationContext
        val current = scans.incrementAndGet()
        mutable.update { it.copy(checking = true, error = null) }
        scope.launch(Dispatchers.IO) {
            val problem = try {
                block(app, app.contentResolver, CopyMemory(app))
            } catch (error: StorageException) {
                CopyMessages.problem(error.side, error.problem)
            } catch (_: SecurityException) {
                "Android refuse l'accès à ce support. Choisissez-le de nouveau."
            }
            mutable.update {
                it.copy(checking = scans.get() != current, error = problem ?: it.error)
            }
        }
    }
}

/** Contrôle complet juste avant un essai : les supports ont pu changer depuis leur choix. */
internal fun requireUsableVolumes(resolver: ContentResolver, card: Uri, ssd: Uri): String? {
    if (!resolver.canRead(card)) throw StorageException(StorageSide.SOURCE, StorageProblem.ACCESS_LOST, "autorisation")
    if (resolver.canWrite(card)) return "La carte n'est pas en lecture seule. Choisissez-la de nouveau."
    if (!resolver.canRead(ssd) || !resolver.canWrite(ssd)) {
        throw StorageException(StorageSide.DESTINATION, StorageProblem.ACCESS_LOST, "autorisation")
    }
    val pickedCard = Documents.describe(resolver, card, StorageSide.SOURCE)
    val pickedSsd = Documents.describe(resolver, ssd, StorageSide.DESTINATION)
    return VolumeRules.cardProblem(pickedCard, pickedSsd) ?: VolumeRules.ssdProblem(pickedSsd, pickedCard)
}

internal fun Uri.volumeId(): String = pickedVolume(this).volume

private fun pickedVolume(tree: Uri) = PickedFolder(
    tree.authority,
    if (DocumentsContract.isTreeUri(tree)) DocumentsContract.getTreeDocumentId(tree) else "",
)

private fun ContentResolver.canRead(tree: Uri) = persistedUriPermissions.any { it.uri == tree && it.isReadPermission }

private fun ContentResolver.canWrite(tree: Uri) = persistedUriPermissions.any { it.uri == tree && it.isWritePermission }
