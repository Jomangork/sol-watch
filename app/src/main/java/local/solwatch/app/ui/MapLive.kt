package local.solwatch.app.ui

import org.json.JSONArray
import org.json.JSONObject

/**
 * DEV BUILD ONLY. Turns the game's own replies into the `live` object the map page takes in `SolMap.update(live)`
 * (field names and sizes: the map chat's README, "Data contract for update(live)", stage 12). Pure logic, no network, no key.
 * With [trim] the replies are cut to the fields the page reads (battle `passes` and fleet `yards` dropped, `/craft/map` cut to the mission
 * fields); without it the arrays go through whole, so the two sizes can be timed.
 */
object MapLive {
    /** Read these (in order). The first six are needed; the last three only add the "Other assets" and towed-rock layers. */
    val REQUIRED = listOf("/clock", "/me", "/craft", "/craft/map", "/fleets/map", "/companies")
    val OPTIONAL = listOf("/mining/bodies", "/defense", "/factions", "/research")

    class Built(val ourId: Long, val clockJson: String, val liveJson: String)

    private val MISSION = listOf("id", "companyId", "name", "status", "originId", "destinationId", "segmentId", "launchDay", "arriveDay", "endDay", "payloadId", "launchRegion")
    private val COMPANY = listOf("id", "name", "color", "kind", "allianceId")
    private val MOVE = listOf("id", "companyId", "fromId", "toId", "units", "departDay", "arriveDay")
    private val BUILD = listOf("id", "companyId", "unitId", "count", "placeId", "startDay", "readyDay", "waiting")
    private val WRECK = listOf("id", "placeId", "unitId", "ownerId", "wreckedDay", "expiresDay")
    private val FLEET = listOf("companyId", "placeId", "units", "hulks")
    private val KINDS = setOf("shipbay", "sensor")

    private fun obj(s: String?): JSONObject? = s?.let { runCatching { JSONObject(it) }.getOrNull() }
    private fun list(o: JSONObject?, key: String): JSONArray = o?.optJSONArray(key) ?: JSONArray()

    private fun pick(src: JSONObject, keys: List<String>): JSONObject {
        val o = JSONObject()
        for (k in keys) if (src.has(k)) o.put(k, src.get(k))
        return o
    }

    private fun mapped(a: JSONArray, trim: Boolean, keys: List<String>, extra: ((JSONObject, JSONObject) -> Unit)? = null, keep: (JSONObject) -> Boolean = { true }): JSONArray {
        val out = JSONArray()
        for (i in 0 until a.length()) {
            val m = a.optJSONObject(i) ?: continue
            if (!keep(m)) continue
            if (!trim) { out.put(m); continue }
            val o = pick(m, keys)
            extra?.invoke(m, o)
            out.put(o)
        }
        return out
    }

    fun telescopeLevel(techs: JSONArray): Int {
        var best = 0
        for (i in 0 until techs.length()) {
            val n = Regex("^telescope_range__(\\d+)$").find(techs.optString(i, ""))?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (n > best) best = n
        }
        return best
    }

    /** Null when `/clock` or `/me` is missing or unreadable (the map cannot start without our id and the clock). */
    fun build(replies: Map<String, String>, trim: Boolean = true): Built? {
        val clockBody = obj(replies["/clock"]) ?: return null
        val clock = clockBody.optJSONObject("clock") ?: return null
        val ourId = obj(replies["/me"])?.optLong("id", -1L) ?: return null
        if (ourId < 0) return null

        val craft = obj(replies["/craft"])
        val craftMap = obj(replies["/craft/map"])
        val fleets = obj(replies["/fleets/map"])
        val companies = obj(replies["/companies"])
        val live = JSONObject()
        live.put("gameDay", clockBody.optDouble("gameDay"))
        live.put("clock", clock)
        live.put("companies", mapped(list(companies, "companies"), trim, COMPANY))
        live.put("missions", mapped(list(craft, "missions"), trim, MISSION))
        live.put("rivalMissions", mapped(list(craftMap, "missions"), trim, MISSION, keep = { it.optLong("companyId", -1L) != ourId }))
        live.put("contacts", list(craftMap, "contacts"))
        live.put("fleets", mapped(list(fleets, "fleets"), trim, FLEET))
        live.put("fleetMoves", mapped(list(fleets, "fleetMoves"), trim, MOVE))
        live.put("unitBuilds", mapped(list(fleets, "unitBuilds"), trim, BUILD))
        live.put("battles", mapped(list(fleets, "battles"), trim, listOf("id", "day", "placeId", "attackerId", "defenderId"), extra = { src, o ->
            // the card shows "start .. end": the first pass day is the start (read before the passes are dropped)
            val passes = src.optJSONArray("passes")
            if (passes != null && passes.length() > 0) {
                var first = Double.MAX_VALUE
                for (i in 0 until passes.length()) passes.optJSONObject(i)?.takeIf { it.has("day") }?.let { first = minOf(first, it.optDouble("day")) }
                if (first != Double.MAX_VALUE) o.put("startDay", first)
            }
        }))
        live.put("wrecks", mapped(list(fleets, "wrecks"), trim, WRECK))

        // optional layers
        val mining = obj(replies["/mining/bodies"])
        val rocks = JSONArray()
        val ore = list(mining, "oreBodies")
        for (i in 0 until ore.length()) {
            val m = ore.optJSONObject(i) ?: continue
            val id = m.optString("threatId", "")
            if (id.isEmpty()) continue
            rocks.put(JSONObject().put("id", id).put("placeId", m.optString("placeId", "rock:$id")).put("name", m.optString("name", id)).put("destination", m.optString("destination", "")))
        }
        live.put("rocks", rocks)

        val stations = JSONArray()
        val st = list(companies, "stations")
        for (i in 0 until st.length()) {
            val m = st.optJSONObject(i) ?: continue
            val parts = JSONArray()
            val ps = m.optJSONArray("parts") ?: JSONArray()
            for (j in 0 until ps.length()) ps.optJSONObject(j)?.optString("kind")?.takeIf { it in KINDS }?.let { parts.put(JSONObject().put("kind", it)) }
            if (parts.length() == 0) continue
            stations.put(JSONObject().put("companyId", m.opt("companyId")).put("placeId", m.optString("placeId")).put("parts", parts))
        }
        live.put("stations", stations)

        val bases = JSONArray()
        val pb = list(obj(replies["/defense"]), "pirateBases")
        for (i in 0 until pb.length()) pb.optJSONObject(i)?.let { bases.put(pick(it, listOf("id", "placeId", "companyId"))) }
        live.put("pirateBases", bases)

        val yards = JSONArray()
        val fy = list(obj(replies["/factions"]), "factionYards")
        for (i in 0 until fy.length()) fy.optJSONObject(i)?.let { yards.put(pick(it, listOf("factionId", "placeId"))) }
        live.put("factionYards", yards)

        // Telescope level for the range rings: the highest N of "telescope_range__N" among our known techs. Left out when /research was not read (the page then says "at least").
        val techs = obj(replies["/research"])?.optJSONArray("techs")
        if (techs != null) live.put("telescopeLevel", telescopeLevel(techs))

        return Built(ourId, clock.toString(), live.toString())
    }
}
