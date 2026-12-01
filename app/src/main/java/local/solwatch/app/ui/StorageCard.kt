package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.StorageUse
import java.io.File

/** What the app keeps on the phone, with two clean-up buttons that always ask first. */
@Composable
fun StorageCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var usage by remember { mutableStateOf<StorageUse.Usage?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) } // "history" or "reports"
    val historyDays by Graph.historyDaysState

    LaunchedEffect(refresh) {
        usage = withContext(Dispatchers.IO) {
            val db = context.getDatabasePath("solwatch.db")
            val (n, bytes) = StorageUse.reports(File(context.filesDir, "reports"))
            StorageUse.Usage(StorageUse.databaseBytes(db.parentFile, db.name), n, bytes, Graph.store(context).countAlerts())
        }
    }

    Section("Storage") {
        val u = usage
        if (u == null) Text("Reading ...") else {
            Text("Alert history and settings: ${StorageUse.size(u.databaseBytes)} (${u.alertCount} alerts, kept for $historyDays days).")
            Text("Saved reports: ${u.reportCount} files, ${StorageUse.size(u.reportBytes)} (the newest 30 are kept).")
            Text("Total: ${StorageUse.size(u.totalBytes)}.", style = MaterialTheme.typography.titleSmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { confirm = "reports" }, enabled = (u?.reportCount ?: 0) > 0) { Text("Delete reports") }
            OutlinedButton(onClick = { confirm = "history" }, enabled = (u?.alertCount ?: 0) > 0) { Text("Clear history") }
        }
        Text("The game key and your settings are never touched by these buttons.", style = MaterialTheme.typography.bodySmall)
    }

    confirm?.let { what ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (what == "history") "Clear the alert history?" else "Delete the saved reports?") },
            text = {
                Text(
                    if (what == "history") "Every recorded alert is removed from History. This cannot be undone. New alerts are recorded as usual."
                    else "The report files the app saved for reading afterwards are deleted. This cannot be undone. The Report button in Data still works.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val app = context.applicationContext
                    confirm = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                if (what == "history") Graph.store(app).pruneOlderThan(System.currentTimeMillis() + 1)
                                else StorageUse.deleteReports(File(app.filesDir, "reports"))
                            }
                        }
                        refresh++
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}
