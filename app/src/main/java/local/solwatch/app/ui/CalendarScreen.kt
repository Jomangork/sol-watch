package local.solwatch.app.ui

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

/**
 * The calendar: dated things coming up, with the Today timeline above them (the last 24 hours of alerts, the next 24 hours of dated things).
 * An entry whose time has passed is dropped from the book after a day (its alert stays in the history).
 */
@Composable
fun CalendarScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val book = remember { Graph.book(context) }
    val entries by Graph.calendar
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    var topic by rememberSaveable { mutableStateOf(CalendarTopics.ALL) }
    val askedTopic by Graph.calendarTopic
    androidx.compose.runtime.LaunchedEffect(askedTopic) { askedTopic?.let { topic = it; Graph.calendarTopic.value = null } } // a widget tap can ask for a topic
    var month by rememberSaveable { mutableStateOf(false) }
    var addOwn by rememberSaveable { mutableStateOf(false) }
    var ownVersion by remember { mutableStateOf(0) }
    var monthOffset by rememberSaveable { mutableStateOf(0) }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) } // a day start; null = today
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }

    // Today timeline: past 24 h of alerts from the history, next 24 h of dated things from the calendar
    val status by Graph.status // a new turn may have brought a new alert
    var history by remember { mutableStateOf<List<StoredAlert>>(emptyList()) }
    var todayShow by rememberSaveable { mutableStateOf("All") } // All, Past or Ahead
    var withChat by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(status) {
        withContext(Dispatchers.IO) { history = Graph.store(context).recentAlerts(500) }
    }
    val forecasts by Graph.forecasts
    val today = remember(now / 60_000, history, entries, withChat, forecasts) { Timeline.build(now, history, entries, includeChat = withChat, forecasts = forecasts) }

    // Opens at the "Now" line, not at the oldest alert of the last 24 hours (once per visit, only in the "All" view)
    val listState = rememberLazyListState()
    var openedAtNow by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(history.size, todayShow) {
        // wait until the history has loaded: the calendar entries are there at once, the past alerts a moment later
        if (!openedAtNow && todayShow == "All" && history.isNotEmpty() && today.isNotEmpty()) {
            val pastRows = today.count { it.past }
            // items before the past rows: title, [next big card], List/Month switch, topic filter, Today header
            val before = 4 + (if (CalendarTopics.nextMajor(entries, now) != null) 1 else 0)
            if (pastRows > 0) listState.scrollToItem((before + pastRows - 2).coerceAtLeast(0))
            openedAtNow = true
        }
    }

    val open = openKey?.let { k -> entries.firstOrNull { CalendarBook.keyOf(it) == k } }
    if (open != null) {
        BackHandler { openKey = null }
        CalendarDetail(padding, open, now) { openKey = null }
        return
    }

    val ahead = entries.filter { it.atMs >= now && CalendarTopics.matches(it, topic) }
    // The Today timeline already lists the next 24 hours of dated things (and its rows open their card), so "Coming up" starts after that
    val todayCovers = !month && topic == CalendarTopics.ALL && todayShow != "Past"
    val later = if (todayCovers) ahead.filter { it.atMs > now + Timeline.WINDOW_MS } else ahead
    val next = remember(entries, now / 60_000) { CalendarTopics.nextMajor(entries, now) }

    if (addOwn) AddOwnDateDialog(entries, now) { added -> addOwn = false; if (added) ownVersion++ }

    TopList(padding, listState) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Calendar", style = MaterialTheme.typography.headlineMedium)
                OutlinedButton(onClick = { addOwn = true }) { Text("Add my date") }
            }
        }
        if (next != null) item(key = "next_big") { NextBigCard(next, now) { openKey = CalendarBook.keyOf(next) } }
        item(key = "view_switch") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !month, onClick = { month = false }, label = { Text("List") })
                FilterChip(selected = month, onClick = { month = true }, label = { Text("Month") })
            }
        }
        item(key = "topic_filter") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Show", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(CalendarTopics.ALL) + CalendarTopics.topics).forEach { t ->
                        FilterChip(selected = topic == t, onClick = { topic = t }, label = { Text(t) })
                    }
                }
                if (!month && topic != CalendarTopics.ALL) Text("Only $topic dated things, in time order. Choose All to see the last 24 hours of alerts as well.", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (month) {
            monthSection(
                entries.filter { CalendarTopics.matches(it, topic) }, now, monthOffset, { monthOffset = it },
                picked ?: MonthGrid.dayStart(now), { picked = it }, { openKey = CalendarBook.keyOf(it) },
            )
        } else {
        if (topic == CalendarTopics.ALL) {
        item(key = "today_header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Today", style = MaterialTheme.typography.titleMedium)
                Text("The last 24 hours of alerts and the next 24 hours of dated things.", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "Past", "Ahead").forEach { opt ->
                        FilterChip(selected = todayShow == opt, onClick = { todayShow = opt }, label = { Text(opt) })
                    }
                }
                // Chat is an extra on top of the three views above, so it is a separate switch, not a fourth choice
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Switch(checked = withChat, onCheckedChange = { withChat = it })
                    Text(if (withChat) "Chat alerts are included" else "Include chat alerts", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val shown = today.filter { todayShow == "All" || (todayShow == "Past") == it.past }
        if (shown.isEmpty()) {
            item(key = "today_empty") { Text("Nothing in this window yet.") }
        }
        shown.forEachIndexed { i, row ->
            if (todayShow == "All" && !row.past && (i == 0 || shown[i - 1].past)) {
                item(key = "today_now") { Text("Now", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
            }
            item(key = "today_${row.source}_${row.atMs}_${i}") { TodayRow(row, now, row.key?.let { k -> { openKey = k } }) }
        }
        }
        if (entries.isEmpty()) {
            item { Text("Nothing yet. Start watching, and dated events fill in here.") }
        } else if (ahead.isEmpty()) {
            item { Text("Nothing under $topic.") }
        }
        if (later.isNotEmpty()) {
            item { Text(if (todayCovers) "Coming up later" else "Coming up", style = MaterialTheme.typography.titleMedium) }
            val rows = CalendarTopics.rows(later)
            items(rows, key = { r -> "row_" + r.joinToString("|") { CalendarBook.keyOf(it) } }) { row ->
                if (row.size == 1) Entry(row[0], now, false, { openKey = CalendarBook.keyOf(row[0]) }) {}
                else BuildsRow(row, now) { openKey = CalendarBook.keyOf(it) }
            }
        }
        }
        item(key = "glance_d7") { GlanceD7Card(entries, now, status) }
        item(key = "own_dates") { OwnDatesCard(entries, now, ownVersion) { addOwn = true } }
    }
}

@Composable
internal fun Entry(e: CalendarEntry, now: Long, isPast: Boolean, onOpen: () -> Unit, onDismiss: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(e.title, style = MaterialTheme.typography.titleSmall)
            Text(
                TimeText.whenLine(e.atMs, now),
                color = if (isPast) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            if (e.sub.isNotEmpty()) Text(e.sub)
            if (isPast) OutlinedButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

/** Several constructions finishing on one day: one card that opens to list them. */
@Composable
private fun BuildsRow(builds: List<CalendarEntry>, now: Long, onOpen: (CalendarEntry) -> Unit) {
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
        if (open) builds.forEach { Entry(it, now, false, { onOpen(it) }) {} }
    }
}

/** The nearest big change (a game rule date), with a countdown, at the top. */
@Composable
private fun NextBigCard(e: CalendarEntry, now: Long, onOpen: () -> Unit) {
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
private fun CalendarDetail(padding: PaddingValues, e: CalendarEntry, now: Long, onBack: () -> Unit) {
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
        item { TextButton(onClick = onBack) { Text("Back to Calendar") } }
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

@Composable
private fun TodayRow(row: TimelineItem, now: Long, onOpen: (() -> Unit)? = null) {
    Card(modifier = if (onOpen != null) Modifier.fillMaxWidth().clickable(onClick = onOpen) else Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.title, style = MaterialTheme.typography.titleSmall)
            Text(
                TimeText.whenLine(row.atMs, now) + "  ·  " + row.topic,
                color = if (row.past) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelMedium,
            )
            if (row.detail.isNotBlank()) Text(row.detail, style = MaterialTheme.typography.bodySmall, maxLines = 3)
        }
    }
}
