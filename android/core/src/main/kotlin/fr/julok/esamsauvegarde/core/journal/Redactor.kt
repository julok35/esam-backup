package fr.julok.esamsauvegarde.core.journal

/**
 * Retire du journal ce qui identifie un compte, un dossier ou donne un accès. Dans le doute, on
 * masque : un nom de fichier illisible vaut mieux qu'un jeton exporté.
 */
object Redactor {
    private const val HIDDEN = "[masqué]"

    private val rules = listOf(
        Regex("""content(?:://|%3A%2F%2F)[^\s"'<>]+""", RegexOption.IGNORE_CASE) to "[adresse masquée]",
        // L'URI de session suffit à elle seule pour envoyer des données : masquée en entier.
        Regex("""https?://[^\s"'<>]*upload_?id[^\s"'<>]*""", RegexOption.IGNORE_CASE) to "[session masquée]",
        Regex("""(upload_?id)["']?\s*(?:=|:|%3D)\s*["']?[^\s"'&,;}]+""", RegexOption.IGNORE_CASE) to "$1=$HIDDEN",
        Regex("""\b(bearer)[\s:]+[^\s"',;}]+""", RegexOption.IGNORE_CASE) to "$1 $HIDDEN",
        Regex("""\bya29\.[^\s"'&,;}]*""", RegexOption.IGNORE_CASE) to HIDDEN,
        Regex("""[\p{L}\p{N}._%+'-]+(?:@|%40)[\p{L}\p{N}-]+(?:\.[\p{L}\p{N}-]+)+""") to "[adresse mail masquée]",
    )

    private val token = Regex("[A-Za-z0-9_-]{16,}")
    private val sha256 = Regex("[0-9a-fA-F]{64}")
    private val djiName = Regex("DJI_[0-9]{4,14}(?:[_-][A-Za-z0-9]{1,12})*")

    /** Champs masqués quel que soit leur contenu, si c'est du texte. */
    private val secretKey = Regex(
        "token|bearer|authorization|e-?mail|account(_?name)?|(.*_?)?uri|(.*_?)?upload_?id|session(_?ur[il]|_?id)?|" +
            "(.*_?)?(folder|parent|drive|file|document|tree)_?ids?|(.*_?)?(secret|password)|(access|refresh|id)_?token",
        RegexOption.IGNORE_CASE,
    )

    fun text(value: String): String {
        val cleaned = rules.fold(value) { current, (pattern, replacement) -> pattern.replace(current, replacement) }
        return token.replace(cleaned) { if (looksLikeIdentifier(it.value)) "[identifiant masqué]" else it.value }
    }

    fun isSecretKey(key: String): Boolean = secretKey.matches(key)

    /** Un identifiant Drive mélange chiffres, minuscules et majuscules sans former de mots. */
    private fun looksLikeIdentifier(value: String): Boolean {
        if (sha256.matches(value) || djiName.matches(value)) return false
        return (value.length >= 25 && isMixed(value)) || value.split('_', '-').any { it.length >= 10 && isMixed(it) }
    }

    private fun isMixed(value: String) =
        value.any(Char::isDigit) && value.any { it in 'a'..'z' } && value.any { it in 'A'..'Z' }
}
