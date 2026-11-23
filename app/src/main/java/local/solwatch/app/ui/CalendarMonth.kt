package local.solwatch.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import local.solwatch.app.watch.CalendarBook
import local.solwatch.app.watch.CalendarEntry
import local.solwatch.app.watch.MonthGrid
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** The month view: a grid with a dot on days that have something, and the picked day's entries below it. */
internal fun LazyListScope.monthSection(
    entries: List<CalendarEntry>,
    now: Long,
    offset: Int,
    onOffset: (Int) -> Unit,
    picked: Long,
    onPicked: (Long) -> Unit,
    onOpen: (CalendarEntry) -> Unit,
) {
    val first = MonthGrid.monthStart(now, offset)
    val monthName = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(first.time)
    val cells = MonthGrid.cells(now, offset)
    val byDay = MonthGrid.byDay(entries)
    val today = MonthGrid.dayStart(now)
    val firstDow = first.firstDayOfWeek
    val weekdays = (0 until 7).map { i ->
        val c = Calendar.getInstance().apply { set(Calendar.DAY_OF_WEEK, (firstDow + i - 1) % 7 + 1) }
        SimpleDateFormat("EEEEE", Locale.getDefault()).format(c.time)
    }
    item(key = "month_grid") {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onOffset(offset - 1) }) { Text("<") }
                    Text(monthName, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { onOffset(offset + 1) }) { Text(">") }
                }
                Row { weekdays.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall) } }
                cells.chunked(7).forEach { week ->
                    Row {
                        for (i in 0 until 7) {
                            val start = week.getOrNull(i)
                            Box(Modifier.weight(1f).aspectRatio(1f), contentAlignment = Alignment.Center) {
                                if (start != null) DayCell(start, byDay[start].orEmpty(), start == today, start == picked) { onPicked(start) }
                            }
                        }
                    }
                }
                Text("A dot marks a day with something dated. A ring marks a big change.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val dayEntries = byDay[picked].orEmpty()
    item(key = "month_day_header") {
        val days = Math.round((picked - today) / 86_400_000.0)
        Text(
            SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(java.util.Date(picked)) + when {
                days == 0L -> " (today)"
                days == 1L -> " (tomorrow)"
                days > 1 -> " (in $days days)"
                else -> ""
            },
            style = MaterialTheme.typography.titleMedium,
        )
    }
    if (dayEntries.isEmpty()) item(key = "month_day_empty") { Text("Nothing on this day.") }
    items(dayEntries, key = { "day_" + CalendarBook.keyOf(it) }) { Entry(it, now, it.atMs < now, { onOpen(it) }) {} }
}

@androidx.compose.runtime.Composable
private fun DayCell(start: Long, entries: List<CalendarEntry>, today: Boolean, picked: Boolean, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val major = entries.any { it.major }
    Column(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(if (today) primary else if (picked) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                .then(if (major && !today) Modifier.border(2.dp, primary, RoundedCornerShape(16.dp)) else Modifier)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                Calendar.getInstance().apply { timeInMillis = start }.get(Calendar.DAY_OF_MONTH).toString(),
                color = if (today) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (today || major) FontWeight.Bold else FontWeight.Normal,
            )
        }
        Text(if (entries.isEmpty()) " " else "•".repeat(minOf(3, entries.size)), color = primary, style = MaterialTheme.typography.labelSmall)
    }
}
