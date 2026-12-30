package fr.julok.esamsauvegarde.run

import android.content.Context
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.PhaseStats
import fr.julok.esamsauvegarde.core.metrics.ProgressListener
import fr.julok.esamsauvegarde.core.metrics.Sample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class RunKind {
    /** Essai B du lot 1. */
    COPY,

    /** Essai A du lot 1. */
    UPLOAD,

    /** File d'envoi vers Drive. */
    QUEUE,

    /** Sauvegarde d'une carte entière sur le SSD. */
    BACKUP,
}

/** Place occupée par un travail : un seul à la fois dans chacune. */
enum class Lane { COPY, SEND }

val RunKind.lane: Lane get() = if (this == RunKind.COPY || this == RunKind.BACKUP) Lane.COPY else Lane.SEND

/** Issue d'un essai. Seul [VERIFIED] est une réussite. */
enum class RunOutcome {
    /** Empreintes identiques, et preuve que la relecture vient du support distant de la mémoire. */
    VERIFIED,

    /** Empreintes identiques, mais rien ne prouve que la relecture vient du SSD. */
    MATCH_UNPROVEN,

    /** Transfert terminé, mais la vérification n'a pas pu être faite. */
    SENT_UNVERIFIED,

    /** Terminé, mais une partie des fichiers est en échec. */
    PARTIAL,

    /** Arrêt provisoire : une reprise est prévue ou possible. */
    INTERRUPTED,
    CANCELLED,
    FAILED,
}

/** Avancement de toute l'opération, quand elle porte sur plusieurs fichiers. */
data class Overall(
    val bytesDone: Long,
    val bytesTotal: Long,
    /** Phrase complète, pour la notification. */
    val text: String,
    /** La même sans le pourcentage, que l'écran montre à part. */
    val detail: String,
)

data class RunState(
    val runId: String,
    val kind: RunKind,
    val title: String,
    val phase: Phase = Phase.WAITING,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    /** Octets par seconde, lissés sur quelques secondes. */
    val currentSpeed: Double = 0.0,
    val averageSpeed: Double = 0.0,
    val samples: List<Sample> = emptyList(),
    /** Null tant que l'essai est en cours. */
    val outcome: RunOutcome? = null,
    /** Phrase en français simple, affichée telle quelle. */
    val message: String = "",
    /** Le travail attend quelque chose de l'utilisateur, dit par [message]. */
    val needsAction: Boolean = false,
    /** Bilan de chaque phase déjà vue : vitesse moyenne et maximale, volume. */
    val phases: List<PhaseStats> = emptyList(),
    val overall: Overall? = null,
)

/** Dernier travail de chaque place, en cours ou terminé depuis l'ouverture de l'appli. */
data class Runs(val copy: RunState? = null, val send: RunState? = null) {
    val all: List<RunState> get() = listOfNotNull(copy, send)
    val active: List<RunState> get() = all.filter { it.outcome == null }
    fun active(kind: RunKind): RunState? = active.firstOrNull { it.kind == kind }
}

/** Un essai en cours : reçoit la progression, tient le journal, alimente l'écran. */
interface RunSession : ProgressListener, Journal {
    val runId: String

    /** [needsAction] : rien n'avancera sans l'utilisateur, par exemple un support à rebrancher. */
    fun message(text: String, needsAction: Boolean = false)

    /** Avancement total, mis à jour souvent : il ne va pas dans le journal. */
    fun overall(value: Overall)

    /** Termine l'essai et libère la place pour le suivant. Un second appel est ignoré. */
    fun finish(outcome: RunOutcome, message: String)
}

/**
 * Un seul travail à la fois, pour ne pas partager le hub ni fausser les mesures. Seule exception, à la demande
 * de Julok : l'envoi pendant la sauvegarde. La preuve de relecture reste juste, car elle se compte fil par fil.
 */
object RunHub {
    private val mutable = MutableStateFlow(Runs())
    val runs: StateFlow<Runs> = mutable.asStateFlow()

    private val busy = HashSet<Lane>()

    private fun take(lane: Lane, alongside: Boolean) = synchronized(busy) {
        if (lane in busy || (busy.isNotEmpty() && !alongside)) false else busy.add(lane)
    }

    /** Exécute [action] sans qu'aucun travail puisse commencer entre-temps. Null si l'un d'eux est en cours. */
    internal fun <T : Any> whileIdle(action: () -> T): T? {
        synchronized(busy) { if (busy.isNotEmpty()) return null else busy.addAll(Lane.entries) }
        try {
            return action()
        } finally {
            synchronized(busy) { busy.clear() }
        }
    }

    private fun release(lane: Lane) {
        synchronized(busy) { busy.remove(lane) }
    }

    /**
     * Ouvre un essai, ou retourne null si un autre est en cours. [resumeRunId] poursuit le
     * journal d'un envoi interrompu. [alongside] : accepte de travailler à côté de l'autre place.
     */
    fun start(context: Context, kind: RunKind, title: String, resumeRunId: String? = null, alongside: Boolean = false): RunSession? {
        val lane = kind.lane
        if (!take(lane, alongside)) return null
        // Un travail repris après une coupure ne répète pas une alerte déjà donnée.
        if (resumeRunId == null && !alongside) BatteryAlert.restart()
        try {
            return ActiveRun.open(
                context = context.applicationContext,
                kind = kind,
                title = title,
                resumeRunId = resumeRunId,
                publish = { state -> change(lane) { state } },
                update = { runId, change ->
                    // Une mesure en retard ne doit pas toucher un essai terminé ou l'essai suivant.
                    change(lane) { if (it != null && it.runId == runId && it.outcome == null) change(it) else it }
                },
                release = { release(lane) },
            )
        } catch (error: Throwable) {
            release(lane)
            throw error
        }
    }

    private fun change(lane: Lane, next: (RunState?) -> RunState?) = mutable.update {
        if (lane == Lane.COPY) it.copy(copy = next(it.copy)) else it.copy(send = next(it.send))
    }
}
