/* Rappel de début d'année : le dossier de Drive proposé d'office est encore celui de l'année passée. */
package fr.julok.esamsauvegarde.core.drive

private val YEAR = Regex("[0-9]{4}")

/** Phrase à afficher, ou null si le nom n'est pas une année ou si elle n'est pas dépassée. */
fun yearFolderReminder(folderName: String, currentYear: Int): String? {
    val year = folderName.trim().takeIf(YEAR::matches)?.toInt() ?: return null
    if (year >= currentYear) return null
    return "Les envois vont encore dans le dossier « $year ». Choisissez le dossier « $currentYear » quand il existe."
}

/** Phrase à afficher si l'envoi partirait dans le dossier d'une autre année que celle de l'intervention, sinon null. */
fun yearFolderMismatch(folderName: String, interventionYear: Int): String? {
    val year = folderName.trim().takeIf(YEAR::matches)?.toInt() ?: return null
    if (year == interventionYear) return null
    return "L'intervention est de $interventionYear, mais l'envoi irait dans le dossier « $year ». " +
        "Choisissez le dossier « $interventionYear » si elle doit y être rangée."
}
