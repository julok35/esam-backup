/* Dernières saisies, proposées en un appui à la sauvegarde suivante. */
package fr.julok.esamsauvegarde.core.naming

/** [value] passe en tête de [recent], sans doublon à la casse près. Une saisie vide ne change rien. */
fun withRecent(recent: List<String>, value: String, max: Int = 6): List<String> {
    val name = truncateName(cleanText(value), MAX_SOURCE_NAME_LENGTH)
    if (name.isEmpty()) return recent.take(max)
    return (listOf(name) + recent.filter { nameKey(it) != nameKey(name) }).take(max)
}
