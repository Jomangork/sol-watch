package local.solwatch.app.watch

import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * A daily window with no sound. While it is on, Loud and Gentle notifications arrive as Silent (text only: still in the
 * notification shade and the history, without sound, vibration or pop-up); Loud is left alone when [loudBreaksThrough] is on, and a critical alert too when [criticalBreaksThrough] is on.
 * Silent and None are unchanged. The window is local time, may cross midnight (22:00 to 07:00), starts at [startMin]
 * (included) and ends at [endMin] (not included); the same start and end means no window. Times are minutes after midnight.
 */
data class QuietHours(
    val enabled: Boolean = false,
    val startMin: Int = 22 * 60,
    val endMin: Int = 7 * 60,
    val loudBreaksThrough: Boolean = false,
    /** The days the window STARTS on (Calendar.SUNDAY = 1 ... SATURDAY = 7): a night that starts on Friday ends on Saturday morning. */
    val days: Set<Int> = ALL_DAYS,
    /** d37: when on, a critical warning (the 15-minute "this will halt" ones) keeps its level, Loud, during quiet hours. Off by default. */
    val criticalBreaksThrough: Boolean = false,
) {
    fun isQuiet(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
        if (!enabled || startMin == endMin) return false
        val c = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val today = c.get(Calendar.DAY_OF_WEEK)
        val yesterday = if (today == Calendar.SUNDAY) Calendar.SATURDAY else today - 1
        return when {
            startMin < endMin -> today in days && m in startMin until endMin
            m >= startMin -> today in days // the evening part belongs to the day it starts on
            m < endMin -> yesterday in days // the morning part belongs to the evening before
            else -> false
        }
    }

    /** The level a notification really gets right now. */
    fun apply(level: NotifyLevel, nowMs: Long, zone: TimeZone = TimeZone.getDefault(), critical: Boolean = false): NotifyLevel =
        when {
            !isQuiet(nowMs, zone) -> level
            level == NotifyLevel.LOUD && loudBreaksThrough -> level
            level == NotifyLevel.LOUD && critical && criticalBreaksThrough -> level
            level == NotifyLevel.LOUD || level == NotifyLevel.GENTLE -> NotifyLevel.SILENT
            else -> level
        }

    fun toJson(): String = JSONObject().put("enabled", enabled).put("startMin", startMin).put("endMin", endMin).put("loudBreaksThrough", loudBreaksThrough).put("days", org.json.JSONArray(days.sorted())).put("criticalBreaksThrough", criticalBreaksThrough).toString()

    companion object {
        const val STEP_MIN = 30
        val ALL_DAYS: Set<Int> = (1..7).toSet()

        /** Monday first, as the day chips show them. */
        val DAY_ORDER = listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY)
        val DAY_LABELS = mapOf(Calendar.MONDAY to "Mon", Calendar.TUESDAY to "Tue", Calendar.WEDNESDAY to "Wed", Calendar.THURSDAY to "Thu", Calendar.FRIDAY to "Fri", Calendar.SATURDAY to "Sat", Calendar.SUNDAY to "Sun")

        /** [min] moved by [steps] half hours, wrapping round the clock. */
        fun shifted(min: Int, steps: Int): Int = Math.floorMod(min + steps * STEP_MIN, 24 * 60)

        fun label(min: Int): String = "%02d:%02d".format(java.util.Locale.ROOT, min / 60, min % 60)

        /** A damaged or missing saved value gives the defaults (off, 22:00 to 07:00, Loud muted too). Odd times snap into range. */
        fun fromJson(json: String?): QuietHours = runCatching {
            val o = JSONObject(json ?: return@runCatching QuietHours())
            QuietHours(
                o.optBoolean("enabled", false),
                Math.floorMod(o.optInt("startMin", 22 * 60), 24 * 60), Math.floorMod(o.optInt("endMin", 7 * 60), 24 * 60),
                o.optBoolean("loudBreaksThrough", false),
                o.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.getInt(it) }.filter { it in 1..7 }.toSet() } ?: ALL_DAYS,
                o.optBoolean("criticalBreaksThrough", false),
            )
        }.getOrDefault(QuietHours())
    }
}
