package local.solwatch.app.watch

/** A predicted moment from the Industry watchers ("storage full", "stock runs out"), at today's rates. Not a promise. */
data class Forecast(val atMs: Long, val title: String, val detail: String, val topic: String = "Industry")

/** One row of the Today timeline. [past] rows are alerts that already happened; the rest are dated things coming up. */
data class TimelineItem(
    val atMs: Long,
    val title: String,
    val detail: String,
    val topic: String,
    val past: Boolean,
    /** "alert" (from the history) or "calendar" (from the calendar). */
    val source: String,
    /** The calendar entry's book key, so a row can open its card; null for alerts and forecasts. */
    val key: String? = null,
)

/**
 * The Today timeline: the last 24 hours of alerts and the next 24 hours of dated things, in one list (pure logic, no screen).
 *  - Past = alerts from the history whose time falls in the window. Chat is left out (it would drown the rest) unless asked for.
 *  - Ahead = calendar entries inside the window, plus forecasts (storage full, stock runs out) that land inside it. A calendar entry that has already passed is NOT shown again, because the alert
 *    it caused is in the past half.
 * Ordered by time, oldest first, so the list reads like a day; the "now" line goes between the last past row and the first ahead row.
 */
object Timeline {
    const val WINDOW_MS = 24 * 3_600_000L

    fun build(
        nowMs: Long,
        alerts: List<StoredAlert>,
        entries: List<CalendarEntry>,
        windowMs: Long = WINDOW_MS,
        includeChat: Boolean = false,
        forecasts: List<Forecast> = emptyList(),
    ): List<TimelineItem> {
        val past = alerts.asSequence()
            .map { it.alert }
            .filter { it.realMs in (nowMs - windowMs)..nowMs }
            .filter { includeChat || !it.topic.equals("Chat", ignoreCase = true) }
            .map { TimelineItem(it.realMs, it.title, it.text, it.topic, past = true, source = "alert") }
        val ahead = entries.asSequence()
            .filter { it.atMs > nowMs && it.atMs <= nowMs + windowMs }
            .map { TimelineItem(it.atMs, it.title, it.sub, topicOf(it), past = false, source = "calendar", key = CalendarBook.keyOf(it)) }
        val predicted = forecasts.asSequence()
            .filter { it.atMs > nowMs && it.atMs <= nowMs + windowMs }
            .map { TimelineItem(it.atMs, it.title, it.detail, it.topic, past = false, source = "forecast") }
        return (past + ahead + predicted).sortedBy { it.atMs }.toList()
    }

    /** The next [count] dated things (calendar entries and forecasts) within the next 24 hours, soonest first: what the widget lists. */
    fun next(nowMs: Long, entries: List<CalendarEntry>, forecasts: List<Forecast>, count: Int): List<TimelineItem> =
        build(nowMs, emptyList(), entries, forecasts = forecasts).filter { !it.past }.take(count)

    /** The History topic words, so the two screens agree. */
    private fun topicOf(e: CalendarEntry): String = when {
        e.id.startsWith("research") -> "Research"
        e.id.startsWith("ship") -> "Fleets"
        e.id.startsWith("build") -> "Company"
        else -> "Calendar"
    }
}
