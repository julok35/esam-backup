package fr.julok.esamsauvegarde.core.storage

import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer

/*
 * Contrats de stockage. Trois règles du cahier des charges sont portées par les types :
 *  - la carte n'est vue qu'à travers [ReadableFile], qui n'a aucune méthode d'écriture ;
 *  - le SSD n'est vu qu'à travers [AppendOnlyFolder], qui ne sait que créer du neuf ;
 *  - seul [IncompleteFile], obtenu en créant un fichier, peut être abandonné.
 */

/** Lecture d'un fichier ouvert. Une erreur matérielle lève [StorageException]. */
interface ReadChannel : Closeable {
    /** Taille réelle du fichier ouvert, en octets. */
    val size: Long

    /** Remplit [buffer] à partir de sa position. Retourne le nombre d'octets lus, ou -1 en fin de fichier. */
    fun read(buffer: ByteBuffer): Int

    /** Place la lecture à [position] octets du début. */
    fun seek(position: Long)
}

/** Fichier en lecture seule : carte source, ou fichier du SSD à envoyer. */
interface ReadableFile {
    val name: String

    /** Taille annoncée par le dossier. Comparée à la taille réelle à l'ouverture. */
    val declaredSize: Long

    fun open(): ReadChannel
}

/** Lecture de contrôle : dit combien d'octets sont réellement venus du support. */
interface VerificationChannel : ReadChannel {
    /**
     * Octets lus sur le support, et non dans la mémoire du téléphone, depuis l'ouverture.
     * Null si le téléphone ne permet pas de le savoir : la preuve manque alors.
     */
    fun bytesFromDevice(): Long?

    /** Méthode employée, pour le journal (« O_DIRECT », « lecture ordinaire »). */
    val method: String
}

interface WriteChannel : Closeable {
    /** Écrit tout le contenu restant de [buffer], ou lève [StorageException]. */
    fun write(buffer: ByteBuffer)

    /** Force l'écriture sur le support. Une erreur ici signifie que la copie n'est pas fiable. */
    fun sync()
}

/** Fichier que l'appli vient de créer et qui n'est pas encore terminé. */
interface IncompleteFile {
    /** Nom provisoire réellement présent sur le SSD. */
    val temporaryName: String

    /** Octets disponibles sur le support, ou null si inconnu. */
    fun freeBytes(): Long?

    fun openForWriting(): WriteChannel

    fun openForVerification(): VerificationChannel

    /**
     * Donne son nom définitif au fichier vérifié et retourne le nom obtenu.
     * Après un appel réussi, [discard] ne fait plus rien : le fichier est terminé.
     */
    fun commit(): String

    /** Supprime cette copie incomplète, et rien d'autre. Vrai si elle a disparu. */
    fun discard(): Boolean
}

/** Dossier du SSD en ajout seulement : ni écrasement, ni renommage, ni suppression de l'existant. */
interface AppendOnlyFolder {
    /** Crée un fichier neuf qui portera [finalName] une fois vérifié. Échoue si ce nom est déjà pris. */
    fun createFile(finalName: String): IncompleteFile
}

enum class StorageSide { SOURCE, DESTINATION }

enum class StorageProblem {
    /** Support débranché ou qui ne répond plus. */
    DISCONNECTED,
    ACCESS_LOST,
    NO_SPACE,
    NAME_TAKEN,
    IO_ERROR,
}

class StorageException(
    val side: StorageSide,
    val problem: StorageProblem,
    detail: String,
    cause: Throwable? = null,
) : IOException(detail, cause)
