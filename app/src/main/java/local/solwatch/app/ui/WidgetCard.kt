package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.WidgetSettings

/** What the home-screen widget lists, and how to put it on the home screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WidgetCard() {
    val context = LocalContext.current
    val w by Graph.widgetState
    Section("Home-screen widget") {
        Text(
            "To add it: press and hold an empty spot on your home screen, choose Widgets, then Sol Watch. " +
                "It shows your company logo, whether the watcher is running, and the next things coming up in the next 24 hours " +
                "(construction ready, research done, storage full, stock running out). It uses what the app already knows, so it costs no extra reads of the game.",
        )
        Text("How many items", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (WidgetSettings.MIN_ITEMS..WidgetSettings.MAX_ITEMS).forEach { n ->
                FilterChip(selected = w.items == n, onClick = { Graph.setWidget(context, w.copy(items = n)) }, label = { Text("$n") })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = w.showLogo, onCheckedChange = { Graph.setWidget(context, w.copy(showLogo = it)) })
            Text("  Show my company logo")
        }
        Text("The widget follows the Look page: Dark or Light, and the accent colour.", style = MaterialTheme.typography.bodySmall)
    }
}
