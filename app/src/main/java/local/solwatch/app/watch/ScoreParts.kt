package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/** d45: what a world is, for scoring: `/reference/bodies` `type`, `minor` and `science`. */
data class BodyScore(val type: String, val minor: Boolean, val science: Double)

/**
 * d45: the score, part by part. The weights are the game's glossary (Basics > Score), PROVEN by the API chat on 10 Dec 2026: they add up to
 * `/me` `score` exactly on 15 hourly lines in a row. Each part is counted from a read the app already makes; the counts are kept as one small
 * JSON object (`score_parts`) and the panel on Home adds them up. Pure logic.
 */
object ScoreParts {
    const val STATE = "score_parts"

    /** (key, label, points for each). The survey is special: its points are kept directly. */
    data class Part(val key: String, val label: String, val weight: Int, val unit: String)

    val PARTS = listOf(
        Part("facility", "Facility levels", 10, "levels"),
        Part("op", "Operation levels", 5, "levels"),
        Part("tech", "Technologies", 25, "techs"),
        Part("program", "Program levels", 5, "levels"),
        Part("craft", "Operating craft", 5, "craft"),
        Part("module", "Station module levels", 5, "levels"),
        Part("outpost", "Outposts", 10, "outposts"),
        Part("colony", "Colonies", 25, "colonies"),
        Part("ship", "Ships in our fleets", 2, "ships"),
        Part("firstBig", "World firsts: planets and major moons", 100, "firsts"),
        Part("firstSmall", "World firsts: minor moons and asteroids", 10, "firsts"),
    )
    const val SURVEY = "survey" // points, not a count

    fun bodies(referenceBodiesJson: String): Map<String, BodyScore> {
        val arr = JSONObject(referenceBodiesJson).optJSONArray("bodies") ?: return emptyMap()
        val out = HashMap<String, BodyScore>()
        for (i in 0 until arr.length()) {
            val b = arr.optJSONObject(i) ?: continue
            val id = b.optString("id", "")
            if (id.isNotEmpty()) out[id] = BodyScore(b.optString("type", ""), b.optBoolean("minor", false), b.optDouble("science", 0.0).let { if (it.isNaN()) 0.0 else it })
        }
        return out
    }

