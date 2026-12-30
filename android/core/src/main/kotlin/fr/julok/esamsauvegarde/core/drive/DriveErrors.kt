package fr.julok.esamsauvegarde.core.drive

import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class DriveErrorKind {
    /** Jeton refusé (401) : en demander un autre. */
    TOKEN_EXPIRED,

    /** À réessayer plus tard, sans rien demander à Julok. */
    TEMPORARY,

    /** Réessayer ne servira à rien : Julok doit faire quelque chose. */
    ACTION_REQUIRED,

    /** Google veut une réponse à l'écran (autorisation expirée ou retirée). */
    AUTHORIZATION_REQUIRED,
}

/**
 * Refus de Drive. [reason] est un code court de Google, sans donnée personnelle, qui peut aller
 * dans le journal. [userMessage] est affiché tel quel.
 */
class DriveException(
    val kind: DriveErrorKind,
    val reason: String,
    val userMessage: String,
    val httpCode: Int? = null,
    val retryAfterMs: Long? = null,
    cause: Throwable? = null,
    /** Google n'a rien répondu, par exemple faute de réseau pour obtenir un jeton : ce n'est pas un refus. */
    val noAnswer: Boolean = false,
) : IOException("Drive : $reason", cause) {
    /** Vrai si l'erreur n'a pas été reconnue : la cause affichée est alors générale. */
    val isUnknown: Boolean get() = !DriveErrors.isKnown(reason)

    /** Google répond que l'élément n'existe pas, ou plus pour ce compte. Ni une panne, ni un droit ou un jeton refusé. */
    val isNotFound: Boolean get() = httpCode == 404

    /**
     * Google refuse cet élément-là, et réessayer n'y changera rien. Ni une panne, ni une limite de débit, ni un refus qui vaut
     * pour toute l'appli, ni un refus sans motif de Google, qu'un réseau d'hôtel peut inventer.
     */
    val refusesItem: Boolean
        get() = kind == DriveErrorKind.ACTION_REQUIRED && httpCode in 400..499 && !isNotFound && reason != UNKNOWN && !DriveErrors.isForWholeApp(reason)

    companion object {
        const val UNKNOWN = "unknown"
    }
}

/** Classement selon https://developers.google.com/workspace/drive/api/guides/handle-errors */
internal object DriveErrors {
    private val temporaryReasons = setOf(
        "rateLimitExceeded", "userRateLimitExceeded", "sharingRateLimitExceeded", "backendError", "internalError",
    )

    private const val ORGANISATION_REFUSAL =
        "Votre organisation bloque cette appli. Demandez à l'administrateur Google de l'ESAM de l'autoriser."
    private const val SCOPE_MISSING = "L'autorisation donnée à l'appli est insuffisante. Reconnectez-vous."

    private val actionMessages = mapOf(
        "storageQuotaExceeded" to "Drive plein. Libérez de la place dans Drive, puis reprenez l'envoi.",
        "quotaExceeded" to "Drive plein. Libérez de la place dans Drive, puis reprenez l'envoi.",
        "teamDriveFileLimitExceeded" to
            "Drive partagé plein : il contient trop de fichiers, corbeille comprise. Faites-y de la place.",
        "numChildrenInNonRootLimitExceeded" to
            "Ce dossier contient trop de fichiers. Choisissez un autre dossier.",
        "activeItemCreationLimitExceeded" to "Ce compte a créé trop de fichiers dans Drive.",
        "teamDriveHierarchyTooDeep" to "Ce dossier est trop profond dans le Drive partagé. Choisissez-en un autre.",
        "myDriveHierarchyDepthLimitExceeded" to "Ce dossier est trop profond dans Drive. Choisissez-en un autre.",
        "insufficientFilePermissions" to
            "Accès refusé au dossier : votre compte n'a pas le droit d'y ajouter des fichiers.",
        "insufficientParentPermissions" to
            "Accès refusé au dossier : votre compte n'a pas le droit d'y ajouter des fichiers.",
        "teamDriveMembershipRequired" to
            "Accès refusé : votre compte n'est pas membre de ce Drive partagé.",
        "appNotAuthorizedToFile" to "L'appli n'a pas accès à ce dossier. Choisissez-le à nouveau.",
        "notFound" to "Dossier ou fichier introuvable dans Drive, ou accès retiré. Choisissez le dossier à nouveau.",
        "domainPolicy" to ORGANISATION_REFUSAL,
        "admin_policy_enforced" to ORGANISATION_REFUSAL,
        "insufficientPermissions" to SCOPE_MISSING,
        "ACCESS_TOKEN_SCOPE_INSUFFICIENT" to SCOPE_MISSING,
        "accessNotConfigured" to
            "Google Drive API n'est pas activée dans le projet Google Cloud. Activez-la, puis réessayez.",
        "SERVICE_DISABLED" to
            "Google Drive API n'est pas activée dans le projet Google Cloud. Activez-la, puis réessayez.",
        "dailyLimitExceeded" to "Limite quotidienne de Google atteinte. Réessayez demain.",
    )

