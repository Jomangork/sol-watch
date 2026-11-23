package local.solwatch.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import local.solwatch.app.watch.Pillar
import local.solwatch.app.watch.PillarReport
import local.solwatch.app.watch.PillarState

/** Drawn markers (not emoji, not font glyphs): a cross for nothing yet, a circle for in progress, a check for complete, a dash for not needed. */
enum class Marker { CHECK, CIRCLE, CROSS, DASH }

@Composable
fun MarkerIcon(marker: Marker, color: Color, size: Dp = 18.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val stroke = Stroke(width = w * 0.12f, cap = StrokeCap.Round)
        when (marker) {
            Marker.CHECK -> {
                drawLine(color, Offset(w * 0.15f, w * 0.55f), Offset(w * 0.40f, w * 0.80f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * 0.40f, w * 0.80f), Offset(w * 0.88f, w * 0.20f), stroke.width, StrokeCap.Round)
            }
            Marker.CIRCLE -> drawCircle(color, radius = w * 0.38f, center = Offset(w / 2, w / 2), style = stroke)
            Marker.CROSS -> {
                drawLine(color, Offset(w * 0.2f, w * 0.2f), Offset(w * 0.8f, w * 0.8f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * 0.8f, w * 0.2f), Offset(w * 0.2f, w * 0.8f), stroke.width, StrokeCap.Round)
            }
            Marker.DASH -> drawLine(color, Offset(w * 0.2f, w / 2), Offset(w * 0.8f, w / 2), stroke.width, StrokeCap.Round)
        }
    }
}

/** How a pillar shows on its chip: OK is a check, Watch a circle, Short a cross, not needed or unknown a dash. */
fun PillarState.marker(): Marker = when (this) {
    PillarState.OK -> Marker.CHECK
    PillarState.WARN, PillarState.STOCKED -> Marker.CIRCLE
    PillarState.BAD -> Marker.CROSS
    PillarState.NONE, PillarState.UNKNOWN -> Marker.DASH
}

private fun PillarState.word() = when (this) {
    PillarState.OK -> "Made here"
    PillarState.STOCKED -> "Stocked"
    PillarState.WARN -> "Watch"
    PillarState.BAD -> "Short"
    PillarState.NONE -> "Not needed yet"
    PillarState.UNKNOWN -> "Unknown"
}

@Composable
private fun PillarState.color(): Color = when (this) {
    PillarState.OK -> MaterialTheme.colorScheme.primary
    PillarState.BAD -> MaterialTheme.colorScheme.error
    PillarState.WARN, PillarState.STOCKED -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun shortName(p: Pillar) = when (p.id) {
    "power" -> "Power"
    "mechanical" -> "Upkeep"
    "organic" -> "Food"
    else -> p.name
}

/** The self-sustained check as three chips; tap one to open its detail. [open] holds the ids of the opened chips. */
@Composable
fun PillarChips(report: PillarReport, open: Set<String>, onToggle: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            when {
                report.selfSustained == true -> "Self-sustained: everything it needs is made here."
                report.holdingUp == true -> "Holding up on stock, but not making all of it here yet. Tap a chip for the detail."
                report.selfSustained == null -> "Nothing to judge yet, or some data is missing."
                else -> "Not self-sustained yet. Tap a chip for the detail."
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            report.pillars.forEach { p ->
                FilterChip(
                    selected = p.id in open,
                    onClick = { onToggle(p.id) },
                    label = { Text(shortName(p)) },
                    leadingIcon = { MarkerIcon(p.state.marker(), p.state.color()) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        report.pillars.filter { it.id in open }.forEach { p ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(p.name, style = MaterialTheme.typography.titleSmall)
                    Text(p.state.word(), color = p.state.color(), style = MaterialTheme.typography.titleSmall)
                }
                Text(p.headline)
                if (p.detail.isNotEmpty()) Text(p.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("Check: made here. Circle: running on stock (or low). Cross: short. Dash: not needed yet or not read.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
