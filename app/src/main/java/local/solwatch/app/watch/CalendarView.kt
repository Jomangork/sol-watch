package local.solwatch.app.watch

import java.util.Calendar
import java.util.TimeZone

/** What the Calendar screen needs on top of the entries: topics for the filter, the next big change, and same-day grouping. */
object CalendarTopics {
    const val ALL = "All"
    const val CONSTRUCTION = "Construction"

    /** The filter words, in the order of the chips. */
    val topics = listOf("World", "Research", "Fleets", CONSTRUCTION, "Hazards")

    fun of(e: CalendarEntry): String = when {
        e.id.startsWith("research") -> "Research"
        e.id.startsWith("ship") -> "Fleets"
        e.id.startsWith("build") -> CONSTRUCTION
        e.id.startsWith("repair") -> "Hazards"
        else -> "World"
    }

    fun matches(e: CalendarEntry, topic: String): Boolean = topic == ALL || of(e) == topic

    /** The nearest major entry that has not happened yet (a game rule change), or null. */
    fun nextMajor(entries: List<CalendarEntry>, nowMs: Long): CalendarEntry? =
        entries.filter { it.major && it.atMs >= nowMs }.minByOrNull { it.atMs }

    /**
     * Rows for the "coming up" list, soonest first. Two or more constructions finishing on the same (local) day
     * become one row; everything else is a row of one.
     */
    fun rows(entries: List<CalendarEntry>, zone: TimeZone = TimeZone.getDefault()): List<List<CalendarEntry>> {
        fun dayOf(ms: Long): Long = Calendar.getInstance(zone).apply {
            timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val sorted = entries.sortedBy { it.atMs }
        val buildsByDay = sorted.filter { of(it) == CONSTRUCTION }.groupBy { dayOf(it.atMs) }
        val out = ArrayList<List<CalendarEntry>>()
        val done = HashSet<Long>()
        for (e in sorted) {
            if (of(e) == CONSTRUCTION) {
                val day = dayOf(e.atMs)
                val same = buildsByDay[day].orEmpty()
                if (same.size >= 2) {
                    if (done.add(day)) out += same
                    continue
                }
            }
            out += listOf(e)
        }
        return out
    }
}

/** Month grid maths, kept apart from the screen so it can be tested. */
object MonthGrid {
    fun dayStart(ms: Long, zone: TimeZone = TimeZone.getDefault()): Long = Calendar.getInstance(zone).apply {
        timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** The first day of the month [offset] months from the one containing [nowMs]. */
    fun monthStart(nowMs: Long, offset: Int, zone: TimeZone = TimeZone.getDefault()): Calendar =
        Calendar.getInstance(zone).apply {
            timeInMillis = dayStart(nowMs, zone); set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, offset)
        }

    /** Cells of the grid in rows of 7: null before the 1st (to line up the weekday), then the start of each day. */
    fun cells(nowMs: Long, offset: Int, zone: TimeZone = TimeZone.getDefault(), firstDayOfWeek: Int = Calendar.getInstance(zone).firstDayOfWeek): List<Long?> {
        val first = monthStart(nowMs, offset, zone)
        val lead = (first.get(Calendar.DAY_OF_WEEK) - firstDayOfWeek + 7) % 7
        val days = (0 until first.getActualMaximum(Calendar.DAY_OF_MONTH)).map { d ->
            (first.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, d) }.timeInMillis
        }
        return List(lead) { null } + days
    }

    /** Entries by the start of their (local) day. */
    fun byDay(entries: List<CalendarEntry>, zone: TimeZone = TimeZone.getDefault()): Map<Long, List<CalendarEntry>> =
        entries.groupBy { dayStart(it.atMs, zone) }
}
