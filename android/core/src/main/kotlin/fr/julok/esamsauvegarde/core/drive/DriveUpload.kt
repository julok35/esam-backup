package fr.julok.esamsauvegarde.core.drive

import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.ProgressListener
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

enum class UploadStatus {
    /** Empreinte et taille identiques dans Drive. Seule réussite. */
    VERIFIED,

    /** Le même contenu est déjà dans le dossier d'arrivée : rien n'a été envoyé. */
    ALREADY_THERE,

    /** Envoyé, mais Drive n'a pas donné de quoi le vérifier. */
    SENT_UNVERIFIED,

    /** Le fichier dans Drive est différent de celui du SSD. */
    MISMATCH,

    /** Le fichier du SSD a changé pendant l'envoi. */
    SOURCE_CHANGED,

    /** Le SSD ne répond plus. */
    SOURCE_LOST,
    AUTHORIZATION_REQUIRED,
    ACTION_REQUIRED,

    /** Trop longtemps sans avancer : à réessayer plus tard. */
    STALLED,
    CANCELLED,
}

data class UploadResult(
    val status: UploadStatus,
    val message: String,
    /** Code court de Google, ou nom du problème de lecture. Peut aller dans le journal. */
    val reason: String? = null,
    /** Avec [UploadStatus.ALREADY_THERE] : le fichier de Drive reconnu. Il n'est pas à cet envoi. Jamais dans le journal. */
    val recognizedId: String? = null,
)

/** Ce que devient un envoi une fois son dossier d'arrivée consulté. */
sealed interface Arrangement {
    class Send(val state: UploadState) : Arrangement

    /** Le fichier [fileId] de Drive a déjà ce contenu. */
    class AlreadyThere(val fileId: String) : Arrangement
}

/**
 * Envoi complet d'un fichier : empreinte, envoi avec reprise, puis comparaison avec l'empreinte
 * calculée par Drive. Ne supprime jamais rien, ni sur le SSD ni sur Drive. Appel bloquant.
 */
