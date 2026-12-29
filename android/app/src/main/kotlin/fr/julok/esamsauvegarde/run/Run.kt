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
import java.util.concurrent.atomic.AtomicBoolean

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

/** Un seul travail à la fois : la mesure et la preuve de relecture seraient faussées sinon. */
object RunHub {
    private val mutable = MutableStateFlow<RunState?>(null)

    /** Essai en cours, ou dernier essai terminé depuis l'ouverture de l'appli. */
    val state: StateFlow<RunState?> = mutable.asStateFlow()

    private val busy = AtomicBoolean(false)

    /**
     * Ouvre un essai, ou retourne null si un autre est en cours. [resumeRunId] poursuit le
     * journal d'un envoi interrompu.
     */
    fun start(context: Context, kind: RunKind, title: String, resumeRunId: String? = null): RunSession? {
        if (!busy.compareAndSet(false, true)) return null
        try {
            return ActiveRun.open(
                context = context.applicationContext,
                kind = kind,
                title = title,
                resumeRunId = resumeRunId,
                publish = { mutable.value = it },
                update = { runId, change ->
                    // Une mesure en retard ne doit pas toucher un essai terminé ou l'essai suivant.
                    mutable.update { if (it != null && it.runId == runId && it.outcome == null) change(it) else it }
                },
                release = { busy.set(false) },
            )
        } catch (error: Throwable) {
            busy.set(false)
            throw error
        }
    }
}
