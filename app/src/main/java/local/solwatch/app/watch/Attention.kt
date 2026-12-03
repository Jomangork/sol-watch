package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/** One line on the Watch tab's "Needs attention" card: a problem that is still true now (not an event that already happened). */
data class AttentionLine(val group: String, val title: String, val text: String)

/**
 * The live list behind the card. Each source (crew, supply gaps, crew without organics, life support, incoming fleets) replaces its own
 * group every time its check runs, so a line disappears by itself when the problem is gone. Saved so a restart does not blank the card.
 */
class AttentionBoard(private val store: Store? = null) {
    private val groups = LinkedHashMap<String, List<AttentionLine>>()
    private var at = 0L
    private var savedAt = 0L

    init {
        runCatching { store?.loadState(STATE)?.let { s -> AttentionParse.parse(s)?.let { (t, lines) -> at = t; savedAt = t; lines.groupBy { it.group }.forEach { (g, l) -> groups[g] = l } } } }
    }

    fun set(group: String, lines: List<AttentionLine>, nowMs: Long) {
        val before = groups[group] ?: emptyList()
        if (lines.isEmpty()) groups.remove(group) else groups[group] = lines
        at = nowMs
        if (before != lines || nowMs - savedAt >= SAVE_EVERY_MS) {
            savedAt = nowMs
            runCatching { store?.saveState(STATE, json()) }
        }
    }

    fun lines(): List<AttentionLine> = groups.values.flatten()

    fun json(): String = AttentionParse.json(at, lines())

    companion object {
        const val STATE = "attention"
        private const val SAVE_EVERY_MS = 10 * 60_000L
    }
}

object AttentionParse {
    fun json(at: Long, lines: List<AttentionLine>): String = JSONObject().put("at", at).put(
        "lines", JSONArray().also { a -> lines.forEach { a.put(JSONObject().put("g", it.group).put("t", it.title).put("x", it.text)) } },
    ).toString()

    /** Time of the last check and the lines; null when the text is not a saved card. */
    fun parse(s: String): Pair<Long, List<AttentionLine>>? = runCatching {
        val o = JSONObject(s)
        val a = o.optJSONArray("lines") ?: JSONArray()
        val out = ArrayList<AttentionLine>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { out += AttentionLine(it.optString("g"), it.optString("t"), it.optString("x")) }
        o.optLong("at") to out
    }.getOrNull()
}
