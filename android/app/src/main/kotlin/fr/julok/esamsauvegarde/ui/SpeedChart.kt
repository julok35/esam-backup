package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.core.metrics.Phase
import fr.julok.esamsauvegarde.core.metrics.Sample
import fr.julok.esamsauvegarde.core.metrics.formatDecimal
import fr.julok.esamsauvegarde.core.metrics.formatDuration
import fr.julok.esamsauvegarde.core.metrics.formatRate
import fr.julok.esamsauvegarde.core.metrics.phaseLabel
import fr.julok.esamsauvegarde.core.metrics.thermalLabel
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Couleurs et texte du thème : le dessin, hors de Compose, ne peut pas les demander lui-même. */
private class Look(val colors: EsamPalette, val label: TextStyle)

/**
 * Vitesse dans le temps, avec dessous l'état thermique et, pour un envoi, le réseau : on voit d'un
 * coup d'œil si une baisse coïncide avec une chauffe ou un changement de réseau.
 */
@Composable
fun SpeedChart(samples: List<Sample>, showNetwork: Boolean, modifier: Modifier = Modifier) {
    if (samples.isEmpty()) {
        Text("La courbe apparaît après la première seconde.", modifier, color = EsamColors.textSecondary)
        return
    }
    val measurer = rememberTextMeasurer()
    val summary = remember(samples) { describe(samples) }
    val look = Look(EsamColors, MaterialTheme.typography.labelSmall.copy(color = EsamColors.textSecondary))
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Vitesse (Mo/s) dans le temps", color = EsamColors.textSecondary, style = MaterialTheme.typography.labelMedium)
        Canvas(
            Modifier.fillMaxWidth().height(if (showNetwork) 210.dp else 185.dp).semantics { contentDescription = summary },
        ) { drawChart(samples, showNetwork, measurer, look) }
        Legend(samples)
    }
}

private fun describe(samples: List<Sample>): String {
    val fastest = samples.maxOf { it.bytesPerSecond }
    val hottest = samples.mapNotNull { it.device.thermalStatus }.maxOrNull()
    return "Courbe de vitesse sur ${formatDuration(samples.last().elapsedMs)}, jusqu'à ${formatRate(fastest)}. " +
        "État thermique le plus élevé : ${thermalLabel(hottest)}."
}

private fun DrawScope.drawChart(samples: List<Sample>, showNetwork: Boolean, measurer: TextMeasurer, look: Look) {
    val labelHeight = measurer.measure("0", look.label).size.height.toFloat()
    val bandHeight = labelHeight + 2.dp.toPx()
    val bandGap = 4.dp.toPx()
    val step = niceStep(samples.maxOf { it.bytesPerSecond } / 1_000_000)
    val top = step * 3
    val left = measurer.measure(formatDecimal(top, 1), look.label).size.width + 6.dp.toPx()
    val bands = if (showNetwork) 2 else 1
    val plot = Size(size.width - left, size.height - labelHeight * 1.5f - bands * (bandHeight + bandGap) - labelHeight / 2)
    if (plot.width <= 0 || plot.height <= 0) return
    val origin = Offset(left, labelHeight / 2)
    val bottom = origin.y + plot.height
    val span = maxOf(samples.last().elapsedMs, 10_000L)

    fun x(ms: Long) = origin.x + plot.width * ms / span
    fun y(bytesPerSecond: Double) = bottom - (plot.height * (bytesPerSecond / 1_000_000 / top)).toFloat()

    for (i in 0..3) {
        val value = step * i
        val lineY = y(value * 1_000_000)
        drawLine(if (i == 0) look.colors.outline else look.colors.grid, Offset(left, lineY), Offset(size.width, lineY))
        val text = measurer.measure(formatDecimal(value, 1), look.label)
        drawText(text, topLeft = Offset(left - 6.dp.toPx() - text.size.width, lineY - text.size.height / 2f))
    }

    drawSpeed(samples, ::x, ::y, origin.y, bottom, look.colors)

    var bandTop = bottom + bandGap
    drawBand(samples, ::x, bandTop, bandHeight, measurer, look, { thermalLabel(it.device.thermalStatus) }) {
        thermalColor(it.device.thermalStatus)
    }
    if (showNetwork) {
        bandTop += bandHeight + bandGap
        drawBand(samples, ::x, bandTop, bandHeight, measurer, look, { it.device.network ?: "Aucun réseau" }) {
            when (it.device.network) {
                "Wi-Fi" -> Color(0xFF0F4A96)
                null -> Color(0xFF6B6B6B)
                else -> Color(0xFF4B4B4B)
            }
        }
    }

    val axisTop = bandTop + bandHeight + 2.dp.toPx()
    drawText(measurer.measure("0", look.label), topLeft = Offset(left, axisTop))
    val middle = measurer.measure(formatDuration(span / 2), look.label)
    drawText(middle, topLeft = Offset(left + (plot.width - middle.size.width) / 2, axisTop))
    val end = measurer.measure(formatDuration(span), look.label)
    drawText(end, topLeft = Offset(size.width - end.size.width, axisTop))
}

