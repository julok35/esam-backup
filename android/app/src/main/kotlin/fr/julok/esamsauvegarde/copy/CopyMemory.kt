package fr.julok.esamsauvegarde.copy

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri

/** Dernière copie terminée, avec de quoi la relire plus tard. */
internal data class DoneCopy(
    val file: Uri,
    val name: String,
    val size: Long,
    val sha256: String,
    val dateMs: Long,
    val volume: String,
    /** Le SSD a été vu débranché depuis la copie, ou depuis le dernier contrôle. */
    val unpluggedSince: Boolean,
)

/** Copie commencée et jamais terminée, connue même si l'appli a été tuée. */
internal data class PendingCopy(val folder: String, val temporaryName: String)

/** Stockage privé de l'appli. Écrit tout de suite (commit) : l'appli peut être tuée à tout moment. */
internal class CopyMemory(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("essai-copie", Context.MODE_PRIVATE)

    var card: Uri?
        get() = store.getString("carte", null)?.toUri()
        set(value) = synchronized(CARD_LOCK) { store.edit(commit = true) { putString("carte", value?.toString()) } }

    /** Sans effet si une autre carte a été choisie depuis que [seen] a été lu : le choix de l'utilisateur passe avant. */
    fun replaceCard(seen: Uri?, found: Uri) = synchronized(CARD_LOCK) { if (card == seen) card = found }

    var ssd: Uri?
        get() = store.getString("ssd", null)?.toUri()
        set(value) = store.edit(commit = true) { putString("ssd", value?.toString()) }

    var pending: PendingCopy?
        get() {
            val folder = store.getString("encours-dossier", null) ?: return null
            return PendingCopy(folder, store.getString("encours-nom", null).orEmpty())
        }
        set(value) = store.edit(commit = true) {
            putString("encours-dossier", value?.folder)
            putString("encours-nom", value?.temporaryName)
        }

    var done: DoneCopy?
        get() {
            val file = store.getString("copie-adresse", null) ?: return null
            return DoneCopy(
                file = file.toUri(),
                name = store.getString("copie-nom", null).orEmpty(),
                size = store.getLong("copie-taille", -1),
                sha256 = store.getString("copie-sha256", null).orEmpty(),
                dateMs = store.getLong("copie-date", 0),
                volume = store.getString("copie-volume", null).orEmpty(),
                unpluggedSince = store.getBoolean("copie-debranchee", false),
            )
        }
        set(value) = store.edit(commit = true) {
            putString("copie-adresse", value?.file?.toString())
            putString("copie-nom", value?.name)
            putLong("copie-taille", value?.size ?: -1)
            putString("copie-sha256", value?.sha256)
            putLong("copie-date", value?.dateMs ?: 0)
            putString("copie-volume", value?.volume)
            putBoolean("copie-debranchee", value?.unpluggedSince ?: false)
        }

    fun setUnplugged(unplugged: Boolean) =
        store.edit(commit = true) { putBoolean("copie-debranchee", unplugged) }

    private companion object {
        /** Commun à toutes les instances : l'écran et le contrôle régulier ont chacun la leur. */
        val CARD_LOCK = Any()
    }
}