    /** The ids of `/reference/techs` entries that belong to a program (each such tech is one program level). */
    fun programIds(referenceTechsJson: String): Set<String> {
        val arr = JSONObject(referenceTechsJson).optJSONArray("techs") ?: return emptySet()
        val out = HashSet<String>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            if (t.optJSONObject("program") != null) out += t.optString("id")
        }
        return out
    }

    /** `/company`: facility levels, outposts (stations flagged `outpost`) and colonies (`crew.colonies`, a map by place). */
    fun fromCompany(body: String): Map<String, Number> {
        val o = JSONObject(body)
        val out = HashMap<String, Number>()
        o.optJSONObject("facilities")?.let { f ->
            var sum = 0
            for (k in f.keys()) {
                val v = f.opt(k)
                sum += when (v) { is Number -> v.toInt(); is JSONObject -> v.optInt("level", 0); else -> 0 }
            }
            out["facility"] = sum
        }
        o.optJSONArray("stations")?.let { a ->
            var n = 0
            for (i in 0 until a.length()) if (a.optJSONObject(i)?.optBoolean("outpost", false) == true) n++
            out["outpost"] = n
        }
        o.optJSONObject("crew")?.opt("colonies")?.let { c ->
            when (c) { is JSONObject -> out["colony"] = c.length(); is JSONArray -> out["colony"] = c.length() } // a map of place id to colony
        }
        return out
    }

    /** `/industry`: station module levels (`industry.modules[].level`). */
    fun modules(body: String): Int? {
        val arr = JSONObject(body).optJSONObject("industry")?.optJSONArray("modules") ?: return null
        var sum = 0
        for (i in 0 until arr.length()) sum += arr.optJSONObject(i)?.optInt("level", 0) ?: 0
        return sum
    }

    /** `/research` `techs[]` (ids we know): plain techs and program levels, split by [programs]. */
    fun fromResearch(body: String, programs: Set<String>): Map<String, Number>? {
        val arr = JSONObject(body).optJSONArray("techs") ?: return null
        var program = 0
        var plain = 0
        for (i in 0 until arr.length()) if (arr.optString(i) in programs) program++ else plain++
        return mapOf("tech" to plain, "program" to program)
    }

    /** `/craft` `ownSurveys` (world id to level): survey points = level x the world's science / 5, summed. Null while a world is unknown. */
    fun survey(body: String, bodies: Map<String, BodyScore>): Map<String, Number>? {
        val o = JSONObject(body).optJSONObject("ownSurveys") ?: return null
        var sum = 0.0
        var levels = 0
        for (k in o.keys()) {
            val lv = o.optInt(k, 0)
            levels += lv
            sum += lv * (bodies[k]?.science ?: return null)
        }
        return mapOf(SURVEY to sum / 5.0, "surveyLevels" to levels)
    }

    private fun unitCount(units: Any?): Int = when (units) {
        is JSONObject -> units.keys().asSequence().sumOf { units.optInt(it, 0) }
        is JSONArray -> units.length()
        else -> 0
    }

    /** `/fleets`: our ships, standing in `fleets[].units` plus under way in `fleetMoves[].units` (a moving ship leaves the first list). */
    fun ships(body: String, myId: Long): Int {
        val o = JSONObject(body)
        var n = 0
        for (list in listOf("fleets", "fleetMoves")) {
            val a = o.optJSONArray(list) ?: continue
            for (i in 0 until a.length()) {
                val f = a.optJSONObject(i) ?: continue
                if (f.has("companyId") && f.optLong("companyId") != myId) continue
                n += unitCount(f.opt("units"))
            }
        }
        return n
    }

    /** `/records` `firsts[]` that are ours: (big, small) by the world's kind. Null while the worlds are not known. */
    fun firsts(body: String, myId: Long, bodies: Map<String, BodyScore>): Pair<Int, Int>? {
        if (bodies.isEmpty()) return null
        val a = JSONObject(body).optJSONArray("firsts") ?: return null
        var big = 0
        var small = 0
        for (i in 0 until a.length()) {
            val f = a.optJSONObject(i) ?: continue
            if (f.optLong("companyId") != myId) continue
            val b = bodies[f.optString("bodyId")] ?: continue
            when {
                b.type == "planet" || b.type == "dwarf" || (b.type == "moon" && !b.minor) -> big++
                b.type == "moon" || b.type == "asteroid" -> small++
            }
        }
        return big to small
    }

    /** Adds [updates] to the saved counts (a key not mentioned keeps its old value); returns the new JSON. */
    fun merge(stateJson: String?, updates: Map<String, Number>): String {
        val o = runCatching { JSONObject(stateJson ?: "") }.getOrNull() ?: JSONObject()
        for ((k, v) in updates) o.put(k, v)
        return o.toString()
    }

    private fun n(v: Number) = String.format(java.util.Locale.ROOT, "%,d", v.toLong())

    /** One shown line: label, "count unit x weight" and the points. */
    data class Line(val label: String, val detail: String, val points: Long?)

    /** The lines for the panel (null points = not read yet), then the sum of the known ones. */
    fun lines(stateJson: String?): List<Line> {
        val o = runCatching { JSONObject(stateJson ?: "") }.getOrNull() ?: JSONObject()
        val out = mutableListOf<Line>()
        for (p in PARTS) {
            if (!o.has(p.key)) { out += Line(p.label, "not read yet", null); continue }
            val c = o.optInt(p.key)
            out += Line(p.label, "${n(c)} ${p.unit} x ${p.weight}", c.toLong() * p.weight)
        }
        out += if (o.has(SURVEY)) Line("Survey levels", "${n(o.optInt("surveyLevels"))} levels, by each world's science \u00F7 5", Math.round(o.optDouble(SURVEY)))
        else Line("Survey levels", "not read yet", null)
        return out
    }

    fun total(lines: List<Line>): Long? = if (lines.any { it.points == null }) null else lines.sumOf { it.points!! }
}
