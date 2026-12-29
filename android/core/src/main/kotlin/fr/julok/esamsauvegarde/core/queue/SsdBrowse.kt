/* Navigation dans le SSD au moment de choisir quoi envoyer : point de départ et ordre d'affichage. */
package fr.julok.esamsauvegarde.core.queue

import fr.julok.esamsauvegarde.core.copy.VolumeRules
import fr.julok.esamsauvegarde.core.naming.RESCUE_FOLDER
import fr.julok.esamsauvegarde.core.naming.ROOT_FOLDER
import fr.julok.esamsauvegarde.core.naming.parseInterventionName
import java.util.Locale

private val YEAR = Regex("[0-9]{4}")

/**
 * Dossiers à ouvrir d'office pour arriver aux interventions de l'année la plus récente. S'arrête au
 * dernier dossier trouvé : vide si le SSD n'est pas rangé par l'appli. La racine peut être le dossier ESAM.
 */
fun interventionsPath(rootId: String, folders: LocalFolders): List<LocalEntry> {
    fun find(parentId: String, name: String) =
        folders.children(parentId).firstOrNull { it.isFolder && VolumeRules.sameName(it.name, name) }

    val esam = find(rootId, ROOT_FOLDER)
    val rescue = find(esam?.id ?: rootId, RESCUE_FOLDER) ?: return emptyList()
    val year = folders.children(rescue.id).filter { it.isFolder && YEAR.matches(it.name) }.maxByOrNull { it.name }
    return listOfNotNull(esam, rescue, year)
}

/** Interventions d'abord, de la plus récente à la plus ancienne, puis les autres dossiers, puis les fichiers. */
fun browseOrder(entries: List<LocalEntry>): List<LocalEntry> {
    val dates = entries.filter { it.isFolder }.associate { it.id to parseInterventionName(it.name)?.date }
    return entries.filterNot { SendPlan.isIgnored(it.name) }.sortedWith(
        compareByDescending<LocalEntry> { it.isFolder }
            .thenByDescending(nullsFirst()) { dates[it.id] }
            .thenBy { it.name.lowercase(Locale.ROOT) },
    )
}