/** Chaque mesure est un palier sur la durée qu'elle couvre ; une attente est une zone grise à zéro. */
private fun DrawScope.drawSpeed(samples: List<Sample>, x: (Long) -> Float, y: (Double) -> Float, top: Float, bottom: Float, colors: EsamPalette) {
    val paths = LinkedHashMap<Phase, Path>()
    val minimum = 2.dp.toPx()
    var start = 0L
    var previous: Phase? = null
    for (sample in samples) {
        val from = x(start)
        val to = x(sample.elapsedMs)
        if (sample.phase == Phase.WAITING) {
            // Au moins 2 dp de large : une coupure d'une seconde se voit encore après des heures.
            val width = maxOf(to - from, minimum)
            drawRect(colors.waiting.copy(alpha = 0.22f), Offset(from, top), Size(width, bottom - top))
            drawLine(colors.waiting, Offset(from, bottom), Offset(from + width, bottom), 3.dp.toPx())
        } else {
            val path = paths.getOrPut(sample.phase) { Path() }
            val level = y(sample.bytesPerSecond)
            if (previous == sample.phase) path.lineTo(from, level) else path.moveTo(from, level)
            path.lineTo(to, level)
        }
        start = sample.elapsedMs
        previous = sample.phase
    }
    for ((phase, path) in paths) {
        drawPath(path, colors.of(phase), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Bande d'état : une couleur par état, et son nom quand la place le permet. */
private fun DrawScope.drawBand(
    samples: List<Sample>,
    x: (Long) -> Float,
    top: Float,
    height: Float,
    measurer: TextMeasurer,
    look: Look,
    label: (Sample) -> String,
    color: (Sample) -> Color,
) {
    var start = 0L
    var index = 0
    while (index < samples.size) {
        val name = label(samples[index])
        val fill = color(samples[index])
        while (index < samples.size && label(samples[index]) == name) index++
        val end = samples[index - 1].elapsedMs
        val width = x(end) - x(start)
        drawRect(fill, Offset(x(start), top), Size(width, height))
        val onLight = fill.red > 0.85f
        val text = measurer.measure(name, look.label.copy(color = if (onLight) Color.Black else Color.White))
        if (text.size.width + 8.dp.toPx() <= width) {
            drawText(text, topLeft = Offset(x(start) + 4.dp.toPx(), top + (height - text.size.height) / 2))
        }
        start = end
    }
}

/** Graduation ronde (1, 2 ou 5 fois une puissance de dix) pour trois intervalles. */
private fun niceStep(maxMo: Double): Double {
    val raw = maxOf(maxMo, 0.3) / 3
    val power = 10.0.pow(floor(log10(raw)))
    return power * listOf(1.0, 2.0, 5.0, 10.0).first { it * power >= raw * 0.9999 }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(samples: List<Sample>) {
    val phases = Phase.entries.filter { phase -> samples.any { it.phase == phase } }
    val hottest = samples.mapNotNull { it.device.thermalStatus }.maxOrNull()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (phase in phases) LegendItem(EsamColors.of(phase), phaseLabel(phase))
        LegendItem(thermalColor(hottest), "Chauffe la plus forte : ${thermalLabel(hottest)}")
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).background(color))
        Text(label, color = EsamColors.textSecondary, style = MaterialTheme.typography.labelMedium)
    }
}
