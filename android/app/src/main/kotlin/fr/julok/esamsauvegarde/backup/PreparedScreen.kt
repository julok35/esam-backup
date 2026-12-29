/* Carte analysée : ce qu'il y a à copier, l'intervention, l'appareil, puis le lancement. */
package fr.julok.esamsauvegarde.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.backup.hasLostCopy
import fr.julok.esamsauvegarde.core.card.CardStatus
import fr.julok.esamsauvegarde.core.card.assessCardHealth
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.unbreakable
import fr.julok.esamsauvegarde.core.naming.nameKey
import fr.julok.esamsauvegarde.core.naming.normalizeInterventionName
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.Field
import fr.julok.esamsauvegarde.ui.InterventionFields
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.Panel
import fr.julok.esamsauvegarde.ui.RadioLine
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.SectionTitle
import fr.julok.esamsauvegarde.ui.SwitchLine
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files

@Composable
internal fun PreparedScreen(ui: BackupUi, prepared: PreparedBackup, free: Boolean) {
    val context = LocalContext.current
    val drive by remember { DriveSettingsStore.get(context) }.settings.collectAsStateWithLifecycle()
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var animals by rememberSaveable { mutableStateOf("") }
    var place by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf(prepared.known?.label.orEmpty()) }
    var sendWanted by rememberSaveable { mutableStateOf(true) }
    var mobile by rememberSaveable { mutableStateOf(false) }
    val existing = ui.nearby.firstOrNull { it.name == chosen }
    val folder = existing?.name ?: normalizeInterventionName(ui.date, animals, place)
    val send = drive.folder != null && sendWanted

    ScreenFrame(
        prepared.known?.label?.let { "Carte reconnue : $it" } ?: "Carte analysée",
        onBack = { BackupModel.leave() },
        action = {
            Text(
                unbreakable(folder?.let { "Dossier : $it" } ?: "Sans animal ni commune, le dossier sera nommé « à renommer »."),
                color = if (folder == null) EsamColors.warning else EsamColors.text,
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            MainAction(if (send) "Sauvegarder et envoyer" else "Sauvegarder", free && prepared.hasRoom, ui.busy) {
                BackupModel.start(context, existing, animals, place, source, send, mobile)
            }
        },
    ) {
        ScrollBody {
            ui.error?.let { Notice(it) }
            Summary(prepared)

            SectionTitle("Intervention")
            if (ui.nearby.isNotEmpty()) {
                ui.nearby.forEach { nearby -> RadioLine(nearby.name, nearby == existing) { chosen = nearby.name } }
                RadioLine("Nouvelle intervention", existing == null) { chosen = null }
            }
            if (existing == null) {
                InterventionFields(
                    ui.date, { BackupModel.moveDate(context, it) }, animals, { animals = it }, place, { place = it }, free,
                )
            }

            SectionTitle("Appareil")
            Field("Appareil ou prénom", source, { source = it }, last = true)
            RecentSources(ui.recentSources, source) { source = it }

            val toCopy = remember(prepared) { prepared.toCopy }
            if (toCopy.size > 1) OrderFold(ui.order, toCopy) { BackupModel.setOrder(context, it) }

            SectionTitle("Envoi")
            Panel {
                val year = drive.folder
                if (year == null) {
                    Body("Sauvegarde sur le SSD seulement.")
                    Detail("Pour envoyer aussi, connectez d'abord le Drive dans l'onglet Envoi.")
                } else {
                    SwitchLine("Envoyer aussi vers le Drive", "Dans « ${year.name} », même téléphone verrouillé.", sendWanted) { sendWanted = it }
                    if (sendWanted) {
                        SwitchLine(
                            "Envoyer chaque fichier dès qu'il est copié",
                            if (ui.sendWhileCopying) "La copie peut être plus lente." else "Sinon, l'envoi commence une fois toute la carte copiée.",
                            ui.sendWhileCopying,
                        ) { BackupModel.setSendWhileCopying(context, it) }
                        SwitchLine(
                            "Utiliser aussi les données mobiles",
                            if (mobile) "Jusqu'à ${formatBytes(prepared.scan.bytes)} sur votre forfait." else "Sinon, l'envoi attend le Wi-Fi.",
                            mobile,
                        ) { mobile = it }
                    }
                }
            }
        }
    }
}

/** Contenu de la carte, et tout ce qu'il faut savoir avant de démarrer. */
@Composable
private fun Summary(prepared: PreparedBackup) {
    val summary = prepared.plan.summary
    val known = prepared.known
    val toCopy = summary.copy + summary.hashThenDecide
    if (prepared.plan.nothingNew) {
        val context = LocalContext.current
        val lost = remember(prepared) { hasLostCopy(prepared.plan.files.mapNotNull { it.match?.sha256 }, WithdrawnStore(context).hashes) }
        val copies = if (lost) "une copie vérifiée, sur le SSD, car un de ses fichiers a été mis à la corbeille de Drive"
        else if (known?.status == CardStatus.ARCHIVED) "deux copies vérifiées, SSD et Drive" else "une copie vérifiée, sur le SSD"
        Notice("Rien de nouveau : les ${files(prepared.scan.files.size)} sont déjà sur le SSD. Pour cette carte : $copies.", Tone.SUCCESS)
    } else {
        Panel {
            Text("${files(toCopy.count)} à copier, ${formatBytes(toCopy.bytes)}", style = MaterialTheme.typography.headlineSmall)
            // Rien de déjà copié : le total de la carte est le nombre du dessus.
            if (summary.skipQuick.count > 0) Detail(
                "Sur la carte : ${files(prepared.scan.files.size)}, ${formatBytes(prepared.scan.bytes)}. " +
                    "Déjà sur le SSD : ${summary.skipQuick.count}.",
            )
        }
    }
    if (!prepared.hasRoom) Notice("Le SSD n'a plus assez de place : ${formatBytes(prepared.freeBytes ?: 0)} libres. Branchez-en un autre.")
    if (prepared.scan.unreadable.isNotEmpty()) {
        Notice("Illisible sur la carte : ${prepared.scan.unreadable.take(3).joinToString(", ")}. Nettoyez les contacts, puis analysez de nouveau.")
    }
    prepared.warning?.let { Notice(it, Tone.WARNING) }
    known?.let(::assessCardHealth)?.reasons?.forEach { Notice(it.userMessage, Tone.WARNING) }
}

/** Appareils déjà saisis, en un appui. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentSources(recent: List<String>, current: String, onChoose: (String) -> Unit) {
    if (recent.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        recent.forEach { name ->
            FilterChip(
                selected = nameKey(name) == nameKey(current.trim()), onClick = { onChoose(name) },
                label = { Text(name, style = MaterialTheme.typography.bodyMedium) }, modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}
