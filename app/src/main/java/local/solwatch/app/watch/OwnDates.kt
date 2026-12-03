package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A date the user typed in (a game-side timer the API does not carry, such as a Curie lockout). Day = game day. */
data class OwnDate(val id: Long, val label: String, val day: Double, val fired: Boolean = false)

/** The game's calendar date and the game day: game day 10957.5 is 2030-01-01 (checked: the Curie station was finished on day 10996.96 = 2030-02-09). */
object GameDate {
    const val ANCHOR_DAY = 10957.5
    private val ANCHOR = LocalDate.of(2030, 1, 1)

    /** "2034-04-09" or "2034-04-09 18:30" (game time of day) to a game day; null when it is not a date. */
    fun parse(text: String): Double? {
        val m = Regex("""^\s*(\d{4})-(\d{1,2})-(\d{1,2})(?:[ T]+(\d{1,2}):(\d{2}))?\s*$""").matchEntire(text) ?: return null
        val g = m.groupValues
        val date = runCatching { LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt()) }.getOrNull() ?: return null
        val h = g[4].takeIf { it.isNotEmpty() }?.toInt() ?: 0
        val min = g[5].takeIf { it.isNotEmpty() }?.toInt() ?: 0
        if (h > 23 || min > 59) return null
        return ANCHOR_DAY + ChronoUnit.DAYS.between(ANCHOR, date) + (h * 60 + min) / 1440.0
    }

    fun format(day: Double): String {
        val whole = Math.floor(day - ANCHOR_DAY).toLong()
        val minutes = Math.round(((day - ANCHOR_DAY) - whole) * 1440.0).toInt()
        val date = ANCHOR.plusDays(whole)
        return if (minutes == 0) date.toString() else "%s %02d:%02d".format(java.util.Locale.ROOT, date.toString(), minutes / 60, minutes % 60)
    }
}

/**
 * The user's own dated reminders. Each shows on the Calendar (so "Remind me" works on it) and sends one alert when its time comes.
 * A date that has already passed when it is added never alerts. Saved at once; thread-safe (the screen adds, the service checks).
 */
class OwnDates(private val store: Store? = null, private val onChange: () -> Unit = {}) {
    private val items = ArrayList<OwnDate>()
    private var nextId = 1L

    init {
        runCatching { store?.loadState(STATE)?.let { load(it) } }
    }

    fun all(): List<OwnDate> = synchronized(this) { items.toList() }

    fun add(label: String, day: Double, nowDay: Double): OwnDate {
        val d = synchronized(this) {
            val o = OwnDate(nextId++, label.trim().ifEmpty { "My date" }.take(80), day, fired = day <= nowDay)
            items += o
            save()
            o
        }
        onChange()
        return d
    }

    fun remove(id: Long) {
        synchronized(this) { items.removeAll { it.id == id }; save() }
        onChange()
    }

    /** Alerts for dates that have come; each fires once. A date more than a day late (the app was off) stays quiet. */
    fun check(nowMs: Long, clock: GameClock): List<Alert> {
        val out = ArrayList<Alert>()
        synchronized(this) {
            var changed = false
            for (i in items.indices) {
                val o = items[i]
                if (o.fired) continue
                val at = clock.realMsFor(o.day)
                if (nowMs < at) continue
                items[i] = o.copy(fired = true); changed = true
                if (nowMs - at <= 24L * 3_600_000L) {
                    out += Alert("own_date", Priority.NORMAL, o.label, "${o.label} (${GameDate.format(o.day)} game time).", o.day, nowMs, "own:${o.id}", "your own date", "Calendar")
                }
            }
            if (changed) save()
        }
        return out
    }

    private fun save() {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().put("id", it.id).put("label", it.label).put("day", it.day).put("fired", it.fired)) }
        runCatching { store?.saveState(STATE, JSONObject().put("next", nextId).put("items", a).toString()) }
    }

    private fun load(json: String) {
        val o = JSONObject(json)
        nextId = o.optLong("next", 1)
        val a = o.optJSONArray("items") ?: return
        for (i in 0 until a.length()) {
            val m = a.optJSONObject(i) ?: continue
            items += OwnDate(m.optLong("id"), m.optString("label"), m.optDouble("day"), m.optBoolean("fired"))
        }
    }

    companion object { const val STATE = "own_dates" }
}
