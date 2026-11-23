package local.solwatch.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.solwatch.app.data.KeyFile
import local.solwatch.app.service.Graph
import local.solwatch.app.service.ReportCollector
import local.solwatch.app.service.WatchService
import local.solwatch.app.watch.AndroidNotifier
import local.solwatch.app.watch.NotifyLevel
import local.solwatch.app.watch.PlannedNotification
import local.solwatch.app.watch.StoredAlert
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun time(ms: Long) = TimeText.stamp(ms, seconds = true)

@Composable
fun MainScreen(padding: PaddingValues, onOpenSetup: () -> Unit = {}) {
    val context = LocalContext.current
    val keys = remember { KeyFile(context) }
    var keySaved by remember { mutableStateOf(keys.exists()) }
    var keyInput by remember { mutableStateOf("") }
    var keyMessage by remember { mutableStateOf<String?>(null) }
    val notifier = remember { AndroidNotifier(context) { Graph.toneChoice } }
    var canPost by remember { mutableStateOf(notifier.canPost()) }
    var history by remember { mutableStateOf<List<StoredAlert>>(emptyList()) }
    val running by Graph.running
    val status by Graph.status

    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canPost = notifier.canPost() }
    LaunchedEffect(status, running) {
        history = withContext(Dispatchers.IO) { Graph.store(context).recentAlerts(5) }
    }

    LazyColumn(
        modifier = Modifier.padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
                    status?.let { s ->
                        s.stoppedBecause?.let { Text("Held back: $it", color = MaterialTheme.colorScheme.error) }
                        s.storeError?.let { Text("Could not save: $it", color = MaterialTheme.colorScheme.error) }
                        s.loopError?.let { Text("Problem: $it", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }

        item { Text("Latest alerts (all of them are in the History tab)", style = MaterialTheme.typography.titleMedium) }
        if (history.isEmpty()) item { Text("None yet. Alerts you are sent also appear here, including Silent ones.") }
        items(history, key = { it.id }) { row ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ChatLogo(row.alert.title)
                    Column(Modifier.weight(1f)) {
                        Text(row.alert.title, style = MaterialTheme.typography.titleSmall)
                        Text(row.alert.text)
                        Text(time(row.alert.realMs), style = MaterialTheme.typography.bodySmall)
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
