/* Carte analysée : ce qu'il y a à copier, l'intervention, l'appareil, puis le lancement. */
package fr.julok.esamsauvegarde.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.julok.esamsauvegarde.core.backup.MediaType
import fr.julok.esamsauvegarde.core.backup.PreparedBackup
import fr.julok.esamsauvegarde.core.backup.mediaTypeOf
import fr.julok.esamsauvegarde.core.card.assessCardHealth
import fr.julok.esamsauvegarde.core.drive.yearFolderMismatch
import fr.julok.esamsauvegarde.core.metrics.formatBytes
import fr.julok.esamsauvegarde.core.metrics.unbreakable
import fr.julok.esamsauvegarde.core.naming.nameKey
import fr.julok.esamsauvegarde.core.naming.normalizeInterventionName
import fr.julok.esamsauvegarde.drive.DriveSettingsStore
import fr.julok.esamsauvegarde.ui.Answer
import fr.julok.esamsauvegarde.ui.Body
import fr.julok.esamsauvegarde.ui.ChoiceChip
import fr.julok.esamsauvegarde.ui.Detail
import fr.julok.esamsauvegarde.ui.EsamColors
import fr.julok.esamsauvegarde.ui.Field
import fr.julok.esamsauvegarde.ui.InterventionFields
import fr.julok.esamsauvegarde.ui.KEEP_ALL_CARDS
import fr.julok.esamsauvegarde.ui.MainAction
import fr.julok.esamsauvegarde.ui.Notice
import fr.julok.esamsauvegarde.ui.Panel
import fr.julok.esamsauvegarde.ui.RadioLine
import fr.julok.esamsauvegarde.ui.ScreenFrame
import fr.julok.esamsauvegarde.ui.ScrollBody
import fr.julok.esamsauvegarde.ui.SecondaryAction
import fr.julok.esamsauvegarde.ui.SectionTitle
import fr.julok.esamsauvegarde.ui.StatusLine
import fr.julok.esamsauvegarde.ui.SwitchLine
import fr.julok.esamsauvegarde.ui.Tone
import fr.julok.esamsauvegarde.ui.files
import fr.julok.esamsauvegarde.ui.number

@Composable
internal fun PreparedScreen(ui: BackupUi, prepared: PreparedBackup, free: Boolean) =
    // Les saisies survivent à un changement d'onglet, mais jamais à une autre analyse : ce serait peut-être une autre carte.
    key(System.identityHashCode(prepared)) {
        if (prepared.plan.nothingNew) NothingNewScreen(ui, prepared, free) else InterventionScreen(ui, prepared, free)
    }

internal fun cardTitle(prepared: PreparedBackup) = prepared.known?.label?.let { "Carte reconnue : $it" } ?: "Carte analysée"

@Composable
private fun InterventionScreen(ui: BackupUi, prepared: PreparedBackup, free: Boolean) {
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
        cardTitle(prepared),
        onBack = { BackupModel.leave() },
        name = prepared.known?.label != null,
        action = {
            if (!prepared.hasRoom) StatusLine("Pas assez de place sur le SSD", Tone.FAILURE, style = MaterialTheme.typography.bodyMedium)
            else if (folder == null) StatusLine("Sans animal ni lieu : « à renommer ».", Tone.WARNING, style = MaterialTheme.typography.bodyMedium)
            else Text(
                unbreakable("Dossier : $folder"), color = EsamColors.text,
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            // Un autre SSD demande une autre analyse : le choix se fait à l'accueil de l'onglet.
            if (!prepared.hasRoom) MainAction("Changer de SSD", free) { BackupModel.leave() }
            else MainAction(if (send) "Sauvegarder et envoyer" else "Sauvegarder", free, ui.busy) {
                BackupModel.start(context, existing, animals, place, source, send, mobile)
            }
        },
    ) {
        ScrollBody {
            ui.error?.let { Notice(it, ui.errorTone) }
            CardChanged(ui.plugged, prepared)
            SsdWarning(prepared)
            Summary(prepared)
            CardWarnings(prepared)
            ui.interrupted?.let {
                Notice(
                    "La sauvegarde interrompue de « ${it.target.intervention} » ne pourra plus être reprise si vous démarrez celle-ci. " +
                        "Ses fichiers déjà copiés restent sur le SSD : pour la finir, analysez de nouveau sa carte.",
                    Tone.WARNING,
                )
            }

            SectionTitle("Intervention")
            if (ui.nearby.isNotEmpty()) {
                if (existing == null) Body("Même intervention ? Choisissez son dossier.")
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
                val interventionYear = existing?.year?.toIntOrNull() ?: ui.date.year
                val year = drive.folderFor(interventionYear)
                if (year == null) {
                    Body("Sauvegarde sur le SSD seulement.")
                    Detail("Pour envoyer aussi, connectez-vous d'abord à Drive dans l'onglet Envoi.")
                } else {
                    SwitchLine("Envoyer aussi vers Drive", "Dans « ${year.name} », même téléphone verrouillé.", sendWanted) { sendWanted = it }
                    if (sendWanted) {
                        SwitchLine(
                            "Envoyer chaque fichier dès qu'il est copié",
                            if (ui.sendWhileCopying) "La copie peut être plus lente." else "Sinon, l'envoi commence une fois toute la carte copiée.",
                            ui.sendWhileCopying,
                        ) { BackupModel.setSendWhileCopying(context, it) }
                        MobileSwitch(prepared, mobile) { mobile = it }
                        YearMismatch(year.name, interventionYear)
                    }
                }
            }
        }
    }
}

