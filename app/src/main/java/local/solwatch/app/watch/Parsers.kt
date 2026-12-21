package local.solwatch.app.watch

import org.json.JSONObject

/** The research job running now (from `/research`). */
data class ResearchJob(val techId: String, val startDay: Double, val completeDay: Double, val pace: String)

/** What `/research` tells us: the techs we know and the job in the lab (null when the lab is idle). */
data class ResearchSnapshot(val known: Set<String>, val job: ResearchJob?, val job2: ResearchJob? = null, val breakIns: BreakIns? = null)

/** One entry in the research queue (from `/company` `queues[]` where `list == "research"`). */
data class QueuedTech(val id: Long, val techId: String, val createdDay: Double, val reason: String?)

/** Names for tech ids (from `/reference/techs`). Falls back to a tidied id so a name is never missing. */
class TechNames(
    private val names: Map<String, String> = emptyMap(), private val days: Map<String, Double> = emptyMap(),
    /** d22: RP cost (`cost`) and the `effects.researchTime` of each tech, for [ResearchModel]. */
    private val costs: Map<String, Double> = emptyMap(), val researchTimeEffects: Map<String, Double> = emptyMap(),
) {
    /** d22: cost and days of each tech we have both for. */
    fun techs(): Map<String, ResearchModel.Tech> = costs.mapNotNull { (id, c) -> days[id]?.let { id to ResearchModel.Tech(c, it) } }.toMap()

    /** The game's listed research time in game days (`/reference/techs` `days`), before our speed-ups; null when unknown. */
    fun days(techId: String): Double? = days[techId]

    fun name(techId: String): String = names[techId] ?: if (techId.startsWith("investigation")) "Failure investigation" else tidy(techId)

    private fun tidy(id: String): String {
        val words = id.replace("__", " ").replace('_', ' ').trim()
        return words.replaceFirstChar { it.uppercase() }
    }
}

/**
 * Reads the game's replies. Defensive on purpose: a missing or null field never throws (the old bridge crashed
 * on a `tier: null`), and unknown fields are ignored. Malformed JSON still throws [org.json.JSONException],
 * which the caller treats like a failed read.
 */
object Parsers {
    fun clock(json: String): GameClock {
        val c = JSONObject(json).getJSONObject("clock")
        return GameClock(c.getLong("epochRealMs"), c.getDouble("epochGameDay"), c.getDouble("timeScale"))
    }

    fun research(json: String): ResearchSnapshot {
        val root = JSONObject(json)
        val known = HashSet<String>()
        root.optJSONArray("techs")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i, "").takeIf { it.isNotEmpty() }?.let(known::add)
        }
        fun jobOf(key: String) = root.optJSONObject(key)?.let { r ->
            val id = r.optString("techId", "")
            if (id.isEmpty()) null
            else ResearchJob(id, r.optDouble("startDay"), r.optDouble("completeDay"), r.optString("pace", ""))
        }
        // research2 is the second research slot (game update 2 Dec 2026); read like the first, null while the slot is empty
        return ResearchSnapshot(known, jobOf("research"), jobOf("research2"), BreakInParse.parse(root))
    }

    /** The research queue, in the game's order, from the `/company` reply. */
    fun researchQueue(companyJson: String): List<QueuedTech> {
        val queues = JSONObject(companyJson).optJSONArray("queues") ?: return emptyList()
        val out = ArrayList<QueuedTech>()
        for (i in 0 until queues.length()) {
            val q = queues.optJSONObject(i) ?: continue
            if (q.optString("list") != "research") continue
            val techId = q.optJSONObject("action")?.optString("techId", "").orEmpty()
            if (techId.isEmpty()) continue
            val reason = if (q.isNull("reason")) null else q.optString("reason").ifEmpty { null }
            out += QueuedTech(q.optLong("id"), techId, q.optDouble("createdDay"), reason)
        }
        return out
    }

    fun techNames(referenceTechsJson: String): TechNames {
        val arr = JSONObject(referenceTechsJson).optJSONArray("techs") ?: return TechNames()
        val map = HashMap<String, String>()
        val days = HashMap<String, Double>()
        val costs = HashMap<String, Double>()
        val effects = HashMap<String, Double>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val id = t.optString("id", "")
            val name = t.optString("name", "")
            if (id.isNotEmpty() && name.isNotEmpty()) map[id] = name
            val d = t.optDouble("days", Double.NaN)
            if (id.isNotEmpty() && !d.isNaN() && d > 0) days[id] = d
            val c = t.optDouble("cost", Double.NaN)
            if (id.isNotEmpty() && !c.isNaN() && c > 0) costs[id] = c
            val e = t.optJSONObject("effects")?.optDouble("researchTime", Double.NaN) ?: Double.NaN
            if (id.isNotEmpty() && !e.isNaN()) effects[id] = e
        }
        return TechNames(map, days, costs, effects)
    }
}
