package local.solwatch.app.watch

import local.solwatch.app.ui.TimeText
import org.json.JSONException
import org.json.JSONObject

/*
 * Halcyon Arms Exchange break-ins (from the `/factions` read the app already makes). `shipbrokerWatch` is
 * `{"riseUntil": <game day or null>, "guards": <crewed, armed ships guarding its station>}`: after a theft its prices rise 10% until
 * `riseUntil`. A `riseUntil` that is new, or later than the last one seen, means a theft just happened: one alert. The first look
 * only remembers, so a rise already running when the app starts is not announced. The alert never says how many ships were
 * stolen (the API does not say).
 */

data class HalcyonState(val riseUntilDay: Double?, val guards: Int)

object HalcyonParse {
    /** The `shipbrokerWatch` of a `/factions` reply, or null when the reply has none. */
    @Throws(JSONException::class)
    fun parse(body: String): HalcyonState? {
        val w = JSONObject(body).optJSONObject("shipbrokerWatch") ?: return null
        val rise = if (w.has("riseUntil") && !w.isNull("riseUntil")) w.optDouble("riseUntil").takeIf { !it.isNaN() } else null
        val guards = w.optJSONArray("guards")?.length() ?: w.optInt("guards", 0)
        return HalcyonState(rise, guards)
    }
}

class HalcyonWatcher {
    private var lastRise: Double? = null
    private var seeded = false

    fun update(s: HalcyonState?, clock: GameClock?, nowMs: Long): List<Alert> {
        if (s == null) return emptyList()
        val before = lastRise
        val isNew = seeded && s.riseUntilDay != null && (before == null || s.riseUntilDay > before + 0.001)
        lastRise = s.riseUntilDay
        seeded = true
        if (!isNew) return emptyList()
        val left = if (clock == null) null else clock.realMsFor(s.riseUntilDay!!) - nowMs
        val rise = if (left != null && left > 0) "Its prices are up 10% for about ${TimeText.span(left)}." else "Its prices are up 10% for a while."
        val guards = when (s.guards) {
            0 -> " No guard ships were on watch."
            1 -> " 1 guard ship was on watch."
            else -> " ${s.guards} guard ships were on watch."
        }
        return listOf(
            Alert(
                "halcyon_theft", Priority.NORMAL, "Halcyon Arms Exchange was robbed", "Pirates broke into Halcyon's station and stole ships. $rise$guards",
                clock?.gameDayAt(nowMs) ?: Double.NaN, nowMs, "halcyon:${s.riseUntilDay}", "/factions", "Politics",
            ),
        )
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).also { o -> lastRise?.let { o.put("rise", it) } }.toString()

    companion object {
        fun restore(json: String): HalcyonWatcher = HalcyonWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                if (o.has("rise")) w.lastRise = o.getDouble("rise")
            }
        }
    }
}

/**
 * What a list in a reply looks like, without the player's own values, so a report can show the SHAPE of data the app does not read
 * yet (stranded ships, standing launches): the number of entries, the field names with their kinds, and the short words of fields
 * that look like a state ("status", "reason" ...). Names, ids and numbers are never copied.
 */
object ShapeNote {
    private val STATE_WORDS = Regex("(?i)^(status|state|kind|type|reason|stage|mode|phase|paused|outcome)$")

    fun of(body: String, lists: List<String>): Map<String, String> {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (name in lists) {
            val arr = o.optJSONArray(name) ?: continue
            if (arr.length() == 0) { out[name] = "0 entries"; continue }
            val seen = LinkedHashSet<String>()
            val states = LinkedHashSet<String>()
            for (i in 0 until minOf(arr.length(), 5)) {
                val e = arr.optJSONObject(i) ?: continue
                for (k in e.keys()) {
                    val v = e.opt(k)
                    seen += k + ":" + when (v) {
                        is String -> "text"; is Boolean -> "yes/no"; is Number -> "number"; is JSONObject -> "object"
                        is org.json.JSONArray -> "list"; else -> "none"
                    }
                    if (v is String && STATE_WORDS.matches(k) && v.length <= 24) states += "$k=$v"
                }
            }
            out[name] = "${arr.length()} entries; fields: ${seen.joinToString(", ")}" + if (states.isEmpty()) "" else "; states seen: ${states.joinToString(", ")}"
        }
        return out
    }
}
