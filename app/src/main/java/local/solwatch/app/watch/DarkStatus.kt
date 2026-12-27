package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.5.1d21: which companies are dark, from `/companies` (`status: "abandoned"`; nothing else there says it), remembered between
 * looks so a change is noticed even when its Solar News line was missed. The first look only takes note. A change waits a while
 * for the news line, which says more, and one event gives one alert whichever of the two is seen first.
 */
class DarkStatus {
    data class Change(val id: Long, val dark: Boolean, val seenMs: Long)

    private val known = HashMap<Long, Boolean>()
    private val waiting = LinkedHashMap<Long, Change>()
    /** What was last told about a company, from either source. */
    private val told = HashMap<Long, Change>()

    /** The companies that are dark now. */
    val dark: Set<Long> get() = known.filterValues { it }.keys

    /** A look at the company list. Companies missing from [now] keep what was known; ours ([myId]) is never news. */
    fun look(now: Map<Long, Boolean>, myId: Long?, nowMs: Long) {
        for ((id, isDark) in now) {
            val was = known.put(id, isDark)
            if (was == null || was == isDark || id == myId) continue
            if (waiting[id]?.dark == !isDark) waiting.remove(id) // there and back before anything was told
            else if (!toldLately(id, isDark, nowMs)) waiting[id] = Change(id, isDark, nowMs)
        }
    }

    /** A Solar News line about [id]: true when it still has to be told. */
    fun news(id: Long, isDark: Boolean, nowMs: Long): Boolean {
        if (waiting[id]?.dark == isDark) waiting.remove(id)
        if (toldLately(id, isDark, nowMs)) return false
        told[id] = Change(id, isDark, nowMs)
        return true
    }

    /** The changes no news line came for, once they have waited [WAIT_MS]; each is given once. */
    fun due(nowMs: Long): List<Change> {
        val out = waiting.values.filter { nowMs - it.seenMs >= WAIT_MS }
        for (c in out) { waiting.remove(c.id); told[c.id] = c.copy(seenMs = nowMs) }
        return out
    }

    private fun toldLately(id: Long, isDark: Boolean, nowMs: Long) = told[id]?.let { it.dark == isDark && nowMs - it.seenMs < TOLD_MS } == true

    fun snapshotJson(): String {
        fun list(c: Collection<Change>) = JSONArray().also { a -> c.sortedBy { it.id }.forEach { a.put(JSONArray().put(it.id).put(it.dark).put(it.seenMs)) } }
        return JSONObject().put("dark", JSONArray(known.filterValues { it }.keys.sorted())).put("active", JSONArray(known.filterValues { !it }.keys.sorted()))
            .put("waiting", list(waiting.values)).put("told", list(told.values)).toString()
    }

    companion object {
        const val STATE = "dark_status"
        const val WAIT_MS = 30 * 60_000L
        const val TOLD_MS = 7 * 86_400_000L

        fun restore(json: String): DarkStatus = DarkStatus().apply {
            val o = JSONObject(json)
            fun ids(k: String) = o.getJSONArray(k).let { a -> (0 until a.length()).map { a.getLong(it) } }
            fun changes(k: String) = o.getJSONArray(k).let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { Change(it.getLong(0), it.getBoolean(1), it.getLong(2)) } } }
            ids("dark").forEach { known[it] = true }
            ids("active").forEach { known[it] = false }
            changes("waiting").forEach { waiting[it.id] = it }
            changes("told").forEach { told[it.id] = it }
        }
    }
}
