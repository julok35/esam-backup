package fr.julok.esamsauvegarde.core.drive

/**
 * Fournit le jeton d'accès, sans jamais afficher d'écran. Les deux méthodes peuvent attendre le
 * réseau et lever [DriveException] : AUTHORIZATION_REQUIRED s'il faut Julok, TEMPORARY sinon.
 */
interface AccessTokens {
    fun current(): String

    /** Oublie [rejected] pour que le prochain [current] en obtienne un autre. */
    fun invalidate(rejected: String)
}
