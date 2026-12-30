package fr.julok.esamsauvegarde.core.backup

import fr.julok.esamsauvegarde.core.queue.LocalEntry
import fr.julok.esamsauvegarde.core.queue.LocalFolders
import fr.julok.esamsauvegarde.core.storage.AppendOnlyFolder
import fr.julok.esamsauvegarde.core.storage.ReadableFile
import fr.julok.esamsauvegarde.core.storage.VerificationChannel

/** Carte source. Aucune méthode d'écriture : « lecture seule, sans exception ». */
interface CardSource : LocalFolders {
    val rootId: String

    /** Nom du volume, pour reconnaître la carte. */
    val label: String

    fun file(entry: LocalEntry): ReadableFile

    /** Vrai si la carte répond. */
    fun isReachable(): Boolean
}

data class StoredEntry(val name: String, val isFolder: Boolean, val size: Long)

/** SSD de sauvegarde. Les chemins partent du dossier ESAM. Rien d'existant ne peut être modifié ni supprimé. */
interface BackupStore {
    /** Contenu d'un dossier, vide s'il n'existe pas. SSD absent : lève StorageException. */
    fun list(path: List<String>): List<StoredEntry>

    /** Dossier où ajouter des fichiers, créé au besoin. */
    fun folder(path: List<String>): AppendOnlyFolder

    /** Fichier existant, à relire depuis le support. Lire et consulter le compteur depuis un seul fil. */
    fun reread(path: List<String>): VerificationChannel

    /** Fichier propre à l'appli dans « _systeme », ou null s'il n'existe pas. */
    fun readSystem(name: String): String?

    /** Écrit un fichier propre à l'appli dans « _systeme », seul endroit où un fichier est remplacé. */
    fun writeSystem(name: String, text: String)

    /**
     * Contenus mis à la corbeille de Drive depuis l'appli, et pas revenus depuis : aucune fiche de carte ne peut
     * les compter comme copie, même une fiche lue avant ou un exemplaire resté ancien.
     */
    val withdrawn: Set<String> get() = emptySet()

    /** Efface les copies incomplètes laissées par une coupure, et seulement celles que l'appli a notées. */
    fun cleanLeftovers()

    fun freeBytes(): Long?

    fun isReachable(): Boolean
}
