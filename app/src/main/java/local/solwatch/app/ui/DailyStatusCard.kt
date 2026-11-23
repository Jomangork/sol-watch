package local.solwatch.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import local.solwatch.app.service.Graph

/** The optional once-a-day "still working" line. */
@Composable
fun DailyStatusCard() {
    val context = LocalContext.current
    val d by Graph.dailyStatusState
    Section("Daily status") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = d.enabled, onCheckedChange = { Graph.setDailyStatus(context, d.copy(enabled = it)) })
            Text("  Send a status line once a day")
        }
        TimeRow("At", d.minute, d.enabled) { Graph.setDailyStatus(context, d.copy(minute = it)) }
        Text(
            "One line saying the watcher is working, how many alerts came in the last 24 hours, or why it is held back. " +
                "Silent by default (History only); change that under Levels by category, Server.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
