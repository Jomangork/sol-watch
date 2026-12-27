package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/** One line on the Watch tab's "Needs attention" card: a problem that is still true now (not an event that already happened). */
data class AttentionLine(
    val group: String, val title: String, val text: String,
    /** 0.5.1d3: amber = worth a look, not urgent; it can be dismissed. Red lines (the default) cannot. */
    val amber: Boolean = false,
    /** What a dismissal is remembered by; empty = group + title. */
    val key: String = "",
    /** Amber only: Dismiss opens a short menu (1, 3, 7 days or until it clears) instead of one tap. */
    val snooze: Boolean = false,
) {
    val id: String get() = key.ifEmpty { "$group|$title" }
}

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
            if (before != lines) pruneDismissals()
        }
    }

    fun lines(): List<AttentionLine> = groups.values.flatten()

    /** Red lines only: what the widget, the one-line view and the card's red count use. Amber lines stay on the card. */
    fun redLines(): List<AttentionLine> = lines().filter { !it.amber }

    /** A dismissal is forgotten once its problem is gone, so the line comes back if the problem returns. */
    private fun pruneDismissals() {
        val st = store ?: return
        runCatching {
            val cur = AttentionDismissals.parse(st.loadState(AttentionDismissals.STATE))
            if (cur.isEmpty()) return
            val present = lines().map { it.id }.toSet()
            val kept = cur.filterKeys { it in present }
            if (kept.size != cur.size) st.saveState(AttentionDismissals.STATE, AttentionDismissals.json(kept))
        }
    }

    fun json(): String = AttentionParse.json(at, lines())

    companion object {
        const val STATE = "attention"
        private const val SAVE_EVERY_MS = 10 * 60_000L
    }
}

object AttentionParse {
    fun json(at: Long, lines: List<AttentionLine>): String = JSONObject().put("at", at).put(
        "lines", JSONArray().also { a -> lines.forEach { a.put(JSONObject().put("g", it.group).put("t", it.title).put("x", it.text).put("a", it.amber).put("k", it.key).put("s", it.snooze)) } },
    ).toString()

    /** Time of the last check and the lines; null when the text is not a saved card. */
    fun parse(s: String): Pair<Long, List<AttentionLine>>? = runCatching {
        val o = JSONObject(s)
        val a = o.optJSONArray("lines") ?: JSONArray()
        val out = ArrayList<AttentionLine>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { out += AttentionLine(it.optString("g"), it.optString("t"), it.optString("x"), it.optBoolean("a"), it.optString("k"), it.optBoolean("s")) }
        o.optLong("at") to out
    }.getOrNull()
}

/**
 * 0.5.1d3: amber lines the user dismissed. Saved as `{key: untilMs}`; 0 = hidden until the problem clears (then it is forgotten),
 * otherwise hidden until that time. A dismissed line leaves the card's count and colour and sits in the "Dismissed" fold.
 */
object AttentionDismissals {
    const val STATE = "attention_dismissed"
    const val DAY_MS = 24 * 3_600_000L

    fun parse(s: String?): Map<String, Long> = runCatching {
        val o = JSONObject(s ?: return emptyMap())
        o.keys().asSequence().associateWith { o.optLong(it) }
    }.getOrDefault(emptyMap())

    fun json(m: Map<String, Long>): String = JSONObject().also { o -> m.forEach { (k, v) -> o.put(k, v) } }.toString()

    fun hidden(m: Map<String, Long>, id: String, nowMs: Long): Boolean = m[id]?.let { it == 0L || it > nowMs } ?: false

    /** [untilMs] 0 = until the problem clears. */
    fun dismiss(m: Map<String, Long>, id: String, untilMs: Long): Map<String, Long> = m + (id to untilMs)

    fun restore(m: Map<String, Long>, id: String): Map<String, Long> = m - id
}
