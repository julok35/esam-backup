package fr.julok.esamsauvegarde.core.drive

import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import okhttp3.Call
import okhttp3.Response

/** L'envoi a été arrêté depuis l'extérieur. */
class UploadCancelledException : IOException("Envoi arrêté")

/** Commandes données de l'extérieur à un envoi en cours : arrêter, ou repartir sur un autre réseau. */
class UploadControl {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var cancelled = false
    private var restarted = false
    private var activeCall: Call? = null

    val isCancelled: Boolean get() = lock.withLock { cancelled }

    /** Arrête l'envoi pour de bon. L'état enregistré permet une reprise. */
    fun cancel() = interrupt { cancelled = true }

    /**
     * Coupe la requête en cours, qui reprendra aussitôt. [switch] est exécuté avant toute nouvelle
     * requête : c'est là que l'on change de réseau.
     */
    fun restartConnection(switch: () -> Unit = {}) = interrupt {
        switch()
        restarted = true
    }

    private fun interrupt(change: () -> Unit) {
        val call = lock.withLock {
            change()
            changed.signalAll()
            activeCall
        }
        call?.cancel()
    }

    fun throwIfCancelled() {
        if (isCancelled) throw UploadCancelledException()
    }

    /** Vrai une seule fois après [restartConnection]. */
    internal fun consumeRestart(): Boolean = lock.withLock { restarted.also { restarted = false } }

    internal fun <T> execute(newCall: () -> Call, read: (Response) -> T): T {
        val call = lock.withLock {
            if (cancelled) throw UploadCancelledException()
            newCall().also { activeCall = it }
        }
        try {
            return call.execute().use(read)
        } catch (e: IOException) {
            if (isCancelled) throw UploadCancelledException()
            throw e
        } finally {
            lock.withLock { if (activeCall === call) activeCall = null }
        }
    }

    /** Attend, sauf si l'envoi est arrêté ou si le réseau change entre-temps. */
    internal fun pause(millis: Long) {
        lock.withLock {
            var left = TimeUnit.MILLISECONDS.toNanos(millis)
            while (left > 0 && !cancelled && !restarted) left = changed.awaitNanos(left)
        }
        throwIfCancelled()
    }
}
