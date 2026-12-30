/* Copies mises à la corbeille de Drive depuis l'appli : le dernier bilan ne doit plus les compter. */
package fr.julok.esamsauvegarde.core.backup

/**
 * Bilan après la perte d'un contenu dans Drive. [sent] : il faisait partie de cet envoi. [older] : il vient d'une
 * autre intervention. Ne peut que baisser.
 */
fun CardSafety.withdrawn(sent: Boolean, older: Boolean): CardSafety = copy(
    sent = if (sent) (this.sent - 1).coerceAtLeast(0) else this.sent,
    older = if (older) (this.older + 1).coerceAtMost(maxOf(this.older, saved)) else this.older,
)
