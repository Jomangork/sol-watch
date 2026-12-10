package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/** Where a calendar entry's data comes from. The book drops a vanished future entry only when its source was actually read. */
enum class CalendarSource { RULES, COMPANY, RESEARCH, FLEETS, POWER, DEFENSE, FACTIONS, OWN }

/**
 * The calendar the user sees. Entries are built fresh from the game's data each time ([Calendar.build]); this book
 * adds what the data alone cannot:
 *  - an entry whose time has passed stays for [KEEP_PASSED_MS] (24 hours: the Today timeline covers the same window) even if the game forgets it, then goes;
 *  - an entry that has already passed when it is first seen is ignored (so old game dates don't flood in);
 *  - a future entry the game no longer lists is dropped (cancelled or changed), but only if its source was read;
 *  - dismissing is remembered (saved at once), and a dismissed entry does not come back.
 * Thread-safe: the screen calls [dismiss] while the service calls [merge].
 */
class CalendarBook(private val store: Store? = null, private val onChange: () -> Unit = {}) {
    private data class Item(val entry: CalendarEntry, val dismissed: Boolean)

    private val items = LinkedHashMap<String, Item>()

    init {
        runCatching { store?.loadState(STATE)?.let { load(it) } }
    }

    /** Updates the book from freshly built entries. [refreshed] = the sources read this time. Returns true if anything changed. */
    fun merge(built: List<CalendarEntry>, nowMs: Long, refreshed: Set<CalendarSource>): Boolean {
        val changed = synchronized(this) {
            var c = false
            val present = HashSet<String>()
            for (e in built) {
                val key = keyOf(e)
                present += key
                val have = items[key]
                if (have == null) {
                    if (e.atMs >= nowMs) {
                        items[key] = Item(e, false)
                        c = true
                    } // already passed when first seen: ignore
                } else if (have.entry != e) {
                    items[key] = have.copy(entry = e)
                    c = true
                }
            }
            val it = items.entries.iterator()
            while (it.hasNext()) {
                val (key, item) = it.next()
                val passed = item.entry.atMs < nowMs
                val drop = when {
                    item.dismissed && passed -> true // nothing left to hold back
                    passed && item.entry.id == STANDING_RESET_ID -> true // d43: the daily reset repeats, so only the upcoming one is shown
                    key in present -> false
                    passed -> nowMs - item.entry.atMs > KEEP_PASSED_MS // it happened: kept for a day, then it goes (the alert is in the history)
                    else -> sourceOf(item.entry) in refreshed // future and the game dropped it
                }
                if (drop) {
                    it.remove()
                    c = true
                }
            }
            if (c) save()
            c
        }
        if (changed) onChange()
        return changed
    }

    /** The entries to show: not dismissed, earliest first (past ones are the ones waiting to be dismissed). */
    @Synchronized
    fun visible(): List<CalendarEntry> = items.values.filter { !it.dismissed }.map { it.entry }.sortedBy { it.atMs }

    /** Hides the entry for good (a dismissed future entry stays hidden until its time passes). Returns false if not found. */
    fun dismiss(key: String): Boolean {
        val ok = synchronized(this) {
            val item = items[key] ?: return false
            if (item.dismissed) return false
            items[key] = item.copy(dismissed = true)
            save()
            true
        }
        if (ok) onChange()
        return ok
    }

    private fun save() {
        val arr = JSONArray()
        items.values.forEach { (e, dismissed) ->
            arr.put(
                JSONObject().put("id", e.id).put("day", e.day).put("atMs", e.atMs).put("kind", e.kind).put("title", e.title)
                    .put("sub", e.sub).put("major", e.major).put("about", e.about).put("source", e.source).put("dismissed", dismissed),
            )
        }
        try {
            store?.saveState(STATE, arr.toString())
        } catch (_: Exception) {
            // a failed save must not stop the calendar; it is saved again at the next change
        }
    }

    private fun load(json: String) {
        val arr = JSONArray(json)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val e = CalendarEntry(
                o.getString("id"), o.getDouble("day"), o.getLong("atMs"), o.optString("kind", "world"), o.optString("title"),
                o.optString("sub"), o.optBoolean("major"), o.optString("about"), o.optString("source"),
            )
            items[keyOf(e)] = Item(e, o.optBoolean("dismissed"))
        }
    }

    companion object {
        const val STATE = "calendar"
        const val KEEP_PASSED_MS = 24L * 3_600_000L
        const val STANDING_RESET_ID = "standing_reset"

        fun keyOf(e: CalendarEntry): String = "${e.id}@${"%.3f".format(java.util.Locale.ROOT, e.day)}"

        fun sourceOf(e: CalendarEntry): CalendarSource = when {
            e.id == "landing_rules" -> CalendarSource.RULES
            e.id == "power_rules" -> CalendarSource.POWER
            e.id.startsWith("repair:") -> CalendarSource.DEFENSE
            e.id.startsWith("ballot_") -> CalendarSource.FACTIONS
            e.id.startsWith("research:") || e.id.startsWith("research2:") || e.id.startsWith("breakin:") -> CalendarSource.RESEARCH
            e.id.startsWith("own:") -> CalendarSource.OWN
            e.id.startsWith("shiprefit:") || e.id.startsWith("shipbuild:") -> CalendarSource.FLEETS
            else -> CalendarSource.COMPANY
        }
    }
}