class DriveUpload(
    source: UploadSource,
    store: UploadStateStore,
    tokens: AccessTokens,
    control: UploadControl,
    progress: ProgressListener,
    private val journal: Journal,
    /** Reçoit une phrase courte à afficher quand la situation change. */
    say: (String) -> Unit = {},
    config: UploadConfig = UploadConfig(),
    baseUrl: HttpUrl = DriveClient.GOOGLE_URL,
    /**
     * Appelé une fois l'empreinte connue, avant d'ouvrir un envoi ou d'en reprendre un. Peut changer le nom à donner à
     * un envoi neuf, ou dire que le même contenu est déjà arrivé.
     */
    private val arrange: (UploadState) -> Arrangement = { Arrangement.Send(it) },
    /** Le dossier de cet envoi commencé a quitté Drive : à oublier avant que [arrange] soit rappelé, sinon il le rendrait. */
    private val onFolderGone: (UploadState) -> Unit = {},
    /** Prévenu quand Google refuse pour l'instant, par exemple pour demander de ralentir. */
    onRefusal: (DriveException) -> Unit = {},
    http: () -> OkHttpClient,
) {
    private val context = UploadContext(
        source, store, tokens, DriveClient(tokens, baseUrl, control, minOf(config.checksumPollMs, DriveClient.CONFIRM_MS), http), http, baseUrl, control, progress,
        journal, say, config, onRefusal,
    )

    fun run(initial: UploadState): UploadResult {
        val result = try {
            when (val ready = if (initial.fileId == null) arrangeRetrying(prepare(initial)) else Arrangement.Send(initial)) {
                is Arrangement.AlreadyThere ->
                    UploadResult(UploadStatus.ALREADY_THERE, "Déjà dans Drive, contenu identique.", recognizedId = ready.fileId)
                is Arrangement.Send -> verify(ResumableUploader(context).send(ready.state))
            }
        } catch (e: UploadCancelledException) {
            UploadResult(UploadStatus.CANCELLED, "Envoi arrêté. Il pourra reprendre où il en était.")
        } catch (e: StorageException) {
            journal.log("source_error", mapOf("problem" to e.problem.name))
            UploadResult(UploadStatus.SOURCE_LOST, sourceMessage(e.problem), e.problem.name)
        } catch (e: SourceChangedException) {
            forgetHash()
            UploadResult(
                UploadStatus.SOURCE_CHANGED,
                "Le fichier du SSD a changé. Relancez l'envoi : il repartira du début.",
            )
        } catch (e: StalledException) {
            UploadResult(
                UploadStatus.STALLED, "Réseau ou Google indisponible trop longtemps. Reprise possible.",
                (e.cause as? DriveException)?.takeUnless { it.noAnswer }?.reason ?: NETWORK,
            )
        } catch (e: StateNotSavedException) {
            UploadResult(
                UploadStatus.ACTION_REQUIRED,
                "Impossible d'enregistrer l'avancement. Libérez de la place dans le téléphone.",
                STATE_NOT_SAVED,
            )
        } catch (e: DriveException) {
            UploadResult(
                if (e.kind == DriveErrorKind.AUTHORIZATION_REQUIRED) UploadStatus.AUTHORIZATION_REQUIRED
                else UploadStatus.ACTION_REQUIRED,
                e.userMessage, e.reason,
            )
        }
        journal.log("upload_result", mapOf("status" to result.status.name))
        return result
    }

    /**
     * Un envoi déjà commencé garde son nom et sa session, sauf si son dossier a quitté Drive : la suite irait dans la
     * corbeille. Pendant qu'il attendait, un autre a pu apporter le même contenu : [arrange] est donc toujours consulté.
     */
    private fun arrangeRetrying(initial: UploadState): Arrangement {
        var state = initial
        val backoff = Backoff(context)
        while (true) {
            context.control.throwIfCancelled()
            try {
                if (state.sessionUri != null) {
                    if (context.client.folderState(state.parentId).losesCopies) {
                        journal.log("folder_gone", mapOf("confirmed_bytes" to state.confirmedBytes))
                        try {
                            onFolderGone(state)
                        } catch (e: IOException) {
                            throw StateNotSavedException(e)
                        }
                        state = context.save(state.redirected())
                    }
                }
                val arranged = arrange(state)
                return if (arranged !is Arrangement.Send || arranged.state == state) arranged else Arrangement.Send(context.save(arranged.state))
            } catch (e: DriveException) {
                if (e.kind != DriveErrorKind.TEMPORARY) throw e
                journal.log("arrange_error", mapOf("reason" to e.reason, "code" to e.httpCode))
                backoff.pause(e)
            } catch (e: IOException) {
                if (e is UploadCancelledException || e is StateNotSavedException) throw e
                journal.log("network_error", mapOf("type" to e.javaClass.simpleName))
                if (!context.control.consumeRestart()) backoff.pause(e)
            }
        }
    }

    /** Calcule l'empreinte, sauf si le fichier est certainement le même qu'au dernier calcul. */
    private fun prepare(state: UploadState): UploadState {
        val source = context.source
        val size = context.reading { source.declaredSize }
        val modified = context.reading { source.lastModified() }
        val expected = state.expectedSha256
        val unchanged = state.sha256 != null && (expected == null || expected == state.sha256) && state.size == size &&
            modified != null && state.lastModified == modified
        if (unchanged) return state

        context.say("Lecture du fichier sur le SSD")
        val started = System.nanoTime()
        val sha256 = hash(size)
        if (context.reading { source.declaredSize } != size || context.reading { source.lastModified() } != modified) {
            throw SourceChangedException()
        }
        journal.log(
            "source_hashed",
            mapOf("bytes" to size, "duration_ms" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)),
        )
        if (expected != null && expected != sha256) {
            journal.log("source_differs_from_card")
            throw DriveException(
                DriveErrorKind.ACTION_REQUIRED, NOT_THE_CARD_COPY,
                NOT_THE_CARD_COPY_TEXT,
            )
        }
        // Contenu prouvé identique, seule la date diffère : les octets déjà envoyés restent bons.
        if (state.sha256 == sha256 && state.size == size) return context.save(state.copy(lastModified = modified))

        if (state.sessionUri != null) journal.log("source_changed_restart")
        return context.save(
            state.copy(
                size = size, lastModified = modified, sha256 = sha256,
                attemptId = UploadState.newAttemptId(), sessionUri = null, confirmedBytes = 0,
            ),
        )
    }

    private fun hash(size: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
        context.reading { context.source.open() }.use { channel ->
            if (channel.size != size) throw SourceChangedException()
            val buffer = ByteBuffer.allocateDirect(context.config.bufferSize)
            var done = 0L
            while (true) {
                context.control.throwIfCancelled()
                buffer.clear()
                val read = context.reading { channel.read(buffer) }
                if (read < 0) break
                buffer.flip()
                digest.update(buffer)
                done += read
                context.progress.onProgress(Phase.HASH, done, size)
            }
            if (done != size || context.reading { channel.size } != size) throw SourceChangedException()
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Compare avec ce que Drive a réellement enregistré. Au moindre doute, pas de réussite. */
    private fun verify(state: UploadState): UploadResult {
        val config = context.config
        context.say("Vérification dans Drive")
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.checksumWaitMs)
        while (true) {
            var unreachable: IOException? = null
            var missing = false
            var askedMs = 0L
            context.control.throwIfCancelled()
            context.control.consumeRestart()
            context.progress.onProgress(Phase.WAITING, state.size ?: 0, state.size ?: 0)
            val item = try {
                context.client.getItem(checkNotNull(state.fileId))
            } catch (e: DriveException) {
                // Un fichier tout juste créé peut rester introuvable quelques instants.
                if (e.kind == DriveErrorKind.AUTHORIZATION_REQUIRED) throw e
                if (e.kind == DriveErrorKind.ACTION_REQUIRED && e.httpCode != 404) throw e
                journal.log("verify_error", mapOf("reason" to e.reason, "code" to e.httpCode))
                missing = e.isNotFound
                if (e.kind == DriveErrorKind.TEMPORARY) {
                    unreachable = e
                    context.onRefusal(e)
                    askedMs = (e.retryAfterMs ?: 0).coerceAtMost(config.checksumWaitMs)
                }
                null
            } catch (e: UploadCancelledException) {
                throw e
            } catch (e: IOException) {
                journal.log("network_error", mapOf("type" to e.javaClass.simpleName))
                unreachable = e
                null
            }
            if (item != null) judge(state, item)?.let { return it }
            if (System.nanoTime() >= deadline) {
                // Sans réponse de Google, on ne sait rien : la vérification reprendra plus tard.
                unreachable?.let { throw StalledException(it) }
                if (missing && isFolderLost(state)) {
                    // Perdu avec son dossier : redemander le fichier ne servirait à rien, il est renvoyé dans un dossier vivant.
                    context.save(state.redirected())
                    throw gone()
                }
                return UploadResult(
                    UploadStatus.SENT_UNVERIFIED,
                    "Fichier envoyé, mais Drive n'a pas donné son empreinte. Envoi non vérifié.",
                )
            }
            context.control.pause(maxOf(config.checksumPollMs, askedMs))
        }
    }

    private fun isFolderLost(state: UploadState) = try {
        context.client.folderState(state.parentId).losesCopies
    } catch (e: DriveException) {
        throw if (e.kind == DriveErrorKind.TEMPORARY) StalledException(e) else e
    } catch (e: IOException) {
        throw if (e is UploadCancelledException) e else StalledException(e)
    }

    /** Null si Drive n'a pas encore toutes les informations. */
    private fun judge(state: UploadState, item: DriveItem): UploadResult? {
        val sizeDiffers = item.size != null && item.size != state.size
        val hashDiffers = item.sha256 != null && item.sha256 != state.sha256
        if (sizeDiffers || hashDiffers) {
            journal.log("verify_mismatch", mapOf("size_differs" to sizeDiffers, "hash_differs" to hashDiffers))
            context.store.clear()
            return UploadResult(
                UploadStatus.MISMATCH,
                "Le fichier reçu par Drive est différent de celui du SSD. " +
                    "Ne vous y fiez pas et recommencez l'envoi. Rien n'a été supprimé.",
            )
        }
        if (item.trashed) {
            // Il disparaîtra avec la corbeille : jamais compté, et renvoyé dans un dossier vivant.
            context.save(state.redirected())
            throw gone()
        }
        if (item.size == null || item.sha256 == null || state.sha256 == null) return null
        context.store.clear()
        return UploadResult(UploadStatus.VERIFIED, "Fichier envoyé et vérifié : empreintes identiques.")
    }

    /** Après un changement en cours de route, oblige la prochaine tentative à tout relire. */
    private fun forgetHash() {
        try {
            context.store.load()?.let { context.store.save(it.copy(sha256 = null, sessionUri = null, confirmedBytes = 0)) }
        } catch (e: IOException) {
            journal.log("state_not_saved", mapOf("type" to e.javaClass.simpleName))
        }
    }

    private fun sourceMessage(problem: StorageProblem) = when (problem) {
        StorageProblem.ACCESS_LOST -> "L'appli n'a plus accès au fichier du SSD. Choisissez-le à nouveau."
        StorageProblem.DISCONNECTED -> "SSD débranché. Rebranchez-le, puis appuyez sur « Reprendre l'envoi »."
        else -> "Lecture du SSD impossible. Vérifiez le branchement, puis appuyez sur « Reprendre l'envoi »."
    }

    companion object {
        const val STATE_NOT_SAVED = "stateNotSaved"

        /** Le SSD ne contient plus ce qui a été lu sur la carte. */
        const val NOT_THE_CARD_COPY = "notTheCardCopy"

        /** Reste seul dans la file après l'échec : c'est à lui que la copie abîmée se reconnaît. */
        const val NOT_THE_CARD_COPY_TEXT =
            "Ce fichier du SSD n'est plus identique à celui de la carte. Il n'est pas envoyé : gardez la carte."

        /** Aucune réponse de Google, contrairement à un refus de sa part. */
        const val NETWORK = "network"

        /** Le dossier de l'envoi commencé a quitté Drive : le suivant repassera par le choix du dossier. */
        const val FOLDER_GONE = "folderGone"

        internal fun gone() = StalledException(DriveException(DriveErrorKind.TEMPORARY, FOLDER_GONE, "Mis à la corbeille ou supprimé dans Drive."))
    }
}
