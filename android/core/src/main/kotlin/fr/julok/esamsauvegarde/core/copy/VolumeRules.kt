package fr.julok.esamsauvegarde.core.copy

import java.text.Normalizer
import java.util.Locale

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
}

/** Contrôles avant d'accepter une carte ou un SSD. Retournent la raison du refus, ou null. */
object VolumeRules {
    const val STORAGE_AUTHORITY = "com.android.externalstorage.documents"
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
            !ssd.isRoot -> "Choisissez le SSD lui-même, sans entrer dans un de ses dossiers. " +
                "L'appli y crée son dossier ESAM."
            ssd.has("DCIM") && !ssd.has("ESAM") ->
                "Ce support ressemble à une carte de caméra (dossier DCIM). Rien n'y sera écrit. Choisissez le SSD."
            else -> null
        }

    /** Même nom pour un système de fichiers exFAT : casse et forme des accents ignorées. */
    fun sameName(first: String, second: String): Boolean = foldName(first) == foldName(second)

    private fun foldName(name: String) =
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
