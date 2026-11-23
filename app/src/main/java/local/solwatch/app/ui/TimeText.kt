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

    /** A time of day given as minutes after midnight (quiet hours). */
    fun minuteOfDay(minutes: Int): String = Clock.minuteOfDay(Graph.look.clock, phone24, minutes)

    /** [deltaMs] = when minus now: positive is ahead ("in 3 d 4 h"), negative is behind ("passed 2 h ago"). */
    fun relative(deltaMs: Long): String {
        val span = span(abs(deltaMs))
        return if (deltaMs >= 0) "in $span" else "passed $span ago"
    }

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
