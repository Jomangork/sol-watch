package local.solwatch.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.EmblemDesk
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Backup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Save your settings to a file you choose, and restore them from one. The game key is never saved. */
@Composable
fun BackupCard() {
    val context = LocalContext.current
    val emblems = remember { EmblemDesk.art(context) != null } // only versions with the Emblem builder mention them
    var message by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            message = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(Graph.backupText(context).toByteArray(Charsets.UTF_8)) }
                "Saved. Keep the file somewhere safe: it holds your settings, notification levels${if (emblems) ", logos and saved emblems" else " and logos"}, not your game key."
            }.getOrElse { "Could not save the file: ${it.message}" }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pending = null
            message = runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                if (text.length > 4_000_000) "That file is too big to be a Sol Watch backup."
                else {
                    val (parsed, problem) = Backup.parse(text)
                    if (parsed == null) problem?.message
                    else {
                        pending = text
                        "Found a backup" + (if (parsed.savedMs > 0) " from ${TimeText.stamp(parsed.savedMs)}" else "") + ". Restoring replaces your current settings." +
                            if (emblems && parsed.emblems != null) " Its emblems are added; the ones on this phone stay." else ""
                    }
                }
            }.getOrElse { "Could not read the file: ${it.message}" }
        }
    }

    Section("Backup") {
        Text("Save your settings, notification levels${if (emblems) ", logos and saved emblems" else " and logos"} to a file, and put them back later, for example on a new phone. Your game key, alert history and calendar are not included, and restoring never starts the watcher.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                pending = null
                save.launch("sol-watch-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date()) + ".json")
            }) { Text("Save a backup") }
            OutlinedButton(onClick = { pick.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("Restore from a file") }
        }
        pending?.let { text ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { message = Graph.restoreBackup(context, text); pending = null }) { Text("Replace my settings") }
                OutlinedButton(onClick = { pending = null; message = "Nothing was changed." }) { Text("Cancel") }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
