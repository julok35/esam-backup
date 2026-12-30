package fr.julok.esamsauvegarde.core.copy

import fr.julok.esamsauvegarde.core.naming.fitName
import java.text.Normalizer
import java.util.Locale

/** Ajouté au nom d'une copie tant qu'elle n'est pas terminée et vérifiée. */
const val TEMPORARY_SUFFIX = ".esam-partiel"

/** Nom provisoire de [finalName] au [attempt]-ième essai, à partir de 1. Jamais trop long pour Android. */
fun temporaryName(finalName: String, attempt: Int): String =
    fitName(finalName, if (attempt == 1) TEMPORARY_SUFFIX else ".$attempt$TEMPORARY_SUFFIX")

/** Dossier choisi par l'utilisateur, tel que décrit par Android. */
data class PickedFolder(
    val authority: String?,
    /** Identifiant de document : « volume:chemin », chemin vide à la racine. */
    val documentId: String,
    /** Noms des dossiers contenus dans le dossier choisi. */
    val subfolders: List<String> = emptyList(),
) {
    val volume: String get() = documentId.substringBefore(':')
    val isRoot: Boolean get() = documentId.substringAfter(':', "").isEmpty()

    /** Dossier ESAM à la racine : repli quand Android refuse le support entier. */
    val isEsamFolder: Boolean get() = VolumeRules.sameName(documentId.substringAfter(':', ""), "ESAM")
}

/** Contrôles avant d'accepter une carte ou un SSD. Retournent la raison du refus, ou null. */
object VolumeRules {
    const val STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    private const val SHOWN_FOLDERS = 8

    /** Dossiers créés par les caméras et les drones : DCIM, « 100MEDIA », « DJI_001 », Sony, Panasonic. */
    private val CAMERA_FOLDER = Regex(
        "dcim|\\d{3}[a-z0-9_]{5}|dji_\\d.*|private|misc|avf_info|m4root|clip",
        RegexOption.IGNORE_CASE,
    )
    private val INTERNAL_VOLUMES = setOf("primary", "home")

    fun cardProblem(card: PickedFolder, ssd: PickedFolder?): String? =
        commonProblem(card) ?: when {
            sameVolume(card, ssd) -> SAME_VOLUME
            card.has("ESAM") -> "Ce support contient un dossier ESAM : c'est sans doute le SSD. Choisissez la carte."
            else -> null
        }

    fun ssdProblem(ssd: PickedFolder, card: PickedFolder?): String? =
        commonProblem(ssd) ?: when {
            sameVolume(ssd, card) -> SAME_VOLUME
            !ssd.isRoot && !ssd.isEsamFolder -> "Choisissez le SSD lui-même, sans entrer dans un de ses dossiers. " +
                "Si Android le refuse, choisissez son dossier ESAM."
            ssd.cameraFolder() != null && !ssd.has("ESAM") ->
                "Ce support ressemble à une carte de caméra (dossier ${ssd.cameraFolder()}). Rien n'y sera écrit. " +
                    "Choisissez le SSD. Si c'est bien le SSD, créez-y d'abord un dossier ESAM avec l'appli " +
                    "Fichiers du téléphone, puis recommencez."
            else -> null
        }

    /**
     * Question à poser avant d'accepter ce SSD, ou null s'il est reconnu sans doute possible : il
     * contient un dossier ESAM et aucun dossier de caméra. Se tromper ferait écrire sur une carte.
     */
    fun ssdConfirmation(ssd: PickedFolder): String? {
        if (ssd.isEsamFolder) {
            return "L'appli va écrire dans le dossier ESAM d'un support ${named(ssd.volume)}. Est-ce bien le SSD, et non une " +
                "carte mémoire ?"
        }
        if (ssd.has("ESAM") && ssd.cameraFolder() == null) return null
        val content = when {
            ssd.subfolders.isEmpty() -> "Il ne contient aucun dossier."
            else -> "Il contient : " + ssd.subfolders.take(SHOWN_FOLDERS).joinToString(", ") +
                (if (ssd.subfolders.size > SHOWN_FOLDERS) "..." else ".")
        }
        return "L'appli va écrire sur un support ${named(ssd.volume)}. $content Est-ce bien le SSD, et non une carte mémoire ?"
    }

    /** « 9999-0000 » est un numéro donné par Android à un support sans nom. */
    private fun named(volume: String) = if (VOLUME_NUMBER.matches(volume)) "sans nom ($volume)" else "nommé « $volume »"

    private val VOLUME_NUMBER = Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")

    private fun PickedFolder.cameraFolder() = subfolders.firstOrNull { CAMERA_FOLDER.matches(it) }

    /** Même nom pour un système de fichiers exFAT : casse et forme des accents ignorées. */
    fun sameName(first: String, second: String): Boolean = foldName(first) == foldName(second)

    /** Forme commune à deux noms que [sameName] confond. */
    fun foldName(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFC).uppercase(Locale.ROOT).lowercase(Locale.ROOT)

    private fun commonProblem(folder: PickedFolder): String? = when {
        folder.authority != STORAGE_AUTHORITY || ':' !in folder.documentId ->
            "Choisissez un support branché au téléphone, pas un service en ligne ni une autre appli."
        folder.volume.lowercase(Locale.ROOT) in INTERNAL_VOLUMES ->
            "C'est la mémoire du téléphone. Choisissez le support branché en USB."
        else -> null
    }

    private fun sameVolume(first: PickedFolder, second: PickedFolder?) =
        second != null && first.volume.equals(second.volume, ignoreCase = true)

    private fun PickedFolder.has(name: String) = subfolders.any { sameName(it, name) }

    private const val SAME_VOLUME = "La carte et le SSD sont le même support. Choisissez deux supports différents."
}
