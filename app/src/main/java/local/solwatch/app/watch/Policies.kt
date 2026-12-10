package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/** One of Earth's policies: when it came into force and, once it lapsed, when we saw it gone (real ms). */
data class PolicyRun(val id: String, val startMs: Long, val endMs: Long?) {
    val name: String get() = Policies.name(id)
}

data class PolicyView(val inForce: List<PolicyRun>, val ended: List<PolicyRun>, val nextSessionMs: Long?)

object Policies {
    private val NAMES = mapOf(
        "defense_levy" to "Defense Levy", "turnover_tax" to "Turnover Tax", "solidarity_tax" to "Solidarity Tax",
        "free_trade_zone" to "Free Trade Zone", "orbital_tax_cut" to "Orbital Tax Cut", "strategic_ores_act" to "Strategic Ores Act",
        "orbital_tithe" to "Orbital Tithe",
    )

    /** The game's name where we know it, else the id in words ("private_contracting" -> "Private Contracting"). */
    fun name(id: String): String = NAMES[id] ?: id.split('_').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    /** `/factions` government: the policies in force (id, game day it passed) and the next Security Council session (game day). */
    fun parse(factionsBody: String): Pair<List<Pair<String, Double>>, Double?>? {
        val g = runCatching { JSONObject(factionsBody).optJSONObject("government") }.getOrNull() ?: return null
        val a = g.optJSONArray("policies") ?: JSONArray()
        val list = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { p ->
            val id = p.optString("id")
            val day = p.optDouble("day", Double.NaN)
            if (id.isEmpty() || day.isNaN()) null else id to day
        }
        val next = g.optDouble("nextSessionDay", Double.NaN).takeUnless { it.isNaN() }
        return list to next
    }
}

/**
 * Earth's policies (glossary: chosen at the yearly ballot, up to 3 in force, the oldest lapses when another passes). Keeps
 * how long each ran, for the Global events card, and sends a Gentle alert when one passes or lapses (the owner, 7 Dec 2026:
 * "recording how long policies run in global notifications"). The first look is silent. Home reads [snapshotJson] too.
 */
class PolicyWatcher {
    private var seeded = false
    private val inForce = LinkedHashMap<String, PolicyRun>()
    private val ended = ArrayList<PolicyRun>()
    private var nextSessionMs: Long? = null

    fun update(body: String, clock: GameClock?, nowMs: Long): List<Alert> {
        if (clock == null) return emptyList()
        val (list, next) = Policies.parse(body) ?: return emptyList()
        nextSessionMs = next?.let { clock.realMsFor(it) }
        val out = ArrayList<Alert>()
        val gameNow = clock.gameDayAt(nowMs)
        val ids = list.map { it.first }.toSet()
        for ((id, day) in list) if (id !in inForce) {
            val run = PolicyRun(id, clock.realMsFor(day), null)
            inForce[id] = run
            if (seeded) out += Alert(
                "policy_started", Priority.NORMAL, "Earth policy passed: ${run.name}",
                "It is now one of Earth's ${list.size} policies in force (up to 3; the oldest lapses when another passes).",
                gameNow, nowMs, "policy_started:$id:${"%.2f".format(java.util.Locale.ROOT, day)}", "/factions", "Politics",
            )
        }
        for (id in inForce.keys.filter { it !in ids }) {
            val run = inForce.remove(id)!!.copy(endMs = nowMs)
            ended.add(0, run)
            out += Alert(
                "policy_ended", Priority.NORMAL, "Earth policy lapsed: ${run.name}",
                "It was in force for ${TimeSpan.words(nowMs - run.startMs)}.",
                gameNow, nowMs, "policy_ended:$id:${run.startMs}", "/factions", "Politics",
            )
        }
        while (ended.size > KEEP_ENDED) ended.removeAt(ended.lastIndex)
        seeded = true
        return out
    }

    fun view(): PolicyView = PolicyView(inForce.values.sortedBy { it.startMs }, ended.toList(), nextSessionMs)

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put("next", nextSessionMs ?: JSONObject.NULL)
        .put("inForce", JSONArray(inForce.values.map { runJson(it) }))
        .put("ended", JSONArray(ended.map { runJson(it) })).toString()

    private fun runJson(r: PolicyRun) = JSONObject().put("id", r.id).put("start", r.startMs).put("end", r.endMs ?: JSONObject.NULL)

    companion object {
        const val KEEP_ENDED = 6

        fun restore(json: String): PolicyWatcher = PolicyWatcher().also { w ->
            val o = JSONObject(json)
            w.seeded = o.optBoolean("seeded", false)
            w.nextSessionMs = if (o.isNull("next")) null else o.optLong("next")
            fun runs(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
                .map { PolicyRun(it.optString("id"), it.optLong("start"), if (it.isNull("end")) null else it.optLong("end")) }
            runs("inForce").forEach { w.inForce[it.id] = it }
            w.ended += runs("ended")
        }

        /** For Home: the view from the saved state, or null. */
        fun viewOf(json: String?): PolicyView? = runCatching { restore(json ?: return null).view() }.getOrNull()
    }
}
