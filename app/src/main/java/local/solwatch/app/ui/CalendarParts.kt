package local.solwatch.app.ui

// The parts of the old Calendar screen the Timeline reuses (the screen itself went in d21).

import androidx.compose.foundation.clickable
import local.solwatch.app.watch.CalendarTopics
import local.solwatch.app.watch.MonthGrid
import local.solwatch.app.watch.ReminderBook
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.solwatch.app.watch.StoredAlert
import local.solwatch.app.watch.Timeline
import local.solwatch.app.watch.TimelineItem
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.CalendarBook
import local.solwatch.app.watch.CalendarEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
/** One dated thing: title, when (red once it has passed), and the line under it. Tap opens its detail. */
internal fun Entry(e: CalendarEntry, now: Long, isPast: Boolean, onOpen: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(e.title, style = MaterialTheme.typography.titleSmall)
            Text(
                TimeText.whenLine(e.atMs, now),
                color = if (isPast) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            if (e.sub.isNotEmpty()) Text(e.sub)
        }
    }
}

/** Several constructions finishing on one day: one card that opens to list them. */
@Composable
internal fun BuildsRow(builds: List<CalendarEntry>, now: Long, onOpen: (CalendarEntry) -> Unit) {
    var open by rememberSaveable(CalendarBook.keyOf(builds.first())) { mutableStateOf(false) }
    val places = builds.map { it.sub }.filter { it.isNotBlank() }.distinct()
    val first = builds.minOf { it.atMs }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(modifier = Modifier.fillMaxWidth().clickable { open = !open }) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${builds.size} constructions finish", style = MaterialTheme.typography.titleSmall)
                Text(TimeText.whenLine(first, now), color = MaterialTheme.colorScheme.primary)
                val where = if (places.size <= 2) places.joinToString(", ") else "${places.take(2).joinToString(", ")} and ${places.size - 2} more"
                Text(listOf(where, if (open) "tap to close" else "tap to list").filter { it.isNotBlank() }.joinToString("  ·  "))
            }
        }
        if (open) builds.forEach { Entry(it, now, false) { onOpen(it) } }
    }
}

/** The nearest big change (a game rule date), with a countdown, at the top. */
@Composable
internal fun NextBigCard(e: CalendarEntry, now: Long, onOpen: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Next big change", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(e.title, style = MaterialTheme.typography.titleMedium)
            Text(TimeText.whenLine(e.atMs, now), color = MaterialTheme.colorScheme.primary)
            if (e.sub.isNotEmpty()) Text(e.sub, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** One entry in full: countdown, exact time, what it means, where it comes from, and a way to put it in the phone's calendar app. */
@Composable
internal fun CalendarDetail(padding: PaddingValues, e: CalendarEntry, now: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    var noCalendarApp by remember { mutableStateOf(false) }
    val reminders = remember { Graph.reminders(context) }
    val entryKey = CalendarBook.keyOf(e)
    var remind by remember(entryKey) { mutableStateOf(reminders.minutesFor(entryKey)) }
    LazyColumn(
        modifier = Modifier.padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { TextButton(onClick = onBack) { Text("Back") } }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(CalendarTopics.of(e) + if (e.major) "  ·  Major" else "", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(e.title, style = MaterialTheme.typography.headlineSmall)
                if (e.sub.isNotEmpty()) Text(e.sub)
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        TimeText.lead(e.atMs, now),
                        style = MaterialTheme.typography.headlineMedium,
                        color = if (e.atMs < now) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    Text(if (TimeText.lead(e.atMs, now).startsWith("in ") || TimeText.lead(e.atMs, now).endsWith(" ago")) TimeText.stamp(e.atMs) else TimeText.away(e.atMs - now))
                }
            }
        }
        if (e.about.isNotEmpty()) item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("What it means", style = MaterialTheme.typography.labelLarge)
                    Text(e.about)
                }
            }
        }
        if (e.atMs > now) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Remind me", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReminderBook.CHOICES.filter { it == 0 || e.atMs - now > it * 60_000L }.forEach { m ->
                        FilterChip(selected = remind == m, onClick = { remind = m; reminders.set(entryKey, m) }, label = { Text(ReminderBook.label(m)) })
                    }
                }
                Text("A notification while Sol Watch is watching. Set its loudness in Settings, Notify, Calendar reminder.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { noCalendarApp = !addToPhoneCalendar(context, e) }, modifier = Modifier.fillMaxWidth()) { Text("Add to phone calendar") }
                if (noCalendarApp) Text("No calendar app on this phone takes new events.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (e.source.isNotEmpty()) item { Text("Source: ${e.source}. No extra reads.", style = MaterialTheme.typography.bodySmall) }
    }
}

/** Hands the entry to the phone's calendar app (the user saves it there). False when no app can take it. */
private fun addToPhoneCalendar(context: android.content.Context, e: CalendarEntry): Boolean {
    val intent = android.content.Intent(android.content.Intent.ACTION_INSERT)
        .setData(android.provider.CalendarContract.Events.CONTENT_URI)
        .putExtra(android.provider.CalendarContract.Events.TITLE, e.title)
        .putExtra(android.provider.CalendarContract.Events.DESCRIPTION, listOf(e.sub, e.about).filter { it.isNotBlank() }.joinToString("\n\n"))
        .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.atMs)
        .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, e.atMs + 30 * 60_000L)
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(intent) }.isSuccess
}
