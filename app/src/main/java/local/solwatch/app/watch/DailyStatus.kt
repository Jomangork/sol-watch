package local.solwatch.app.watch

import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * An optional once-a-day line that says the watcher is still working, so a quiet day is not mistaken for a stopped app.
 * Off by default. It arrives as a Silent alert (kind `daily_status`, level changeable like any other) at the chosen time,
 * or at the next check after it when the app was not running then. Pure logic: the service passes in the numbers.
 */
data class DailyStatusSettings(val enabled: Boolean = false, val minute: Int = 8 * 60) {
    fun toJson(): JSONObject = JSONObject().put("enabled", enabled).put("minute", minute)

    companion object {
        fun fromJson(o: JSONObject?): DailyStatusSettings =
            if (o == null) DailyStatusSettings() else DailyStatusSettings(o.optBoolean("enabled", false), Math.floorMod(o.optInt("minute", 8 * 60), 24 * 60))
    }
}

object DailyStatus {
    /** True when today's time has passed and nothing was sent since it. */
    fun isDue(s: DailyStatusSettings, nowMs: Long, lastSentMs: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
        if (!s.enabled) return false
        val todays = Calendar.getInstance(zone).apply {
            timeInMillis = nowMs; set(Calendar.HOUR_OF_DAY, s.minute / 60); set(Calendar.MINUTE, s.minute % 60); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return nowMs >= todays && lastSentMs < todays
    }

    /**
     * @param alertsLastDay alerts recorded in the last 24 hours (not counting this status line)
     * @param lastCheckMs when the watcher last finished a turn, or null if it has not
     * @param problem why reading is held back, or null
     */
    fun text(alertsLastDay: Int, lastCheckMs: Long?, problem: String?, nowMs: Long): String {
        if (problem != null) return "Held back: $problem"
        val checked = if (lastCheckMs == null) "No check yet." else "Last check ${TimeSpan.words(nowMs - lastCheckMs)} ago."
        val n = when (alertsLastDay) { 0 -> "No alerts in the last 24 hours"; 1 -> "1 alert in the last 24 hours"; else -> "$alertsLastDay alerts in the last 24 hours" }
        return "Watching normally. $n. $checked"
    }

    fun alert(text: String, nowMs: Long): Alert =
        Alert("daily_status", Priority.LOW, "Sol Watch daily status", text, 0.0, nowMs, "daily_status:$nowMs", "app", "Server")
}
