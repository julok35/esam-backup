package fr.julok.esamsauvegarde.run

import android.content.Context
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.ProgressListener
import fr.julok.esamsauvegarde.core.metrics.Sample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RunKind { COPY, UPLOAD }

/** Issue d'un essai. Seul [VERIFIED] est une réussite. */
enum class RunOutcome {
    /** Empreintes identiques, et preuve que la relecture vient du support distant de la mémoire. */
    VERIFIED,

    /** Empreintes identiques, mais rien ne prouve que la relecture vient du SSD. */
    MATCH_UNPROVEN,

    /** Transfert terminé, mais la vérification n'a pas pu être faite. */
    SENT_UNVERIFIED,

    /** Arrêt provisoire : une reprise est prévue ou possible. */
    INTERRUPTED,
    CANCELLED,
    FAILED,
}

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
)

/** Un essai en cours : reçoit la progression, tient le journal, alimente l'écran. */
interface RunSession : ProgressListener, Journal {
    val runId: String

    fun message(text: String)

    /** Termine l'essai et libère la place pour le suivant. Un second appel est ignoré. */
    fun finish(outcome: RunOutcome, message: String)
}

/** Un seul essai à la fois : la mesure et la preuve de relecture seraient faussées sinon. */
object RunHub {
    private val mutable = MutableStateFlow<RunState?>(null)

    /** Essai en cours, ou dernier essai terminé depuis l'ouverture de l'appli. */
    val state: StateFlow<RunState?> = mutable.asStateFlow()

    /**
     * Ouvre un essai, ou retourne null si un autre est en cours. [resumeRunId] poursuit le
     * journal d'un envoi interrompu.
     */
    fun start(context: Context, kind: RunKind, title: String, resumeRunId: String? = null): RunSession? =
        TODO("Écrit par le lot mesures et journal")
}