    /** Refus du compte, de l'autorisation ou du projet Google : ils ne disent rien d'un fichier en particulier. */
    private val wholeApp = setOf(
        "domainPolicy", "admin_policy_enforced", "insufficientPermissions", "ACCESS_TOKEN_SCOPE_INSUFFICIENT",
        "accessNotConfigured", "SERVICE_DISABLED", "dailyLimitExceeded", "storageQuotaExceeded", "quotaExceeded",
    )

    fun isForWholeApp(reason: String) = reason in wholeApp

    fun isKnown(reason: String) = reason in actionMessages || reason in temporaryReasons

    fun fromResponse(httpCode: Int, body: String, retryAfter: String?): DriveException {
        val reasons = readReasons(body)
        val retryAfterMs = retryAfter?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.times(1_000)
        val action = reasons.firstOrNull { it in actionMessages }
        val temporary = reasons.firstOrNull { it in temporaryReasons }
        return when {
            httpCode == 401 -> DriveException(
                DriveErrorKind.TOKEN_EXPIRED, "authError",
                "L'autorisation Google n'est plus acceptée. Reconnectez-vous.", httpCode,
            )
            httpCode == 408 || httpCode == 429 || httpCode >= 500 || (action == null && temporary != null) ->
                DriveException(
                    DriveErrorKind.TEMPORARY, temporary ?: "http$httpCode",
                    "Google est momentanément indisponible ou demande de ralentir.", httpCode, retryAfterMs,
                )
            action != null -> DriveException(
                DriveErrorKind.ACTION_REQUIRED, action, actionMessages.getValue(action), httpCode,
            )
            httpCode == 404 -> DriveException(
                DriveErrorKind.ACTION_REQUIRED, "notFound", actionMessages.getValue("notFound"), httpCode,
            )
            else -> DriveException(
                DriveErrorKind.ACTION_REQUIRED, reasons.firstOrNull() ?: DriveException.UNKNOWN,
                "Google Drive a refusé la demande (code $httpCode).", httpCode,
            )
        }
    }

    /** Codes de cause de Google. Le texte libre du message est ignoré : il peut citer un fichier ou un compte. */
    private fun readReasons(body: String): List<String> {
        val error = parseObject(body)?.get("error") as? JsonObject ?: return emptyList()
        val items = listOf("errors", "details").flatMap { (error[it] as? JsonArray).orEmpty() }
        return items.mapNotNull { ((it as? JsonObject)?.get("reason") as? JsonPrimitive)?.contentOrNull }
            .filter { REASON.matches(it) }
    }

    private val REASON = Regex("[A-Za-z_]{1,60}")
}

/** Objet JSON contenu dans [text], ou null si ce n'en est pas un. */
internal fun parseObject(text: String): JsonObject? = try {
    Json.parseToJsonElement(text) as? JsonObject
} catch (_: SerializationException) {
    null
}

internal fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