/** Ce qu'il y a à copier, puis tout ce que contient la carte. */
@Composable
private fun Summary(prepared: PreparedBackup) = Panel {
    val summary = prepared.plan.summary
    val toCopy = summary.copy + summary.hashThenDecide
    Text("${files(toCopy.count)} ${if (summary.hashThenDecide.count > 0) "à copier ou à contrôler" else "à copier"}, ${formatBytes(toCopy.bytes)}", color = EsamColors.text, style = MaterialTheme.typography.titleLarge)
    CardContent(prepared, summary.skipQuick.count.takeIf { it > 0 }?.let { "Déjà sur le SSD : ${number(it)}." })
}

/** Android peut rendre un dossier illisible comme vide, sans erreur : seul l'appareil permet de s'en apercevoir. */
@Composable
internal fun CardContent(prepared: PreparedBackup, already: String? = null) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val scan = prepared.scan
    val types = remember(prepared) {
        // Un « .SRT » suit sa vidéo pour l'ordre de copie, mais l'appareil ne le compte pas.
        scan.files.groupingBy { file -> file.candidate.name.let { if (it.endsWith(".srt", ignoreCase = true)) null else mediaTypeOf(it) } }.eachCount()
    }
    val counts = listOf(MediaType.VIDEO to "vidéo", MediaType.PHOTO to "photo", null to "autre").mapNotNull { (type, word) ->
        types[type]?.let { "${number(it)}\u00A0$word${if (it > 1) "s" else ""}" }
    }
    // Le compte et son détail se comparent ensemble à l'appareil : une seule phrase.
    Body(listOfNotNull("Lu sur la carte : ${files(scan.files.size)}, ${formatBytes(scan.bytes)}.", counts.takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = "."), already).joinToString(" "))
    Body("Comparez avec l'appareil. S'il en a plus, rebranchez et réanalysez.")
}

/** Le SSD n'a plus tout son suivi. En tête : une carte formatée entre-temps ne se rattrape pas. */
@Composable
internal fun SsdWarning(prepared: PreparedBackup) {
    val warning = prepared.warning ?: return
    if (KEEP_ALL_CARDS in warning) Answer(KEEP_ALL_CARDS, Tone.WARNING, warning.replace("$KEEP_ALL_CARDS.", "").trim())
    else Notice(warning, Tone.WARNING)
}

/** Ce qu'il faut savoir avant de démarrer. */
@Composable
internal fun CardWarnings(prepared: PreparedBackup) {
    if (!prepared.hasRoom) Notice("Le SSD n'a plus assez de place : ${formatBytes(prepared.freeBytes ?: 0)} libres. Changez de SSD, ou faites de la place.")
    if (prepared.scan.unreadable.isNotEmpty()) {
        Notice("Illisible sur la carte : ${prepared.scan.unreadable.take(3).joinToString(", ")}. Nettoyez les contacts, puis analysez de nouveau.")
    }
    prepared.known?.let(::assessCardHealth)?.reasons?.forEach { Notice(it.userMessage, Tone.WARNING) }
}

/** L'analyse affichée ne vaut que pour la carte qui a été lue. */
@Composable
internal fun CardChanged(plugged: PluggedCard, prepared: PreparedBackup) {
    if (plugged is PluggedCard.Known && plugged.balance.cardId != prepared.balance.cardId) {
        Notice("Ce n'est plus la carte analysée. Revenez en arrière, puis analysez celle-ci.", Tone.WARNING)
    }
}

@Composable
internal fun MobileSwitch(prepared: PreparedBackup, checked: Boolean, onChange: (Boolean) -> Unit) = SwitchLine(
    "Utiliser aussi les données mobiles",
    if (checked) "Jusqu'à ${formatBytes(prepared.scan.bytes)} sur votre forfait." else "Sinon, l'envoi attend le Wi-Fi.",
    checked, onChange = onChange,
)

@Composable
internal fun YearMismatch(folderName: String, year: Int) {
    yearFolderMismatch(folderName, year)?.let { StatusLine(it, Tone.WARNING, style = MaterialTheme.typography.bodyMedium) }
}

/** Appareils déjà saisis, en un appui. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentSources(recent: List<String>, current: String, onChoose: (String) -> Unit) {
    if (recent.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        recent.forEach { name ->
            ChoiceChip(name, nameKey(name) == nameKey(current.trim())) { onChoose(name) }
        }
    }
}
