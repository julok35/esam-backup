/* Copies de Drive retirées depuis l'appli : le bilan des cartes ne doit plus les compter. */
package fr.julok.esamsauvegarde.core.backup

/** Bilan après la mise à la corbeille de [count] fichiers comptés. Ne peut que baisser. */
fun CardSafety.withoutSent(count: Int): CardSafety = copy(sent = (sent - count).coerceAtLeast(0))

/**
 * Fichiers d'autres interventions à compter comme n'ayant qu'une copie. [olderSafe] : la carte avait déjà ses
 * deux copies vérifiées. Une copie retirée depuis annule cette assurance pour ce fichier-là.
 */
fun olderWithOneCopy(older: Set<String>, olderSafe: Boolean, withdrawn: Set<String>): Int =
    if (olderSafe) older.count { it in withdrawn } else older.size

/** Vrai si une carte « archivée » a perdu une copie depuis : elle n'en a plus deux. */
fun hasLostCopy(cardHashes: Collection<String>, withdrawn: Set<String>): Boolean = cardHashes.any { it in withdrawn }
