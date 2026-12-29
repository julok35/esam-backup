// Dit à l'envoi qu'une sauvegarde en cours va encore ajouter des fichiers à la file.
package fr.julok.esamsauvegarde.send

import fr.julok.esamsauvegarde.core.queue.Coming
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object QueueFeed {
    private val mutable = MutableStateFlow<Coming?>(null)

    /** Null : personne ne remplit la file. Sinon, l'envoi peut avancer pendant la copie et doit attendre la suite. */
    val state: StateFlow<Coming?> = mutable.asStateFlow()

    fun set(coming: Coming?) {
        mutable.value = coming
    }
}
