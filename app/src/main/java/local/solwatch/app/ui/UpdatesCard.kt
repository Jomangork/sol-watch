package local.solwatch.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.service.UpdateRefresh
import local.solwatch.app.service.WhatsNewNotes
import local.solwatch.app.watch.UpdateCheck

/** Settings, Data, App updates: whether a newer version of this app has been published, and a link to its download page. */
@Composable
fun UpdatesCard() {
    val context = LocalContext.current
    remember { Graph.store(context) } // loads the saved settings
    val on by Graph.updatesOnState
    val info by Graph.updateInfoState
    val busy by Graph.updateBusy
    val message by Graph.updateMessage
    if (local.solwatch.app.BuildConfig.DEV) {
        // the dev build is private: new dev builds arrive as files from the developer, and the public release page does not apply to it
        var showDevNotes by remember { mutableStateOf(false) }
        if (showDevNotes) WhatsNewDialog(WhatsNewNotes.current(context)) { showDevNotes = false }
        Section("App updates") {
            Text("Installed: Sol Watch ${UpdateRefresh.currentVersion(context)}")
            Text("This is the dev build. It never looks for public updates: new dev builds come as files from the developer.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { showDevNotes = true }) { Text("What's new") }
        }
        return
    }
    Section("App updates") {
        Text("Installed: Sol Watch ${UpdateRefresh.currentVersion(context)}")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Look for a newer version by itself", modifier = Modifier.weight(1f))
            Switch(checked = on, onCheckedChange = { Graph.setUpdatesOn(context, it) })
        }
        Text(
            "Twice a day on Wi-Fi, once a day on mobile data, while watching. It reads GitHub's public release page for this app: no key, no account, nothing about you is sent. " +
                "Nothing is downloaded or installed by itself.",
            style = MaterialTheme.typography.bodySmall,
        )
        var showNotes by remember { mutableStateOf(false) }
        if (showNotes) WhatsNewDialog(WhatsNewNotes.current(context)) { showNotes = false }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !busy, onClick = { UpdateRefresh.runNow(context) }) { Text(if (busy) "Checking..." else "Check now") }
            OutlinedButton(onClick = { showNotes = true }) { Text("What's new") }
        }
        if (message.isNotEmpty()) Text(message)
        if (info.tag.isNotEmpty()) {
            Text("New: ${info.tag}", style = MaterialTheme.typography.titleSmall)
            if (info.notes.isNotBlank()) Text(info.notes.take(600), style = MaterialTheme.typography.bodySmall)
            if (UpdateCheck.safeUrl(info.url)) {
                Button(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) {
                    Text("Open the download page")
                }
            }
        }
    }
}
