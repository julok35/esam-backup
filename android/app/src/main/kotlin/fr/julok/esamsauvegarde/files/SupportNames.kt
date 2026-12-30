// Nom de la carte et du SSD choisis, tel qu'Android le donne, gardé pour quand ils sont débranchés.
package fr.julok.esamsauvegarde.files

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import androidx.core.content.edit
import fr.julok.esamsauvegarde.copy.volumeId
import fr.julok.esamsauvegarde.core.presence.Place

internal object SupportNames {
    /** Nom de volume (« SSD Julien »), ou modèle du lecteur si le support n'a pas de nom. Null si inconnu. */
    fun of(context: Context, tree: Uri): String? {
        val id = tree.volumeId()
        val known = context.applicationContext.getSharedPreferences("noms-supports", Context.MODE_PRIVATE)
        val name = context.getSystemService(StorageManager::class.java).storageVolumes
            .firstOrNull { it.uuid.equals(id, ignoreCase = true) && it.state == Environment.MEDIA_MOUNTED }
            ?.getDescription(context)?.trim()?.ifEmpty { null }
            ?: return known.getString(id, null)
        if (name != known.getString(id, null)) known.edit { putString(id, name) }
        return name
    }

    /** « Carte SD » sous « Carte » n'apprend rien. « SSD » sous « Disque dur » reste : les boutons disent « SSD ». */
    fun addsToLabel(place: Place, name: String): Boolean =
        place != Place.CARD || listOf(place.label, "SD", fallback(place)).none { it.equals(name.trim(), ignoreCase = true) }

    fun fallback(place: Place): String = when (place) {
        Place.CARD -> "Carte SD"
        Place.SSD -> "SSD"
        Place.DRIVE -> "Google Drive"
    }
}
