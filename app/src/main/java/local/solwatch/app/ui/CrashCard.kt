package local.solwatch.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.CrashLog

/** Crash notes the app saved by itself. Nothing is sent anywhere; copy one to show it to someone. */
@Composable
fun CrashCard() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val count = remember(refresh) { CrashLog.count(context) }
    val latest = remember(refresh) { CrashLog.latest(context) }

    Section("Crash notes") {
        if (latest == null) {
            Text("No crashes recorded. If the app ever crashes it saves a short note here (time, versions, phone model and what went wrong). Nothing is sent anywhere.")
        } else {
            Text("$count crash note${if (count == 1) "" else "s"} saved. The newest:")
            Text(latest.second.lineSequence().take(40).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Sol Watch crash note", latest.second))
                    copied = true
                }) { Text(if (copied) "Copied" else "Copy") }
                OutlinedButton(onClick = { confirm = true }) { Text("Delete notes") }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete the crash notes?") },
        text = { Text("All saved crash notes are deleted. This cannot be undone.") },
        confirmButton = { TextButton(onClick = { confirm = false; CrashLog.deleteAll(context); copied = false; refresh++ }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
}
