/* Contrôle avant départ : l'envoi suivra-t-il ? Affiché pendant que la copie, elle, a déjà commencé. */
package fr.julok.esamsauvegarde.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.core.queue.SendReadiness
import fr.julok.esamsauvegarde.core.queue.SendReadiness.Level
import fr.julok.esamsauvegarde.drive.DriveEssay
import fr.julok.esamsauvegarde.drive.DriveFeedback
import fr.julok.esamsauvegarde.ui.Answer
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.Tone

/** Réponse de SendCheck. */
internal sealed interface Departure {
    data object Checking : Departure

    /** [mobileWouldHelp] : seul le choix « Wi-Fi uniquement » empêche l'envoi de partir maintenant. */
    data class Checked(val readiness: SendReadiness, val mobileWouldHelp: Boolean = false) : Departure

    val needsAction: Boolean get() = this is Checked && readiness.level == Level.ACTION
    val isReady: Boolean get() = this is Checked && readiness.level == Level.READY
}

/** Ce qu'il faut faire quand l'envoi ne suivrait pas. [text] et [button] annoncent toujours le même geste. */
internal data class DepartureFix(val text: String, val button: String)

/**
 * Les deux boutons ouvrent les mêmes écrans de Google, qui demandent le compte puis le dossier : seul change ce que
 * Julok vient y faire. [reason] : phrase du contrôle, qui finit souvent par la consigne.
 */
internal fun departureFix(reason: String): DepartureFix {
    val folder = "hoisissez" in reason && "onnectez-vous" !in reason
    return when {
        folder -> DepartureFix("$reason $GOOGLE_ASKS", "Choisir le dossier de l'année")
        // Le compte est bon, c'est ce dossier-là qui refuse.
        "le droit d'ajouter" in reason || reason.startsWith("Accès refusé au dossier") ->
            DepartureFix("$reason Choisissez un autre dossier, ou demandez l'accès au responsable de Drive.", "Choisir le dossier de l'année")
        "econnectez-vous" in reason -> DepartureFix("$reason $GOOGLE_ASKS", RECONNECT)
        reason.startsWith("Connectez-vous") -> DepartureFix("$reason $GOOGLE_ASKS", "Se connecter à Drive")
        else -> DepartureFix("$reason Ensuite, appuyez sur « $RECONNECT ».", RECONNECT)
    }
}

private const val RECONNECT = "Se reconnecter à Drive"
private const val GOOGLE_ASKS = "Google demande le compte, puis le dossier."

/** Peut-on partir ? [copying] : la copie avance encore, sinon il ne reste que l'envoi à débloquer. */
@Composable
internal fun DepartureNotice(departure: Departure, copying: Boolean, onConnect: () -> Unit) = when (departure) {
    Departure.Checking -> Answer("Attendez avant de partir", Tone.INFO, "La copie a commencé. Contrôle de Drive : quelques secondes.")
    is Departure.Checked -> when (departure.readiness.level) {
        // Neutre, pas verte : rien n'est encore copié ni envoyé.
        Level.READY -> Answer(GO, Tone.INFO, STAY_PLUGGED, departure.readiness.text.substringAfter("Prêt : ").replaceFirstChar { it.uppercase() })
        Level.WARNING -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val context = LocalContext.current
            // Le bouton juste dessous le dit déjà.
            val text = departure.readiness.text.let { if (departure.mobileWouldHelp) it.substringBefore(" Pour envoyer maintenant") else it }
            // Sans réseau autorisé, l'envoi partira plus tard : rien d'anormal. Google muet, rien n'est sûr.
            if (SendReadiness.UNVERIFIED in departure.readiness.text) Answer("Départ possible, envoi non garanti", Tone.WARNING, STAY_PLUGGED, text)
            else Answer("$GO, sans envoi pour l'instant", Tone.INFO, STAY_PLUGGED, text)
            if (departure.mobileWouldHelp) SecondaryAction("Autoriser les données mobiles") { BackupModel.allowMobileData(context) }
        }
        Level.ACTION -> Blocked(departureFix(departure.readiness.text), copying, onConnect)
    }
}

/** Ce que le contrôle a appris sur les cartes déjà sauvegardées. Rien à voir avec le départ : dit à part, et en premier. */
@Composable
internal fun CardsNotice(departure: Departure?) {
    val readiness = (departure as? Departure.Checked)?.readiness ?: return
    if (readiness.copiesLost) {
        Answer("Ne formatez pas les cartes concernées", Tone.WARNING, "Des dossiers déjà envoyés ne sont plus dans Drive : ils ne comptent plus comme copie." + if (readiness.copiesUnchecked) " $UNCHECKED" else "")
    } else if (readiness.copiesUnchecked) {
        Answer("Contrôlez Drive avant de formater une carte", Tone.WARNING, UNCHECKED)
    }
}

private const val UNCHECKED = "L'appli n'a pas pu contrôler tous les dossiers déjà envoyés. Avant de formater une carte, ouvrez son dossier dans « Ranger dans Drive »."

/** Copie en cours, le bouton est fixe en bas ([DepartureAction]) : à côté du texte, une police agrandie le cacherait. */
@Composable
private fun Blocked(fix: DepartureFix, copying: Boolean, onConnect: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val busy by DriveEssay.busy.collectAsStateWithLifecycle()
    val message by DriveEssay.message.collectAsStateWithLifecycle()
    // Une réponse plus ancienne de Google ne dit rien de ce blocage.
    val before = remember { message }
    Answer(
        if (copying) "À faire avant de partir" else NOT_SENT, Tone.WARNING,
        // Pendant la copie, court : l'avancement doit rester visible dessous, même en grands caractères.
        if (copying) "$NOT_SENT. ${fix.text.removeSuffix(" $GOOGLE_ASKS")}" else fix.text,
        if (copying) "La copie vers le SSD continue." else null,
    )
    if (message != before) DriveFeedback()
    if (!copying) SecondaryAction(busy ?: fix.button, busy == null, onClick = onConnect)
}

/** Le geste annoncé par « À faire avant de partir ». Rien si le départ est possible. */
@Composable
internal fun DepartureAction(departure: Departure?, onConnect: () -> Unit) {
    if (departure !is Departure.Checked || !departure.needsAction) return
    val busy by DriveEssay.busy.collectAsStateWithLifecycle()
    MainAction(departureFix(departure.readiness.text).button, busy = busy, onClick = onConnect)
}

private const val GO = "Vous pouvez partir"
private const val STAY_PLUGGED = "Laissez la carte et le SSD branchés."
private const val NOT_SENT = "L'envoi vers Drive ne suivra pas"
