package local.solwatch.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.CalendarBook
import local.solwatch.app.watch.CalendarEntry
import local.solwatch.app.watch.CalendarTopics
import local.solwatch.app.watch.Forecast
import local.solwatch.app.watch.HomeText
import local.solwatch.app.watch.MonthGrid
import local.solwatch.app.watch.Priority
import local.solwatch.app.watch.StoredAlert
import local.solwatch.app.watch.TimelineTopics
import local.solwatch.app.watch.TimelineView

private const val EARLIER_LIMIT = 200

/** One line of Coming up: a dated thing (or same-day builds) or a forecast, sorted by time. */
private sealed class Ahead(val atMs: Long) {
    class Dated(val row: List<CalendarEntry>) : Ahead(row.minOf { it.atMs })
    class Predicted(val f: Forecast) : Ahead(f.atMs)
}

/**
 * The Timeline tab (Timeline plan, Option A): a pinned header with the Coming up / Earlier / Month switch, a search box
 * and one chip row, over a list. Coming up = dated things and forecasts, soonest first; Earlier = recorded alerts, newest
 * first; Month = the month grid. Saved state (calendar, reminders, own dates) is read and written exactly as the Calendar did.
 */
@Composable
fun TimelineScreen(padding: PaddingValues, backTo: String? = null, onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val entries by Graph.calendar
    val forecasts by Graph.forecasts
    val status by Graph.status // a new turn may have brought a new alert
    var view by rememberSaveable { mutableStateOf(TimelineView.NEXT) }
    var chip by rememberSaveable { mutableStateOf(TimelineTopics.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var farOpen by rememberSaveable { mutableStateOf(false) }
    var moreFcOpen by rememberSaveable { mutableStateOf(false) }
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    var addOwn by rememberSaveable { mutableStateOf(false) }
    var ownVersion by remember { mutableStateOf(0) }
    var monthOffset by rememberSaveable { mutableStateOf(0) }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { now = System.currentTimeMillis(); delay(30_000) }
    }

    // A route (widget, Home card, link) sets the view and chip and always clears the search, so what it points at is never hidden.
    val asked by Graph.timelineOpen
    val chipScroll = rememberScrollState()
    LaunchedEffect(asked) {
        asked?.let { o -> view = o.view; chip = TimelineTopics.fromOld(o.chip); query = o.search; searchOpen = false; openKey = null; Graph.timelineOpen.value = null; chipScroll.scrollTo(0) }
    }

    var alerts by remember { mutableStateOf<List<StoredAlert>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    LaunchedEffect(view, chip, query, status) {
        if (view == TimelineView.PAST) withContext(Dispatchers.IO) {
            val store = Graph.store(context)
            alerts = store.search(TimelineTopics.alertFilter(chip, query), EARLIER_LIMIT)
            total = store.countAlerts()
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(view, chip) { listState.scrollToItem(0) }

    val open = openKey?.let { k -> entries.firstOrNull { CalendarBook.keyOf(it) == k } }
    if (open != null) {
        BackHandler { openKey = null }
        CalendarDetail(padding, open, now) { openKey = null }
        return
    }
    if (addOwn) AddOwnDateDialog(entries, now) { added -> addOwn = false; if (added) ownVersion++ }

    Column(Modifier.padding(padding)) {
        // Pinned header: stays put while the list scrolls
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (backTo != null) androidx.compose.material3.TextButton(onClick = onBack) { Text("Back to $backTo") }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Alerts", style = MaterialTheme.typography.headlineSmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    // the search box opens from this button (it stays open while a search is typed); closing it clears the search
                    if (view != TimelineView.MONTH) androidx.compose.material3.TextButton(onClick = {
                        if (searchOpen || query.isNotBlank()) { searchOpen = false; query = "" } else searchOpen = true
                    }) { Text(if (searchOpen || query.isNotBlank()) "Close search" else "Search") }
                    if (view != TimelineView.PAST) OutlinedButton(onClick = { addOwn = true }) { Text("Add my date") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(TimelineView.NEXT to "Coming up", TimelineView.PAST to "Earlier", TimelineView.MONTH to "Month").forEach { (v, label) ->
                    FilterChip(selected = view == v, onClick = { view = v }, label = { Text(label, style = MaterialTheme.typography.bodyMedium) })
                }
            }
            if (view != TimelineView.MONTH && (searchOpen || query.isNotBlank())) OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(if (view == TimelineView.PAST) "Search alerts" else "Search dated things") },
            )
            Row(Modifier.horizontalScroll(chipScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimelineTopics.chips.forEach { c ->
                    FilterChip(selected = chip == c, onClick = { chip = c }, label = { Text(c, style = MaterialTheme.typography.bodyMedium) })
                }
            }
        }
        TopList(PaddingValues(0.dp), listState) {
            when (view) {
                TimelineView.NEXT -> {
                    val emptyChip = TimelineTopics.alertsOnly(chip)
                    val next = CalendarTopics.nextMajor(entries, now)
                        ?.takeIf { TimelineTopics.entryMatches(it, chip) && TimelineTopics.entrySearch(it, query) }
                    if (next != null && !emptyChip) item(key = "next_big") { NextBigCard(next, now) { openKey = CalendarBook.keyOf(next) } }
                    // the big change in the card above is not listed again below it
                    val shownNext = if (next != null && !emptyChip) CalendarBook.keyOf(next) else null
                    val datedAll = entries.filter { it.atMs >= now && CalendarBook.keyOf(it) != shownNext && TimelineTopics.entryMatches(it, chip) && TimelineTopics.entrySearch(it, query) }
                    // more than a year away: folded into one closed row at the bottom
                    val (far, dated) = datedAll.partition { HomeText.isFar(it.atMs, now) }
                    // forecasts: the next 24 hours as rows, the rest of the week behind one closed row, later ones left out
                    val (predicted, laterFc) = HomeText.forecastSplit(
                        forecasts.filter { TimelineTopics.forecastMatches(it, chip) && TimelineTopics.forecastSearch(it, query) }, { it.atMs }, now,
                    )
                    val rows = (CalendarTopics.rows(dated).map { Ahead.Dated(it) } + predicted.map { Ahead.Predicted(it) }).sortedBy { it.atMs }
                    when {
                        emptyChip -> item(key = "empty") { EmptyLine("No dated things under $chip. Try Earlier.") }
                        entries.isEmpty() && forecasts.isEmpty() -> item(key = "empty") { EmptyLine("Nothing yet. Start watching, and dated events fill in here.") }
                        rows.isEmpty() && far.isEmpty() && laterFc.isEmpty() && query.isNotBlank() -> item(key = "empty") { EmptyLine("Nothing coming up matches \"${query.trim()}\".") }
                        rows.isEmpty() && far.isEmpty() && laterFc.isEmpty() -> item(key = "empty") { EmptyLine("Nothing under $chip.") }
                    }
                    items(rows, key = { r ->
                        when (r) {
                            is Ahead.Dated -> "row_" + r.row.joinToString("|") { CalendarBook.keyOf(it) }
                            is Ahead.Predicted -> "fc_${r.f.atMs}_${r.f.title}"
                        }
                    }) { r ->
                        when (r) {
                            is Ahead.Dated -> if (r.row.size == 1) Entry(r.row[0], now, false) { openKey = CalendarBook.keyOf(r.row[0]) }
                                else BuildsRow(r.row, now) { openKey = CalendarBook.keyOf(it) }
                            is Ahead.Predicted -> ForecastRow(r.f, now)
                        }
                    }
                    if (laterFc.isNotEmpty()) {
                        item(key = "more_fc") { FoldRow("${laterFc.size} more ${if (laterFc.size == 1) "forecast" else "forecasts"} this week", "Storage and stock estimates at today's rates, 1 to 7 days out.", moreFcOpen) { moreFcOpen = !moreFcOpen } }
                        if (moreFcOpen) items(laterFc, key = { "fc_more_${it.atMs}_${it.title}" }) { ForecastRow(it, now) }
                    }
                    if (far.isNotEmpty()) {
                        item(key = "far") { FoldRow("Later than a year (${far.size})", "Dated things more than a year away.", farOpen) { farOpen = !farOpen } }
                        if (farOpen) items(far.sortedBy { it.atMs }, key = { "far_" + CalendarBook.keyOf(it) }) { e -> Entry(e, now, false) { openKey = CalendarBook.keyOf(e) } }
                    }
                    item(key = "own_dates") { OwnDatesCard(entries, now, ownVersion) { addOwn = true } }
                }
                TimelineView.PAST -> {
                    if (chip == TimelineTopics.ALLIANCE_CHAT) item(key = "alliance_head") { AllianceHead() }
                    item(key = "count") {
                        Text(
                            if (total == 0) "No alerts recorded yet. Every alert is kept here, including Silent and None ones."
                            else "Showing ${alerts.size} of $total (newest first, up to $EARLIER_LIMIT). Kept for ${Graph.historyDaysState.value} days.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    items(alerts, key = { it.id }) { row -> AlertRow(row, now, showKind = query.isNotBlank()) }
                }
                TimelineView.MONTH -> {
                    if (TimelineTopics.alertsOnly(chip)) item(key = "empty") { EmptyLine("No dated things under $chip. Try Earlier.") }
                    monthSection(
                        entries.filter { TimelineTopics.entryMatches(it, chip) }, now, monthOffset, { monthOffset = it },
                        picked ?: MonthGrid.dayStart(now), { picked = it }, { openKey = CalendarBook.keyOf(it) },
                    )
                }
            }
        }
    }
}

/** A closed row that opens a folded group (far-off dates, later forecasts). */
@Composable
private fun FoldRow(title: String, sub: String, open: Boolean, onToggle: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onToggle)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (open) "▴" else "▾", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun EmptyLine(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

/** A forecast (storage full, stock runs out): not a promise, so it says "about" and opens nothing. */
@Composable
private fun ForecastRow(f: Forecast, now: Long) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(f.title, style = MaterialTheme.typography.titleSmall)
            Text("About " + TimeText.whenLine(f.atMs, now) + "  ·  forecast", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            if (f.detail.isNotBlank()) Text(f.detail, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** One recorded alert in Earlier: title, at most 2 lines of text (tap opens the full text), time and chip. Urgent ones get a red bar. */
@Composable
private fun AlertRow(row: StoredAlert, now: Long, showKind: Boolean) {
    val a = row.alert
    // d36: a tap opens the alert's full text (title and whole body) in a dialog, so nothing is cut off
    Card(Modifier.fillMaxWidth().clickable { Graph.alertView.value = listOf(a.key) }) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            if (a.priority == Priority.URGENT) Box(Modifier.width(4.dp).fillMaxHeight().background(MaterialTheme.colorScheme.error))
            Row(Modifier.padding(12.dp).heightIn(min = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AlertBadge(a)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(a.title, style = MaterialTheme.typography.titleSmall)
                    if (a.text.isNotBlank()) Text(
                        a.text, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    // the technical alert name only while searching (search matches it)
                    Text(
                        listOfNotNull(TimeText.smart(a.realMs, now), TimelineTopics.ofAlertTopic(a.topic).takeIf { it != TimelineTopics.ALL } ?: a.topic, a.kind.takeIf { showKind })
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AllianceHead() {
    val name by Graph.allianceName
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        LogoImage(local.solwatch.app.service.Logos.ALLIANCE, 56.dp)
        Column {
            Text(name ?: "Your alliance", style = MaterialTheme.typography.titleLarge)
            Text(
                "Alliance chat, seen only by your alliance's members." + if (name == null) " The name shows after the next logo update." else "",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
