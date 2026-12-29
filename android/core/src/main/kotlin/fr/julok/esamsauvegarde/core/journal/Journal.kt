package fr.julok.esamsauvegarde.core.journal

/**
 * Journal d'essai, exporté par Julok. Ne doit jamais contenir de jeton, d'adresse mail,
 * d'URI de session ni d'identifiant de dossier Drive : l'implémentation les masque.
 */
interface Journal {
    /** [event] : nom court et stable. [data] : nombres, booléens, textes ou null. */
    fun log(event: String, data: Map<String, Any?> = emptyMap())
}
