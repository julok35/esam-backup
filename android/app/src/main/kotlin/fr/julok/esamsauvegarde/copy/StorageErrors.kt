package fr.julok.esamsauvegarde.copy

import android.system.ErrnoException
import android.system.OsConstants
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.io.FileNotFoundException

/** Lecteur sans support. Valeur du noyau, absente des constantes publiques d'Android. */
private const val ENOMEDIUM = 123

internal fun ErrnoException.toProblem(): StorageProblem = when (errno) {
    OsConstants.ENOSPC, OsConstants.EDQUOT -> StorageProblem.NO_SPACE
    OsConstants.ENODEV, OsConstants.ENXIO, OsConstants.ENOENT, OsConstants.ENOTCONN, ENOMEDIUM ->
        StorageProblem.DISCONNECTED
    OsConstants.EACCES, OsConstants.EPERM -> StorageProblem.ACCESS_LOST
    OsConstants.EEXIST -> StorageProblem.NAME_TAKEN
    else -> StorageProblem.IO_ERROR
}

internal fun Throwable.findErrno(): ErrnoException? =
    generateSequence(this) { it.cause }.take(8).filterIsInstance<ErrnoException>().firstOrNull()

/**
 * Exécute un accès au stockage et traduit toute erreur. Le détail ne contient ni chemin ni nom
 * de volume : il peut aller dans le journal, contrairement au message d'origine.
 */
internal inline fun <T> storageCall(side: StorageSide, action: String, block: () -> T): T = try {
    block()
} catch (error: StorageException) {
    throw error
} catch (error: Exception) {
    throw translate(side, action, error)
}

internal fun translate(side: StorageSide, action: String, error: Exception): StorageException {
    val errno = error.findErrno()
    val problem = when {
        errno != null -> errno.toProblem()
        error is SecurityException -> StorageProblem.ACCESS_LOST
        error is FileNotFoundException -> StorageProblem.DISCONNECTED
        // Forme prise par la même erreur quand tout le support a disparu.
        error is IllegalArgumentException && "FileNotFoundException" in error.message.orEmpty() ->
            StorageProblem.DISCONNECTED
        else -> StorageProblem.IO_ERROR
    }
    val code = errno?.let { OsConstants.errnoName(it.errno) ?: "code ${it.errno}" } ?: error.javaClass.simpleName
    return StorageException(side, problem, "$action : $code", error)
}
