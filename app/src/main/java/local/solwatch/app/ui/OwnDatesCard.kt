package local.solwatch.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.CalendarEntry
import local.solwatch.app.watch.GameDate
import local.solwatch.app.watch.TimeSpan

/** The game day now, worked out from the calendar entries (one game day is one real hour); null while the calendar is empty. */
fun ownNowDay(entries: List<CalendarEntry>, nowMs: Long): Double? =
    entries.firstOrNull { !it.id.startsWith("own:") }?.let { it.day + (nowMs - it.atMs) / 3_600_000.0 }

/** The pop-up for a new own date. A dialog sits above the keyboard, so what is typed stays in view. */
@Composable
fun AddOwnDateDialog(entries: List<CalendarEntry>, nowMs: Long, onClose: (added: Boolean) -> Unit) {
    val context = LocalContext.current
    val book = remember { Graph.ownDates(context) }
    var label by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val nowDay = ownNowDay(entries, nowMs)
    AlertDialog(
        onDismissRequest = { onClose(false) },
        title = { Text("Add my own date") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Type what it is and the game date it ends, like 2034-04-09 (or 2034-04-09 18:30 for a game time of day). One game day is one real hour. " +
                        "It shows on the Timeline and sends one alert when the time comes.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(label, { label = it }, label = { Text("What") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(date, { date = it; error = null }, label = { Text("Game date") }, singleLine = true, modifier = Modifier.fillMaxWidth(), isError = error != null)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val day = GameDate.parse(date)
                if (day == null) error = "Not a date. Use 2034-04-09 or 2034-04-09 18:30."
                else if (nowDay != null && day <= nowDay) error = "That time has already passed."
                else {
                    book.add(label, day, nowDay ?: Double.NEGATIVE_INFINITY)
                    onClose(true)
                }
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = { onClose(false) }) { Text("Cancel") } },
    )
}

/** The list of own dates (the adding is in [AddOwnDateDialog], opened from the button by the Timeline title). [version] changes after an add. */
@Composable
fun OwnDatesCard(entries: List<CalendarEntry>, nowMs: Long, version: Int, onAdd: () -> Unit) {
    val context = LocalContext.current
    val book = remember { Graph.ownDates(context) }
    var removed by remember { mutableStateOf(0) }
    val nowDay = ownNowDay(entries, nowMs)
    val items = remember(version, removed) { book.all() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("My own dates", style = MaterialTheme.typography.titleMedium)
            if (items.isEmpty()) Text("For timers the game shows but the API does not carry, such as a lockout.", style = MaterialTheme.typography.bodySmall)
            items.forEach { o ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(o.label, style = MaterialTheme.typography.bodyMedium)
                        val left = nowDay?.let { (o.day - it) * 3_600_000.0 }
                        Text(
                            "Game date ${GameDate.format(o.day)}" + if (left != null && left > 0) ", in about ${TimeSpan.words(left.toLong())}" else if (o.fired) ", done" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { book.remove(o.id); removed++ }) { Text("Remove") }
                }
            }
            Button(onClick = onAdd) { Text("Add my own date") }
        }
    }
}
