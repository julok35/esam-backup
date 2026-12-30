/* Carte analysée sans rien à copier : son bilan, puis l'envoi de ce qui n'est pas encore dans Drive. */
package fr.julok.esamsauvegarde.backup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.copy.CopyModel
import fr.julok.esamsauvegarde.copy.rememberPresence
import fr.julok.esamsauvegarde.core.backup.BackupTarget
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.Panel
import fr.julok.esamsauvegarde.ui.RadioLine
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.SectionTitle
import fr.julok.esamsauvegarde.ui.files

@Composable
internal fun NothingNewScreen(ui: BackupUi, prepared: PreparedBackup, free: Boolean) {
    val context = LocalContext.current
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    val supports by CopyModel.state.collectAsStateWithLifecycle()
    val presence = rememberPresence(active = true)
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var mobile by rememberSaveable { mutableStateOf(false) }
    val unsent = ui.unsent.entries.toList()
    val chosen = unsent.firstOrNull { it.key.shortName == picked } ?: unsent.firstOrNull()
    val unreadable = prepared.scan.unreadable.isNotEmpty()

    ScreenFrame(
        cardTitle(prepared), onBack = { BackupModel.leave() },
        action = {
            when {
                unreadable -> MainAction("Analyser de nouveau", free, ui.busy) { BackupModel.analyse(context) }
                chosen != null && drive.folder != null ->
                    MainAction("Envoyer ${files(chosen.value)} vers Drive", free, ui.busy) { BackupModel.sendSaved(context, chosen.key, mobile) }
                else -> MainAction("Fermer", free, ui.busy) { BackupModel.leave() }
            }
        },
    ) {
        ScrollBody {
            ui.error?.let { Notice(it, ui.errorTone) }
            CardVerdict(verdictFor(ui.plugged, prepared), supports.cardName ?: presence.cardName)
            CardChanged(ui.plugged, prepared)
            SsdWarning(prepared)
            Panel {
                if (!unreadable) Body("Rien de nouveau : tout ce qui a été lu sur la carte est déjà sur le SSD.")
                CardContent(prepared)
            }
            CardWarnings(prepared)
            if (ui.inQueue > 0) {
                Detail("${files(ui.inQueue)} déjà dans la file d'envoi. Suivez-${if (ui.inQueue > 1) "les" else "le"} dans l'onglet Envoi.")
            }
            if (chosen != null && !unreadable) {
                SectionTitle("Envoi")
                val folder = drive.folderFor(chosen.key.yearNumber)
                if (folder == null) {
                    Detail("Pour avoir une deuxième copie, connectez-vous à Drive dans l'onglet Envoi, puis analysez de nouveau la carte.")
                } else {
                    // Une seule intervention : rien à choisir, mais il faut voir ce qui partira.
                    if (unsent.size > 1) Body("Ces fichiers viennent de plusieurs interventions. Laquelle envoyer d'abord ?")
                    for ((target, count) in unsent) {
                        if (unsent.size > 1) RadioLine(target.intervention, target == chosen.key, "${target.source}, ${files(count)}") { picked = target.shortName }
                        else Panel {
                            Body(target.intervention)
                            Detail("${target.source}, ${files(count)} à envoyer dans « ${folder.name} »")
                        }
                    }
                    Panel { MobileSwitch(prepared, mobile) { mobile = it } }
                    YearMismatch(folder.name, chosen.key.yearNumber)
                }
            }
        }
    }
}

private val BackupTarget.shortName get() = path.joinToString("/")

/**
 * Le bilan de l'analyse sert en attendant la lecture suivante, mais jamais pour autoriser à formater. « Absente » date
 * d'avant l'analyse : une carte vraiment retirée ferme cet écran.
 */
internal fun verdictFor(plugged: PluggedCard, prepared: PreparedBackup): PluggedCard = when {
    plugged != PluggedCard.Unchecked && plugged != PluggedCard.Absent -> plugged
    prepared.balance.canFormat -> PluggedCard.Unchecked
    else -> PluggedCard.Known(prepared.balance, isLast = false)
}
