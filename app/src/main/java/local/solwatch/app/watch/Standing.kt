package local.solwatch.app.watch

import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/*
 * Faction standing drops (from the `/factions` read the app already makes). One alert per look that lists every faction whose
 * standing fell since the look before, with the old and new number. Rises are not alerted. The game does not say WHY a standing
 * fell (its standing log is only on the game's own screen), so the alert never claims a cause.
 * The first look only remembers the numbers. UEG has no plain standing in the API, only a "colony standing", so that is what is
 * watched and named. A change smaller than [tolerance] is treated as rounding noise.
 */

data class StandingState(val standing: Map<String, Double>, val uegColony: Double?, val uegStanding: Double? = null, val uegTier: String? = null)

object StandingParse {
    /** The `standing` map (faction id to number) and `uegColonyStanding` of a `/factions` reply, or null when there is neither. */
    @Throws(JSONException::class)
    fun parse(body: String): StandingState? {
        val o = JSONObject(body)
        val m = LinkedHashMap<String, Double>()
        o.optJSONObject("standing")?.let { s ->
            for (k in s.keys()) {
                val v = s.optDouble(k, Double.NaN)
                if (!v.isNaN()) m[k] = v
            }
        }
        val ueg = if (o.has("uegColonyStanding") && !o.isNull("uegColonyStanding")) o.optDouble("uegColonyStanding").takeIf { !it.isNaN() } else null
        // Update 106: the API now gives our plain UEG standing (-100..+100) and tier (trusted, partner, ally, guardian)
        val uegNow = if (o.has("uegStanding") && !o.isNull("uegStanding")) o.optDouble("uegStanding").takeIf { !it.isNaN() } else null
        val tier = if (o.has("uegTier") && !o.isNull("uegTier")) o.optString("uegTier", "").ifEmpty { null } else null
        if (m.isEmpty() && ueg == null && uegNow == null && tier == null) return null
        return StandingState(m, ueg, uegNow, tier)
    }
}

class StandingWatcher(private val tolerance: Double = 0.05) {
    private val last = LinkedHashMap<String, Double>()
    private var seeded = false
    private var tier: String? = null

    private fun name(id: String): String = NAMES[id] ?: GameText.tidy(id)

    private fun num(x: Double): String = String.format(Locale.ROOT, "%.1f", x)

    fun update(s: StandingState?, clock: GameClock?, nowMs: Long): List<Alert> {
        if (s == null) return emptyList()
        val now = LinkedHashMap<String, Double>(s.standing)
        s.uegColony?.let { now[UEG_KEY] = it }
        val drops = ArrayList<Triple<String, Double, Double>>()
        if (seeded) {
            for ((id, v) in now) {
                val before = last[id] ?: continue // a faction seen for the first time only starts being remembered
                if (before - v >= tolerance) drops += Triple(id, before, v)
            }
        }
        last.putAll(now)
        val out = ArrayList<Alert>()
        s.uegTier?.let { t ->
            val before = tier
            if (seeded && before != null && before != t) {
                val up = TIERS.indexOf(t) > TIERS.indexOf(before)
                out += Alert(
                    "ueg_tier", if (up) Priority.LOW else Priority.NORMAL, "UEG tier ${if (up) "rose" else "fell"}: $before to $t",
                    "Your UEG tier went from $before to $t${s.uegStanding?.let { " (standing ${num(it)})" } ?: ""}.",
                    clock?.gameDayAt(nowMs) ?: 0.0, nowMs, "ueg_tier:$t:$nowMs", "/factions", "Politics", who = Who.faction("ueg"),
                )
            }
            tier = t
        }
        seeded = true
        if (drops.isEmpty()) return out
        fun label(id: String) = if (id == UEG_KEY) "UEG colony standing" else "Standing with ${name(id)}"
        val title = if (drops.size == 1) (if (drops[0].first == UEG_KEY) "UEG colony standing fell" else "Standing fell with ${name(drops[0].first)}") else "Faction standing fell"
        val text = drops.joinToString(" ") { (id, a, b) -> "${label(id)} fell from ${num(a)} to ${num(b)} (${num(b - a)})." }
        out += Alert("standing_drop", Priority.NORMAL, title, text, clock?.gameDayAt(nowMs) ?: 0.0, nowMs, "standing:$nowMs", "/factions", "Politics",
            who = if (drops.size == 1) Who.faction(if (drops[0].first == UEG_KEY) "ueg" else drops[0].first) else "")
        return out
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).also { o -> tier?.let { o.put("tier", it) } }.put("last", JSONObject().also { o -> last.forEach { (k, v) -> o.put(k, v) } }).toString()

    companion object {
        const val UEG_KEY = "ueg_colony"
        val TIERS = listOf("trusted", "partner", "ally", "guardian")
        private val NAMES = mapOf(
            "concord" to "Concord of Seven", "morningstar" to "Morningstar Aerospace", "wsa" to "Western Space Alliance",
            "zvezda" to "Zvezda Space Directorate", "belt_compact" to "Unified Belter Nation", "mars_republic" to "Mars Republic",
        )

        fun restore(json: String): StandingWatcher = StandingWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                w.tier = o.optString("tier", "").ifEmpty { null }
                o.optJSONObject("last")?.let { m -> for (k in m.keys()) w.last[k] = m.getDouble(k) }
            }
        }
    }
}
