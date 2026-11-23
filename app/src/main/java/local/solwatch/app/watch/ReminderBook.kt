package local.solwatch.app.watch

import org.json.JSONObject

/**
 * "Remind me" on calendar entries: the user picks how long before an entry they want a notification.
 * The choice is kept per entry (its key is id plus date, so an entry that moves to a new date asks again).
 * Rules:
 *  - one reminder per entry, fired once, when the time left drops to the chosen amount;
 *  - an entry whose time has already passed never fires (no late reminders after the app was off);
 *  - choosing again, or choosing "Off", resets it;
 *  - the choice and what has fired are saved at once, so a restart repeats nothing.
 * Thread-safe: the screen sets reminders while the service checks them.
 */
class ReminderBook(private val store: Store? = null, private val onChange: () -> Unit = {}) {
    private val minutes = LinkedHashMap<String, Int>()
    private val fired = HashSet<String>()

    init {
        runCatching { store?.loadState(STATE)?.let { load(it) } }
    }

    fun minutesFor(key: String): Int = synchronized(this) { minutes[key] ?: 0 }

    fun set(key: String, minutesBefore: Int) {
        synchronized(this) {
            if (minutesBefore <= 0) minutes.remove(key) else minutes[key] = minutesBefore
            fired.remove(key)
            save()
        }
        onChange()
    }

    /** Alerts for reminders that are due now. Forgets reminders of entries that are no longer in the calendar. */
    fun check(entries: List<CalendarEntry>, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        var changed = false
        synchronized(this) {
            val present = HashSet<String>()
            for (e in entries) {
                val key = CalendarBook.keyOf(e)
                present += key
                val m = minutes[key] ?: continue
                if (key in fired) continue
                if (nowMs >= e.atMs) { fired += key; changed = true; continue } // it has happened: nothing to remind about
                if (nowMs >= e.atMs - m * 60_000L) {
                    fired += key
                    changed = true
                    out += Alert(
                        "calendar_reminder", Priority.NORMAL, "Reminder: ${e.title}",
                        "${e.title} in ${TimeSpan.words(e.atMs - nowMs)}." + if (e.sub.isNotEmpty()) " ${e.sub}." else "",
                        e.day, nowMs, "remind:$key:$m", e.source.ifEmpty { "calendar" }, "Calendar",
                    )
                }
            }
            if (minutes.keys.retainAll(present)) changed = true
            if (fired.retainAll(present)) changed = true
            if (changed) save()
        }
        return out
    }

    /** When the next reminder is due (Unix ms; a time in the past means "now"), or null. */
    fun nextDueMs(entries: List<CalendarEntry>): Long? = synchronized(this) {
        entries.asSequence()
            .mapNotNull { e ->
                val key = CalendarBook.keyOf(e)
                val m = minutes[key] ?: return@mapNotNull null
                if (key in fired) null else e.atMs - m * 60_000L
            }
            .minOrNull()
    }

    private fun save() {
        val o = JSONObject()
        val m = JSONObject(); minutes.forEach { (k, v) -> m.put(k, v) }
        o.put("minutes", m)
        o.put("fired", org.json.JSONArray(fired.toList()))
        runCatching { store?.saveState(STATE, o.toString()) }
    }

    private fun load(json: String) {
        val o = JSONObject(json)
        o.optJSONObject("minutes")?.let { m -> for (k in m.keys()) minutes[k] = m.getInt(k) }
        o.optJSONArray("fired")?.let { a -> for (i in 0 until a.length()) fired += a.getString(i) }
    }

    companion object {
        const val STATE = "calendar_reminders"

        /** The choices on the detail page: minutes before, 0 = off. */
        val CHOICES = listOf(0, 15, 60, 180, 720, 1440, 4320)

        fun label(minutes: Int): String = when {
            minutes <= 0 -> "Off"
            minutes < 60 -> "$minutes min before"
            minutes < 1440 -> "${minutes / 60} h before"
            else -> "${minutes / 1440} d before"
        }
    }
}

/** A time span in plain words, for reminders. */
object TimeSpan {
    fun words(ms: Long): String {
        val minutes = (ms.coerceAtLeast(0) + 30_000) / 60_000
        return when {
            minutes < 1 -> "under a minute"
            minutes < 60 -> "$minutes min"
            minutes < 1440 -> "${minutes / 60} h" + if (minutes % 60 > 0) " ${minutes % 60} min" else ""
            else -> "${minutes / 1440} d" + if ((minutes % 1440) / 60 > 0) " ${(minutes % 1440) / 60} h" else ""
        }
    }
}
