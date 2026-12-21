package local.solwatch.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import local.solwatch.app.watch.CardBuild
import local.solwatch.app.watch.CardPlace
import local.solwatch.app.watch.CrewState

/** The Home card "Ships being built": one block per place with a build, collapsed to one line of timing, a bar and one crew line. */
private val GREEN = Color(0xFF3FA66B)
private val AMBER = Color(0xFFD89A1E)

private fun left(ms: Long, nowMs: Long): String = if (ms <= nowMs) "now" else "in " + TimeText.compact(ms - nowMs)

private fun readyText(ms: Long?, nowMs: Long): String =
    if (ms == null) "waiting for parts" else if (ms <= nowMs) "ready now" else "ready ${left(ms, nowMs)} · ${TimeText.smart(ms, nowMs)}"

/** d23: "Corvette ×2" for a build, "Refit: Logwood-8 (Fast auxiliary)" for a refit (one ship, no count). */
private fun label(b: CardBuild): String = if (b.refit) b.name else "${b.name} ×${b.count}"

/** d23: "3 builds", "1 refit", "2 builds, 1 refit". */
private fun countText(bs: List<CardBuild>): String {
    val r = bs.count { it.refit }
    val n = bs.size - r
    return listOfNotNull(
        if (n > 0) "$n build${if (n == 1) "" else "s"}" else null,
        if (r > 0) "$r refit${if (r == 1) "" else "s"}" else null,
    ).joinToString(", ")
}

@Composable
internal fun ShipsPlaceBlock(p: CardPlace, nowMs: Long, onMap: ((String) -> Unit)? = null) {
    // a place with a problem starts open; the rest start closed; a tap changes it
    var open by rememberSaveable("ships:" + p.placeId) { mutableStateOf(p.problem) }
    val many = p.builds.size > 1
    Column(Modifier.fillMaxWidth().clickable(enabled = many) { open = !open }.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row {
            Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (onMap != null) MapLink { onMap(p.placeId) }
            val one = p.builds.firstOrNull()
            Text(if (many) "${countText(p.builds)} ${if (open) "▴" else "▾"}" else one?.let { label(it) }.orEmpty(), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
        }
        val first = p.firstReadyMs
        val last = p.lastReadyMs
        val timing = when {
            first == null -> "Waiting for parts"
            !many -> "Ready ${left(first, nowMs)} · ${TimeText.smart(first, nowMs)}"
            last == null || last == first -> "Ready ${left(first, nowMs)}"
            else -> "First ready ${left(first, nowMs)} · last ${left(last, nowMs)}"
        }
        Text(timing, style = MaterialTheme.typography.bodyMedium)
        p.progress(nowMs)?.let { LinearProgressIndicator(progress = { it.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth()) }
        val est = if (p.estimated) " (est.)" else ""
        when (p.crew) {
            CrewState.COVERED -> Text("Crew covered ✓$est", style = MaterialTheme.typography.bodySmall, color = readable(GREEN))
            CrewState.TIGHT -> Text("Crew tight: skeleton crews covered$est", style = MaterialTheme.typography.bodySmall, color = readable(AMBER))
            CrewState.SHORT -> Text("Short of crew by ${p.shortBy} · launch from Earth", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            CrewState.UNKNOWN -> {}
        }
        if (p.waitingCount > 0 && many) Text("${p.waitingCount} waiting for parts", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (many && open) {
            Column(Modifier.padding(start = 8.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                p.merged().forEach { BuildRow(it, nowMs) }
            }
        }
    }
}

@Composable
private fun BuildRow(b: CardBuild, nowMs: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label(b), style = MaterialTheme.typography.bodyMedium)
        Text(
            readyText(b.readyMs, nowMs).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall,
            color = if (b.waiting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val s = b.startMs
        val r = b.readyMs
        if (s != null && r != null && r > s) LinearProgressIndicator(progress = { ((nowMs - s).toFloat() / (r - s)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
    }
}

/** d13: a small "Map" link on a Home card row; opens the Map tab at that place (dev build only; the public build passes no handler). */
@Composable
internal fun MapLink(onClick: () -> Unit) {
    Text("Map \u203A", Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, maxLines = 1)
}
