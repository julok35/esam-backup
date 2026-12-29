package fr.julok.esamsauvegarde.drive

import android.accounts.Account
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest.Prompt
import com.google.android.gms.auth.api.identity.AuthorizationRequest.ResourceParameter
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Autorisation Google limitée à `drive.file` : les éléments créés par l'appli ou désignés par
 * Julok. Rien n'est appelé avant la première action dans l'écran d'envoi. Méthodes bloquantes, à
 * appeler hors du fil de l'écran.
 */
class GoogleAuth(context: Context) : AccessTokens {
    private val settings = DriveSettingsStore.get(context)
    private val client by lazy { Identity.getAuthorizationClient(context.applicationContext) }

    /** Connexion et choix du dossier, en une fois, dans les écrans de Google. */
    fun requestFolder(): AuthorizationResult = await(
        client.authorize(
            baseRequest()
                .addResourceParameter(ResourceParameter.PICKER_OAUTH_TRIGGER, "true")
                .addResourceParameter(ResourceParameter.PICKER_ALLOW_FOLDER_SELECTION, "true")
                .setPrompt(Prompt.CONSENT or Prompt.SELECT_ACCOUNT)
                .build(),
        ),
    )

    fun readFolderAnswer(data: Intent?): AuthorizationResult = try {
        client.getAuthorizationResultFromIntent(data)
    } catch (e: ApiException) {
        throw explain(e)
    }

    /** Jeton obtenu sans écran, toujours pour le compte choisi à la connexion. */
    override fun current(): String = silently {
        val email = settings.settings.value.email ?: throw needsUser("notConnected")
        val result = await(client.authorize(baseRequest().setAccount(Account(email, GOOGLE_ACCOUNT)).build()))
        if (result.hasResolution()) throw needsUser("consentNeeded")
        result.accessToken ?: throw needsUser("noToken")
    }

    override fun invalidate(rejected: String) = silently<Unit> {
        await(client.clearToken(ClearTokenRequest.builder().setToken(rejected).build()))
    }

    /** Demande un jeton neuf à Google. Vrai s'il est réellement différent du précédent. */
    fun renew(): Boolean {
        val before = current()
        invalidate(before)
        return current() != before
    }

    private fun baseRequest() = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(DRIVE_FILE)))
        .setOptOutIncludingGrantedScopes(true)

    private fun <T> await(task: Task<T>): T = try {
        Tasks.await(task, 60, TimeUnit.SECONDS)
    } catch (e: ExecutionException) {
        throw explain(e.cause ?: e)
    } catch (e: TimeoutException) {
        throw temporary("timeout", e)
    }

    private fun <T> silently(action: () -> T): T = try {
        action()
    } catch (e: DriveException) {
        throw duringSend(e)
    }

    companion object {
        private const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
        private const val GOOGLE_ACCOUNT = "com.google"
        private const val PICKED_IDS = "picked_file_ids"

        fun pickedIds(result: AuthorizationResult): List<String> =
            result.tokenResponseParams?.getString(PICKED_IDS).orEmpty()
                .split(',').map { it.trim() }.filter { it.isNotEmpty() }

        private fun needsUser(reason: String) = DriveException(
            DriveErrorKind.AUTHORIZATION_REQUIRED, reason,
            "Google demande votre accord. Ouvrez l'appli, puis reconnectez-vous dans l'onglet Envoi.",
        )

        private fun temporary(reason: String, cause: Throwable) = DriveException(
            DriveErrorKind.TEMPORARY, reason,
            "Google n'a pas pu répondre (code : $reason). Si le réglage Google Cloud n'est pas encore fait, ou date " +
                "de moins de quelques heures, c'est la cause la plus probable. Sinon, vérifiez le réseau.",
            cause = cause, noAnswer = true,
        )

        private fun notConfigured(reason: String, cause: Throwable) = DriveException(
            DriveErrorKind.ACTION_REQUIRED, reason,
            "Google ne reconnaît pas cette appli (code : $reason). Le réglage Google Cloud n'est pas fait, ou pas " +
                "encore pris en compte. Vérifiez le client Android : package fr.julok.esamsauvegarde et empreinte SHA-1.",
            cause = cause,
        )

        /**
         * Même erreur, mais pour un jeton demandé sans écran, en plein envoi. Elle ne vient d'aucun fichier : un
         * vrai refus arrête toute la file, une panne des services Google se réessaie.
         */
        internal fun duringSend(error: DriveException): DriveException {
            if (error.kind != DriveErrorKind.ACTION_REQUIRED) return error
            val refusal = error.reason == "accessDenied" || error.reason.endsWith("-28444") ||
                error.reason == "google${CommonStatusCodes.DEVELOPER_ERROR}"
            return DriveException(
                if (refusal) DriveErrorKind.AUTHORIZATION_REQUIRED else DriveErrorKind.TEMPORARY,
                error.reason, error.userMessage, cause = error, noAnswer = !refusal,
            )
        }

        /** Traduit une erreur des services Google. Le texte d'origine n'est jamais montré ni noté. */
        fun explain(error: Throwable): DriveException {
            if (error !is ApiException) return temporary("playServices", error)
            val detail = error.message.orEmpty().lowercase()
            val code = error.statusCode
            val reason = "google$code"
            if (REFUSALS.any { it in detail }) {
                return DriveException(
                    DriveErrorKind.ACTION_REQUIRED, "accessDenied",
                    "Connexion refusée. Si vous n'avez pas refusé vous-même, l'organisation bloque cette appli : " +
                        "demandez à l'administrateur Google de l'ESAM de l'autoriser.",
                    cause = error,
                )
            }
            // Même cause que DEVELOPER_ERROR, mais donnée par Google sous un code général.
            if (NOT_CONFIGURED.any { it in detail }) return notConfigured("$reason-28444", error)
            return when (code) {
                CommonStatusCodes.DEVELOPER_ERROR -> notConfigured(reason, error)
                CommonStatusCodes.CANCELED -> DriveException(
                    DriveErrorKind.ACTION_REQUIRED, reason, "Connexion annulée.", cause = error,
                )
                CommonStatusCodes.SIGN_IN_REQUIRED, CommonStatusCodes.INVALID_ACCOUNT,
                CommonStatusCodes.RESOLUTION_REQUIRED,
                -> needsUser(reason)
                CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.INTERNAL_ERROR, CommonStatusCodes.INTERRUPTED,
                CommonStatusCodes.TIMEOUT, CommonStatusCodes.API_NOT_CONNECTED, CommonStatusCodes.REMOTE_EXCEPTION,
                CommonStatusCodes.CONNECTION_SUSPENDED_DURING_CALL, CommonStatusCodes.RECONNECTION_TIMED_OUT,
                CommonStatusCodes.RECONNECTION_TIMED_OUT_DURING_UPDATE,
                -> temporary(reason, error)
                else -> DriveException(
                    DriveErrorKind.ACTION_REQUIRED, reason,
                    "Google a refusé la connexion (erreur $code). Réessayez.", cause = error,
                )
            }
        }

        private val NOT_CONFIGURED = listOf("28444", "developer console", "unregistered_on_api_console")
        private val REFUSALS = listOf("access_denied", "admin_policy_enforced", "org_internal", "disallowed_useragent")
    }
}

/** Jeton reçu à l'instant dans l'écran de Google, avant que le compte ne soit connu. */
internal class JustGrantedToken(private val token: String) : AccessTokens {
    override fun current() = token
    override fun invalidate(rejected: String) = Unit
}
