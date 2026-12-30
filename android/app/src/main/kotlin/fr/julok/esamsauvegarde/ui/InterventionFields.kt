/* Saisie d'une nouvelle intervention : date, animal, commune. Commune à la sauvegarde et à l'envoi. */
package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.R
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** [onMoveDate] : nombre de jours à ajouter à [date], négatif pour reculer. */
@Composable
internal fun InterventionFields(
    date: LocalDate,
    onMoveDate: (Long) -> Unit,
    animals: String,
    onAnimals: (String) -> Unit,
    place: String,
    onPlace: (String) -> Unit,
    enabled: Boolean,
    last: Boolean = false,
) {
    // Le champ garde déjà 8 dp au-dessus de lui pour son libellé.
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DateLine(date, enabled, onMoveDate)
        Field("Animal ou animaux", animals, onAnimals)
        Field("Commune ou lieu", place, onPlace, last)
    }
}

/** [last] : le clavier se ferme au lieu de passer au champ suivant. */
@Composable
internal fun Field(label: String, value: String, onChange: (String) -> Unit, last: Boolean = false) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
    )
}

/** La veille et le lendemain en un appui, toute autre date par le calendrier. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateLine(date: LocalDate, enabled: Boolean, onMove: (Long) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedIconButton({ onMove(-1) }, Modifier.size(BUTTON_HEIGHT), enabled, shape = ButtonShape, border = outline(enabled)) { Ico(R.drawable.ic_chevron_left, "Jour d'avant") }
        SecondaryAction(date.format(DATE), enabled, Modifier.weight(1f)) { choosing = true }
        OutlinedIconButton({ onMove(1) }, Modifier.size(BUTTON_HEIGHT), enabled, shape = ButtonShape, border = outline(enabled)) { Ico(R.drawable.ic_chevron_right, "Jour d'après") }
    }
    if (choosing) {
        // Téléphone couché, le calendrier ne tient pas : la date s'écrit.
        val low = LocalConfiguration.current.screenHeightDp < CALENDAR_HEIGHT_DP
        val picker = rememberDatePickerState(
            date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), initialDisplayMode = if (low) DisplayMode.Input else DisplayMode.Picker,
        )
        DatePickerDialog(
            onDismissRequest = { choosing = false },
            confirmButton = {
                QuietAction("Choisir") {
                    choosing = false
                    val picked = picker.selectedDateMillis?.let { LocalDate.ofEpochDay(Math.floorDiv(it, DAY_MS)) }
                    if (picked != null && picked != date) onMove(ChronoUnit.DAYS.between(date, picked))
                }
            },
            dismissButton = { QuietAction("Annuler") { choosing = false } },
        ) { DatePicker(picker, Modifier.verticalScroll(rememberScrollState()), showModeToggle = false) }
    }
}

private const val CALENDAR_HEIGHT_DP = 560
private const val DAY_MS = 86_400_000L
private val DATE = DateTimeFormatter.ofPattern("EEE d MMMM yyyy", Locale.FRENCH)
