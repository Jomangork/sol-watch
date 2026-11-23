package local.solwatch.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.HistoryFilter
import local.solwatch.app.watch.StoredAlert
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The topics an alert can belong to, in the order the chips show them. */
val HISTORY_TOPICS = listOf("Research", "Fleets", "Industry", "Power", "Hazards", "Contracts", "Politics", "My alerts", "Company", "Combat", "Chat", "Craft", "Calendar", "Server")

/**
 * Every alert the app has recorded (kept for the chosen number of days), including Silent and None ones.
 * Filter by topic or Urgent, and search the title, text and kind.
 */
@Composable
fun HistoryScreen(padding: PaddingValues) {
    val context = LocalContext.current
    var selected by rememberSaveable { mutableStateOf("All") } // All, Urgent or a topic
    var query by rememberSaveable { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<StoredAlert>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    val status by Graph.status // a new turn may have brought a new alert

    LaunchedEffect(selected, query, status) {
        val filter = HistoryFilter(
            topic = HISTORY_TOPICS.firstOrNull { it == selected },
            urgentOnly = selected == "Urgent",
            query = query,
        )
        withContext(Dispatchers.IO) {
            val store = Graph.store(context)
            rows = store.search(filter, LIMIT)
            total = store.countAlerts()
        }
    }

    LazyColumn(
        modifier = Modifier.padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("History", style = MaterialTheme.typography.headlineMedium) }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("All", "Urgent") + HISTORY_TOPICS).forEach { name ->
                    FilterChip(selected = selected == name, onClick = { selected = name }, label = { Text(name) })
                }
            }
        }
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, label = { Text("Search alerts") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Text(
                if (total == 0) "No alerts recorded yet. Every alert is kept here, including Silent and None ones."
                else "Showing ${rows.size} of $total (newest first, up to $LIMIT). Kept for ${Graph.historyDaysState.value} days.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        items(rows, key = { it.id }) { row ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ChatLogo(row.alert.title)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(row.alert.title, style = MaterialTheme.typography.titleSmall)
                        Text(row.alert.text)
                        Text(
                            "${TimeText.stamp(row.alert.realMs)} · ${row.alert.topic} · ${row.alert.kind}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

private const val LIMIT = 200
