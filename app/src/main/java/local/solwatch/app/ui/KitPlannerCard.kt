package local.solwatch.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import local.solwatch.app.watch.KitCatalog
import local.solwatch.app.watch.KitPlanner
import local.solwatch.app.watch.KitSettings

@Composable
internal fun Stepper(label: String, value: Int, note: String = "", step: Int = 1, onChange: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedButton(onClick = { onChange(value - step) }) { Text("-") }
        Text("$value", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { onChange(value + step) }) { Text("+") }
    }
}

private fun nice(id: String) = id.replace('_', ' ').replaceFirstChar { it.uppercase() }

private fun parse(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

private fun fmt(x: Double?): String = x?.let { if (it == Math.rint(it)) it.toLong().toString() else it.toString() } ?: ""

/**
 * The kit planner: how many of each kit, optional crew, the upkeep buffer, and the tonnage of the shipment. Folded until the
 * player opens it once; it stays open after that for the plot. Numbers only: the player decides what to compare them with.
 */
@Composable
fun KitPlannerCard(
    settings: KitSettings, open: Boolean, masses: Map<String, Double>, upkeepPerLevel: Double?, hasSites: Boolean,
    onOpen: (Boolean) -> Unit, onChange: (KitSettings) -> Unit,
    /** The Kit planner page: no plot behind it, so no fold-out title and no estimate from our sites. */
    standalone: Boolean = false,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!standalone) Column(Modifier.fillMaxWidth().clickable { onOpen(!open) }) {
                Text("Kit planner", style = MaterialTheme.typography.titleMedium)
                if (!open) Text("Tap to plan a shipment: kit, supplies and tonnage.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open) {
                Text("Choose the kits and the app adds up what to bring and what it weighs. Numbers only: you decide what to compare them with.", style = MaterialTheme.typography.bodySmall)
                var confirmClear by remember { mutableStateOf(false) }
                var clearTick by remember { mutableStateOf(0) }
                OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) { Text("Clear all") }
                if (confirmClear) AlertDialog(
                    onDismissRequest = { confirmClear = false },
                    title = { Text("Clear all kit amounts?") },
                    text = { Text("The kits, crew and tonnages you entered are cleared. The upkeep buffer stays.") },
                    confirmButton = { TextButton(onClick = { confirmClear = false; clearTick++; onChange(settings.cleared()) }) { Text("Clear all") } },
                    dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
                )
                var stepSize by remember { mutableStateOf(1) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Step", style = MaterialTheme.typography.bodySmall)
                    listOf(1, 5, 10, 100).forEach { n ->
                        FilterChip(selected = stepSize == n, onClick = { stepSize = n }, label = { Text("$n") })
                    }
                }
                KitCatalog.ALL.forEach { k ->
                    Stepper(k.name, settings.count(k.id), k.note, stepSize) { n -> onChange(settings.copy(counts = settings.counts + (k.id to n)).clamped()) }
                }
                Stepper("Crew (optional)", settings.crew, step = stepSize) { onChange(settings.copy(crew = it).clamped()) }
                Stepper("Upkeep buffer (real days)", settings.bufferDays, step = stepSize) { onChange(settings.copy(bufferDays = it).clamped()) }

                var avail by remember(clearTick) { mutableStateOf(fmt(settings.availableT)) }
                var loaded by remember(clearTick) { mutableStateOf(fmt(settings.loadedT)) }
                var mech by remember(clearTick) { mutableStateOf(fmt(settings.mechanicalT)) }
                var org by remember(clearTick) { mutableStateOf(fmt(settings.organicT)) }
                val num = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                OutlinedTextField(
                    value = avail, onValueChange = { avail = it; onChange(settings.copy(availableT = parse(it)).clamped()) },
                    label = { Text("Tonnage available (t)") }, keyboardOptions = num, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = loaded, onValueChange = { loaded = it; onChange(settings.copy(loadedT = parse(it)).clamped()) },
                    label = { Text("Already loaded (t, optional)") }, keyboardOptions = num, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = org, onValueChange = { org = it; onChange(settings.copy(organicT = parse(it)).clamped()) },
                    label = { Text("Organic supplies, typed (t, optional)") }, keyboardOptions = num, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = mech, onValueChange = { mech = it; onChange(settings.copy(mechanicalT = parse(it)).clamped()) },
                    label = { Text("Mechanical supplies, typed (t, optional)") }, keyboardOptions = num, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )

                val r = KitPlanner.compute(settings, masses, upkeepPerLevel)
                Text("What to bring", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                if (r.goods.isEmpty()) Text("No kits chosen.")
                r.goods.forEach { g ->
                    Row { Text("${nice(g.goodId)}  x ${fmt(g.qty)}", modifier = Modifier.weight(1f)); Text(KitPlanner.t(g.tonnes)) }
                }
                if (settings.crew > 0 || settings.organicT != null) Row {
                    Column(Modifier.weight(1f)) {
                        Text("Organic supplies")
                        Text(if (settings.organicT != null) "Your typed figure" else "${settings.crew} crew, ${settings.bufferDays} real days, 1.05 kg a person a game day (0.67 at Tros)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(KitPlanner.t(r.organicT))
                }
                if (r.fuelT > 0) Row {
                    Column(Modifier.weight(1f)) {
                        Text("Enriched uranium")
                        Text("${settings.count("fission")} fission levels, ${settings.bufferDays} real days (0.01 t a level a game day)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(KitPlanner.t(r.fuelT))
                }
                Row {
                    Column(Modifier.weight(1f)) {
                        Text("Mechanical supplies")
                        Text(
                            when {
                                r.mechanicalT == null && standalone -> "Not counted: type a figure above. For an estimate, open the plot in Plans."
                                r.mechanicalT == null && !hasSites -> "No sites here to learn from: type a figure above."
                                r.mechanicalT == null -> "Type a figure above or choose standard kits."
                                r.mechanicalEstimated -> "Estimate: our own sites' upkeep per level, one level per standard kit, ${settings.bufferDays} real days"
                                else -> "Your typed figure"
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(r.mechanicalT?.let { KitPlanner.t(it) } ?: "-")
                }
                Row(Modifier.padding(top = 6.dp)) { Text("Shipment total", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f)); Text(KitPlanner.t(r.packT), style = MaterialTheme.typography.titleSmall) }
                if (settings.loadedT != null) Row { Text("Used with what is loaded", modifier = Modifier.weight(1f)); Text(KitPlanner.t(r.usedT)) }
                val free = r.freeT
                if (free != null) Row {
                    Text(if (free >= 0) "Free" else "Over by", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(
                        KitPlanner.t(Math.abs(free)), style = MaterialTheme.typography.titleSmall,
                        color = if (free >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                } else Text("Type the tonnage available to see what is free.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
