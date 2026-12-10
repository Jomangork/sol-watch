package local.solwatch.app.watch

import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Countdown warnings for the big dated changes (major "world" entries such as the landing and lift-off rules):
 * 72, 24, 12, 6 and 1 real hours before (d32: the app's one ladder; was 72, 48, 24, 12, 4, 1). Rules, kept from the old app:
 *  - the first time an entry is seen, marks already behind it count as seen, so nothing fires for something first
 *    seen already close (no flood on install);
 *  - after that, crossing a mark fires ONE alert, even if several marks were crossed while the app was off
 *    (it names the latest);
 *  - an entry that moves to a new date starts again (its key includes the date);
 *  - nothing fires once the time has passed.
 * Pure logic: pass in the entries and the time. Persist [snapshotJson] and bring it back with [restore].
 */
class CountdownWatcher(private val marksHours: List<Int> = DEFAULT_MARKS) {
    /** entry key -> index of the last mark handled (-1 = none yet). */
    private val handled = LinkedHashMap<String, Int>()

    fun check(entries: List<CalendarEntry>, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val present = HashSet<String>()
        for (e in entries) {
            if (!e.major || e.kind != "world") continue
            val key = keyOf(e)
            present += key
            val hours = (e.atMs - nowMs) / 3_600_000.0
            val crossed = if (hours <= 0) marksHours.lastIndex else marksHours.indexOfLast { hours <= it }
            val before = handled[key]
            if (before == null) {
                handled[key] = crossed // first sighting: counts as seen, silently
            } else if (crossed > before) {
                handled[key] = crossed
                // d36: if the next smaller mark is under an hour away in real time, skip this one (the smaller one will say it)
                val nextHours = marksHours.getOrNull(crossed + 1)?.toDouble()
                val skip = nextHours != null && hours - nextHours < 1.0
                if (hours > 0 && !skip) out += alert(e, key, marksHours[crossed], hours, nowMs)
            }
        }
        handled.keys.retainAll(present)
        return out
    }

    /** The next moment a mark is crossed (Unix ms), or null. A time in the past means "now". */
    fun nextDueMs(entries: List<CalendarEntry>): Long? = entries.asSequence()
        .filter { it.major && it.kind == "world" }
        .mapNotNull { e ->
            val next = (handled[keyOf(e)] ?: -1) + 1
            if (next in marksHours.indices) e.atMs - marksHours[next] * 3_600_000L else null
        }
        .minOrNull()

    /** Saved with the marks it counts in ([MARKS_KEY]), so a later change of marks can carry the progress over. */
    fun snapshotJson(): String = JSONObject().also { o -> handled.forEach { (k, v) -> o.put(k, v) }; o.put(MARKS_KEY, marksHours.joinToString(",")) }.toString()

    private fun alert(e: CalendarEntry, key: String, mark: Int, hours: Double, nowMs: Long): Alert {
        val left = hours.coerceAtLeast(0.0)
        val text = "Starts in ${spoken(left, mark)}." + if (e.sub.isNotEmpty()) " ${e.sub}." else ""
        return Alert(
            "calendar_countdown", Priority.NORMAL, "Coming up: ${e.title}", text, e.day - left, nowMs,
            "cal:$key:$mark", e.source.ifEmpty { "calendar" }, "Calendar",
        )
    }

    private fun spoken(hoursLeft: Double, mark: Int): String {
        // Say the mark that was crossed when it is close to the real time left, else the real time left.
        val h = if (hoursLeft >= mark - 1.0 || hoursLeft < 1) mark.toDouble() else hoursLeft
        return when {
            hoursLeft < 1 -> "under an hour"
            h >= 48 && h % 24 == 0.0 -> "${(h / 24).roundToLong()} days"
            h >= 24 && h % 24 == 0.0 -> "1 day"
            else -> "about ${max(1L, h.roundToLong())} hours".replace("about 1 hours", "about 1 hour")
        }
    }

    private fun keyOf(e: CalendarEntry) = "${e.id}@${"%.3f".format(java.util.Locale.ROOT, e.day)}"

    companion object {
        val DEFAULT_MARKS = listOf(72, 24, 12, 6, 1)
        private const val MARKS_KEY = "_marks"
        /**
         * The marks of the Industry, power, supply, company and hazard warnings, whose loud/quiet rules hang on them. d37: 72, 48, 24,
         * 12, 6, 1 real hours (the 4 h step became 6 h); loud only at 12 h and below.
         */
        val LEGACY_MARKS = listOf(72, 48, 24, 12, 6, 1)
        /** What countdown states saved before d32 (no marks recorded) counted in. A fixed list: it must not follow [LEGACY_MARKS]. */
        private val OLD_MARKS = listOf(72, 48, 24, 12, 4, 1)

        /**
         * A damaged saved state starts fresh (entries are then treated as first seen: silent). A state saved with other marks is
         * carried over by hours: a mark counts as handled when the last handled old mark was that close or closer
         * (old 48 h handled = new 72 h handled, so the 24 h warning still comes).
         */
        fun restore(json: String, marks: List<Int> = DEFAULT_MARKS): CountdownWatcher = CountdownWatcher(marks).also { w ->
            runCatching {
                val o = JSONObject(json)
                val saved = o.optString(MARKS_KEY, "").takeIf { it.isNotEmpty() }?.split(",")?.map { it.trim().toInt() } ?: OLD_MARKS
                for (k in o.keys()) {
                    if (k == MARKS_KEY) continue
                    val i = o.getInt(k)
                    w.handled[k] = if (saved == marks || i < 0) i else marks.indexOfLast { it >= saved[i.coerceAtMost(saved.lastIndex)] }
                }
            }
        }
    }
}
