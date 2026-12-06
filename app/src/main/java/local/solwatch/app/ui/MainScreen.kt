package local.solwatch.app.ui

import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.solwatch.app.data.KeyFile
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.StoredAlert

private fun time(ms: Long) = TimeText.smart(ms, seconds = true)

@Composable
fun MainScreen(padding: PaddingValues, onOpenSetup: () -> Unit = {}) {
    val context = LocalContext.current
    val keys = remember { KeyFile(context) }
    var keySaved by remember { mutableStateOf(keys.exists()) }
    var history by remember { mutableStateOf<List<StoredAlert>>(emptyList()) }
    val running by Graph.running
    val status by Graph.status
    val offline = Graph.glance.value.offline
    var attention by remember { mutableStateOf<Pair<Long, List<local.solwatch.app.watch.AttentionLine>>?>(null) }
    LaunchedEffect(status, running) {
        history = withContext(Dispatchers.IO) { Graph.store(context).recentAlerts(5) }
        attention = withContext(Dispatchers.IO) {
            Graph.store(context).loadState(local.solwatch.app.watch.AttentionBoard.STATE)?.let { local.solwatch.app.watch.AttentionParse.parse(it) }
        }
    }

    TopList(padding) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LogoImage(local.solwatch.app.service.Logos.COMPANY, 44.dp)
                Text("Sol Watch", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                LogoImage(local.solwatch.app.service.Logos.ALLIANCE, 44.dp)
            }
        }

        item {
            // one line: the full controls (Start/Stop, counts, network) live in Settings, Setup
            val line = when {
                !keySaved -> "No game key yet. Tap to add one."
                running -> "Watching" + (status?.let { ". Last check ${time(it.lastStepWallMs)}" } ?: ".")
                else -> "Stopped. Tap to start watching."
            }
            val bad = !keySaved || !running
            Card(modifier = Modifier.fillMaxWidth().clickable { onOpenSetup() }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(line, style = MaterialTheme.typography.titleMedium, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    offline?.let { Text(local.solwatch.app.watch.ConnectionText.line(it) { ms -> time(ms) }, color = MaterialTheme.colorScheme.error) }
                    status?.let { s ->
                        s.stoppedBecause?.let { Text("Held back: $it", color = MaterialTheme.colorScheme.error) }
                        s.storeError?.let { Text("Could not save: $it", color = MaterialTheme.colorScheme.error) }
                        s.loopError?.let { Text("Problem: $it", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }

        attention?.let { (at, lines) ->
            item(key = "attention") { AttentionCard(lines, at, running, offline) }
        }

        item { Text("Latest alerts (all of them are in the History tab)", style = MaterialTheme.typography.titleMedium) }
        if (history.isEmpty()) item { Text("None yet. Alerts you are sent also appear here, including Silent ones.") }
        items(history, key = { it.id }) { row ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ChatLogos(row.alert.title)
                    Column(Modifier.weight(1f)) {
                        Text(row.alert.title, style = MaterialTheme.typography.titleSmall)
                        Text(row.alert.text)
                        Text(TimeText.happened(row.alert.realMs, System.currentTimeMillis()), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

/** Problems that are still true now (crew, supplies, life support, incoming fleets). Empty: one quiet line. */
@Composable
private fun AttentionCard(lines: List<local.solwatch.app.watch.AttentionLine>, checkedAtMs: Long, running: Boolean, offline: local.solwatch.app.watch.ConnectionProblem? = null) {
    val checked = TimeText.smart(checkedAtMs)
    val tail = if (running) "Checked $checked." else "Last checked $checked. Watching is stopped, so this may be out of date."
    if (lines.isEmpty() && offline != null) {
        val why = if (offline.phone) "the phone is offline" else "the game is not answering"
        Text("Can't tell right now: $why. The last clear check was at $checked.", style = MaterialTheme.typography.bodySmall)
        return
    }
    if (lines.isEmpty()) {
        Text("All clear: nothing needs attention right now. $tail", style = MaterialTheme.typography.bodySmall)
        return
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Needs attention", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            lines.forEach { l ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(l.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                    Text(l.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
            Text(tail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}
