package local.solwatch.app.ui

import local.solwatch.app.service.Graph
import local.solwatch.app.watch.Clock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Short plain-language time wording for the screens. */
object TimeText {
    /** The phone's own 24-hour setting, read when the app opens. */
    @Volatile var phone24: Boolean = true

    /** A date and time written the way the Look page's clock choice says, for example "19 Nov 23:04" or "19 Nov 11:04 PM". */
    fun stamp(ms: Long, seconds: Boolean = false, date: Boolean = true): String =
        SimpleDateFormat(Clock.pattern(Graph.look.clock, phone24, seconds, date), Locale.getDefault()).format(Date(ms))

    /**
     * A moment for lists and status lines, past or future: within 23 hours of [nowMs] just the time, with " +1" / " -1" when it falls
     * on the next / previous calendar day ("7:34 PM", "11:10 PM -1"); further away the date and time ("3 Dec 7:34 PM").
     */
    fun smart(ms: Long, nowMs: Long = System.currentTimeMillis(), seconds: Boolean = false): String =
        if (local.solwatch.app.watch.UrgentWhen.recent(ms, nowMs)) stamp(ms, seconds, date = false) + dayMarker(ms, nowMs) else stamp(ms, seconds)

    /** A time of day given as minutes after midnight (quiet hours). */
    fun minuteOfDay(minutes: Int): String = Clock.minuteOfDay(Graph.look.clock, phone24, minutes)

    /** [deltaMs] = when minus now: positive is ahead ("in 3 d 4 h"), negative is behind ("passed 2 h ago"). */
    fun relative(deltaMs: Long): String {
        val span = span(abs(deltaMs))
        return if (deltaMs >= 0) "in $span" else "passed $span ago"
    }

    /** The short countdown the widget lists use: "39m", "1h 39m", "2d 6h" (no "in", no spaces inside a figure). */
    fun compact(ms: Long): String {
        val minutes = ms / 60_000
        val hours = minutes / 60
        return when {
            minutes < 1 -> "<1m"
            hours < 1 -> "${minutes}m"
            hours < 6 -> "${hours}h ${minutes % 60}m"
            hours < 48 -> "${hours}h"
            else -> "${hours / 24}d ${hours % 24}h"
        }
    }

    /** Whole days between the calendar days of [ms] and [nowMs] in the phone's time zone (0 = the same day), whichever is earlier. */
    fun dayDistance(ms: Long, nowMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Int {
        fun midnight(t: Long) = java.util.Calendar.getInstance(zone).apply { timeInMillis = t; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        return Math.abs(Math.round((midnight(ms) - midnight(nowMs)) / 86_400_000.0).toInt())
    }

    /** Airline style: " +1" when [ms] falls on the next calendar day after [nowMs], " -1" on the day before, otherwise "". */
    fun dayMarker(ms: Long, nowMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String =
        if (dayDistance(ms, nowMs, zone) == 0) "" else if (ms > nowMs) " +1" else " -1"

    /**
     * A moment (ahead or behind) as the widget writes it in clock mode, in the Look page's clock style: "5:42 PM" the same day,
     * "Sat 5:42 PM" within a week, "8 Dec" further away.
     */
    fun clockOf(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
        val dist = dayDistance(ms, nowMs)
        return when {
            local.solwatch.app.watch.UrgentWhen.recent(ms, nowMs) -> stamp(ms, date = false) + dayMarker(ms, nowMs) // within 23 h: no day name, just a +1 / -1 across midnight
            dist <= 6 -> SimpleDateFormat("EEE", Locale.getDefault()).format(Date(ms)) + " " + stamp(ms, date = false)
            else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(ms))
        }
    }

    /** The "Times" choice (Settings, Widget): true = clock time first, false = countdown first. */
    private fun clockFirst() = Graph.widget.comingTimes == local.solwatch.app.watch.WidgetSettings.CLOCK

    /** "in 1h 39m" ahead, "2h ago" behind, in the widget's short wording. */
    fun away(deltaMs: Long): String = if (deltaMs >= 0) "in " + compact(deltaMs) else compact(-deltaMs) + " ago"

    /**
     * The time line of a list entry, following the widget's Times choice so the app and the widget read the same:
     * countdown first ("in 1h 39m  ·  4 Dec 4:27 PM") or clock first ("Sat 4:27 PM  ·  in 1h 39m"; a date and time past a week).
     */
    fun whenLine(atMs: Long, nowMs: Long): String =
        if (clockFirst()) (if (dayDistance(atMs, nowMs) <= 6) clockOf(atMs, nowMs) else stamp(atMs)) + "  ·  " + away(atMs - nowMs)
        else away(atMs - nowMs) + "  ·  " + smart(atMs, nowMs)

    /** The big line of an entry's detail page: the countdown or the clock time, whichever the Times choice puts first. */
    fun lead(atMs: Long, nowMs: Long): String =
        if (clockFirst()) (if (dayDistance(atMs, nowMs) <= 6) clockOf(atMs, nowMs) else stamp(atMs)) else away(atMs - nowMs)

    /** A past moment on the Watch tab: the exact stamp, led by "12m ago" when the Times choice is countdown. */
    fun happened(atMs: Long, nowMs: Long, seconds: Boolean = true): String =
        if (clockFirst()) smart(atMs, nowMs, seconds) else away(atMs - nowMs) + "  ·  " + smart(atMs, nowMs, seconds)

    fun span(ms: Long): String {
        val minutes = ms / 60_000
        val hours = minutes / 60
        return when {
            minutes < 1 -> "under a minute"
            hours < 1 -> "$minutes min"
            hours < 6 -> "$hours h ${minutes % 60} min"
            hours < 48 -> "$hours h"
            else -> "${hours / 24} d ${hours % 24} h"
        }
    }
}
