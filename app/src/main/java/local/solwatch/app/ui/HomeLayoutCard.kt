package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.DashLayout
import local.solwatch.app.watch.DashLayoutState

/** Settings, Home layout: move each Home card up or down, switch it off, or reset to the default order. */
@Composable
fun HomeLayoutCard() {
    val context = LocalContext.current
    val store = remember { Graph.store(context) }
    var layout by remember { mutableStateOf(DashLayout.parse(runCatching { store.loadState(DashLayout.STATE) }.getOrNull())) }
    fun set(l: DashLayoutState) { layout = l; runCatching { store.saveState(DashLayout.STATE, DashLayout.json(l)) } }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Cards on the Home tab", style = MaterialTheme.typography.titleMedium)
            Text("Use the arrows to move a card, and the switch to show or hide it. Home picks this up the next time you open it.", style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Projects under their factions", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (layout.projectsUnder) "UEG projects, community projects, Ambitions and terraforming show in the Factions card."
                        else "They show in their own Projects card; the Factions card shows standing only.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = layout.projectsUnder, onCheckedChange = { set(layout.copy(projectsUnder = it)) })
            }
            val shown = DashLayout.listed(layout)
            shown.forEachIndexed { i, id ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(DashLayout.name(id), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { set(DashLayout.moveListed(layout, id, -1)) }, enabled = i > 0) { Text("\u25B2") }
                    TextButton(onClick = { set(DashLayout.moveListed(layout, id, 1)) }, enabled = i < shown.size - 1) { Text("\u25BC") }
                    Switch(checked = id !in layout.hidden, onCheckedChange = { set(DashLayout.toggle(layout, id)) })
                }
            }
            OutlinedButton(onClick = { set(DashLayout.reset(layout)) }) { Text("Reset to the default order") }
        }
    }
}
