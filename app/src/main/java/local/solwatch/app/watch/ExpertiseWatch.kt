package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * Expertise (Update 105): five tracks, 7% a level up to level 5, at most 10 levels count in all. `/company expertise.done` gives the work
 * totals, but neither the levels earned nor the lines for each level are in the API. The one line known for each track is the NEXT one
 * (read off the game's Expertise panel on 2 Dec 2026); this watch tells you when a total passes it. After that the next line is unknown.
 * Totals: mining, refining and parts in $M, freight in tonnes, shipbuilding in ships.
 */
class ExpertiseWatch(private val store: Store? = null) {
    private val fired = HashSet<String>()
    private var seeded = false

    init {
        runCatching {
            store?.loadState(STATE)?.let { s ->
                val o = JSONObject(s)
                seeded = o.optBoolean("seeded")
                o.optJSONArray("fired")?.let { a -> for (i in 0 until a.length()) fired += a.optString(i) }
            }
        }
    }

    data class Line(val track: String, val label: String, val at: Double, val unit: String)

    /** The first look only records what is already past a line (no alert); after that each line fires once. */
    fun update(companyBody: String, clock: GameClock?, nowMs: Long): List<Alert> {
        val done = runCatching { JSONObject(companyBody).optJSONObject("expertise")?.optJSONObject("done") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Alert>()
        var changed = false
        for (l in LINES) {
            if (!done.has(l.track) || done.isNull(l.track)) continue
            val v = done.optDouble(l.track, Double.NaN)
            if (v.isNaN() || v < l.at || l.track in fired) continue
            fired += l.track
            changed = true
            if (seeded) {
                out += Alert(
                    "expertise_level", Priority.NORMAL, "${l.label} expertise: a new level is earned",
                    "Your ${l.label.lowercase()} work passed ${l.unit}. Pick the new level in HQ > Expertise; only 10 levels count in all, and picks hold 7 real days. Sol Watch does not know the next line for this track yet.",
                    clock?.gameDayAt(nowMs) ?: 0.0, nowMs, "expertise:${l.track}", "company check", "Company",
                )
            }
        }
        if (!seeded) {
            seeded = true
            changed = true
        }
        if (changed) save()
        return out
    }

    private fun save() {
        val a = JSONArray()
        fired.sorted().forEach { a.put(it) }
        runCatching { store?.saveState(STATE, JSONObject().put("seeded", seeded).put("fired", a).toString()) }
    }

    companion object {
        const val STATE = "expertise"
        val LINES = listOf(
            Line("mining", "Mining", 240_000.0, "$240B of ore mined"),
            Line("refining", "Refining", 800_000.0, "$800B of goods refined"),
            Line("parts", "Parts", 800_000.0, "$800B of parts made"),
            Line("freight", "Freight", 25_000_000.0, "25M t hauled"),
            Line("shipbuilding", "Shipbuilding", 80.0, "80 ships built"),
        )
    }
}
