package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * The rest of the old app's Company alerts, from one `/company` read (no extra download). Pure logic. Three kinds:
 *  - a facility's level went up (`facilities` map, e.g. {"hq": 13, "lab": 10});
 *  - a queued action the game says is blocked (`queues[]` with a `reason`; the research queue and the plain
 *    "Level N is being built" reasons are left out, as in the old app);
 *  - organic supplies running out at a place with crew (`sustainment[].supplies.netDaysLeft`), warned at 72, 48, 24, 12,
 *    6 and 1 real hours (d37); the last four (12 h and below) are the "soon" kind.
 * Rules: the first look only records (nothing is announced); nothing fires twice; the saved state survives a restart;
 * a refill above the first mark starts the warnings again. A damaged body or a missing clock gives no alerts.
 * Not in this version (the old app had it): the "a slot frees when pod X lands" line on a blocked launch.
 */
class CompanyWatcher(private val marksHours: List<Int> = CountdownWatcher.LEGACY_MARKS) {
    private var seeded = false
    private val levels = LinkedHashMap<String, Int>()
    /** queue id -> the reason last announced or seen. */
    private val blocked = LinkedHashMap<Long, String>()
    /** place -> index of the last supply mark handled (-1 = none). */
    private val supply = LinkedHashMap<String, Int>()

    /** Off in the app since 0.2.3d10: [SupplyOutlook] says the same with delivery knowledge. Still on by default (tests, other users of the class). */
    var supplyAlerts: Boolean = true

    fun update(body: String, placeNames: Map<String, String>, clock: GameClock?, nowMs: Long): List<Alert> {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        if (clock == null) return emptyList()
        val gameDay = clock.gameDayAt(nowMs)
        val first = !seeded
        val out = ArrayList<Alert>()

        // facility levels
        val now = LinkedHashMap<String, Int>()
        o.optJSONObject("facilities")?.let { f -> for (k in f.keys()) (f.opt(k) as? Number)?.let { now[k] = it.toInt() } }
        val up = now.filter { (k, v) -> levels[k]?.let { v > it } == true }
        if (!first && up.isNotEmpty()) {
            val lines = up.map { (k, v) -> "${nice(k)} is now level $v" }
            out += Alert(
                "facility_upgraded", Priority.NORMAL,
                if (up.size == 1) "Facility upgraded" else "${up.size} facilities upgraded",
                if (up.size == 1) lines[0] + "." else lines.joinToString("\n") { "• $it" },
                gameDay, nowMs, "fac:" + up.entries.joinToString(",") { "${it.key}=${it.value}" }, "/company", "Company",
            )
        }
        levels.clear(); levels.putAll(now)

        // blocked queued actions
        val stuck = LinkedHashMap<Long, Pair<String, JSONObject>>()
        o.optJSONArray("queues")?.let { arr ->
            for (i in 0 until arr.length()) {
                val q = arr.optJSONObject(i) ?: continue
                if (q.optString("list") == "research" || !q.has("id")) continue
                val reason = if (q.isNull("reason")) "" else q.optString("reason", "").trim()
                if (reason.isEmpty() || IGNORED_REASON.matches(reason)) continue
                stuck[q.optLong("id")] = reason to q
            }
        }
        // d27: the game writes the shortfall into the reason ("Short of 5,886 t ..."), and it shrinks a little every read; the same item with the
        // same cause (numbers ignored) is not new
        val fresh = stuck.filter { (id, rq) -> blocked[id]?.let { shape(it) } != shape(rq.first) }
        if (!first && fresh.isNotEmpty()) {
            // identical lines (three queued launches with the same cause) are listed once with a count
            val counted = LinkedHashMap<String, Int>()
            fresh.values.forEach { (reason, q) -> val l = heading(q) + reason; counted[l] = (counted[l] ?: 0) + 1 }
            val lines = counted.map { (l, n) -> if (n > 1) "$l (\u00d7$n)" else l }
            out += Alert(
                "queue_blocked", Priority.NORMAL,
                if (fresh.size == 1) "Queued action blocked" else "${fresh.size} queued actions blocked",
                if (lines.size == 1 && fresh.size == 1) lines[0] else lines.joinToString("\n") { "• $it" },
                gameDay, nowMs, "qb:" + fresh.entries.joinToString(",") { "${it.key}:${it.value.first}" }, "/company", "Company",
            )
        }
        blocked.clear(); stuck.forEach { (id, rq) -> blocked[id] = rq.first }

        // organic supplies
        val present = HashSet<String>()
        o.optJSONArray("sustainment")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val place = p.optString("placeId", "")
                val crew = p.optDouble("crew", 0.0)
                val s = p.optJSONObject("supplies")
                if (place.isEmpty() || crew <= 0.0 || s == null || s.isNull("netDaysLeft")) continue
                val days = (s.opt("netDaysLeft") as? Number)?.toDouble() ?: continue
                present += place
                val hours = days / clock.timeScale * 24.0
                val crossed = if (hours <= 0) -1 else marksHours.indexOfLast { hours <= it }
                val before = supply[place]
                if (before == null) {
                    supply[place] = crossed // first sighting: counts as seen, silently
                } else if (crossed > before) {
                    supply[place] = crossed
                    if (!first && hours > 0 && supplyAlerts) {
                        val mark = marksHours[crossed]
                        val where = placeNames[place] ?: tidy(place)
                        out += Alert(
                            if (mark <= 12) "supplies_low_soon" else "supplies_low",
                            if (mark <= 12) Priority.URGENT else Priority.NORMAL,
                            "Organic supplies low at $where",
                            "Organic supplies at $where run out in ${spoken(hours, mark)} ($mark h warning). ${crew.toInt()} crew there.",
                            gameDay, nowMs, "sup:$place:$mark", "/company", "Company",
                        )
                    }
                } else if (crossed < before) {
                    supply[place] = crossed // refilled: the warnings start again
                }
            }
        }
        supply.keys.retainAll(present)
        seeded = true
        return out
    }

    fun snapshotJson(): String = JSONObject()
        .put("seeded", seeded)
        .put("levels", JSONObject().also { j -> levels.forEach { (k, v) -> j.put(k, v) } })
        .put("blocked", JSONArray().also { a -> blocked.forEach { (id, r) -> a.put(JSONObject().put("id", id).put("reason", r)) } })
        .put("supply", JSONObject().also { j -> supply.forEach { (k, v) -> j.put(k, v) } })
        .toString()

    private fun heading(q: JSONObject): String {
        val action = q.optJSONObject("action") ?: return ""
        if (action.optString("kind") != "launch") return ""
        val req = action.optJSONObject("request")
        val name = req?.optString("name", "").orEmpty()
        val about = req?.optString("statement", "").orEmpty().ifEmpty { action.optString("label", "") }
        return "Queued launch${if (name.isEmpty()) "" else " $name"}${if (about.isEmpty()) "" else " ($about)"}: "
    }

    private fun spoken(hours: Double, mark: Int): String {
        val h = if (hours >= mark - 1.0 || hours < 1) mark.toDouble() else hours
        return when {
            hours < 1 -> "under an hour"
            h >= 48 && h % 24 == 0.0 -> "${(h / 24).toLong()} days"
            h >= 24 && h % 24 == 0.0 -> "1 day"
            else -> "about ${maxOf(1L, Math.round(h))} hours".replace("about 1 hours", "about 1 hour")
        }
    }

    /** A reason with its numbers replaced, so a shortfall that shrinks or a room count that changes does not make it a new reason. */
    private fun shape(reason: String) = reason.replace(Regex("[0-9][0-9.,]*"), "#")

    private fun nice(id: String) = id.replace('_', ' ').replaceFirstChar { it.uppercase() }
    private fun tidy(id: String) = id.replace('_', ' ').replace('/', ' ').trim().replaceFirstChar { it.uppercase() }

    companion object {
        private val IGNORED_REASON = Regex("^(Level \\d+ is being built|Your construction crews are building .*)$")

        /** A damaged saved state starts fresh: the next read is a first look (silent). */
        fun restore(json: String): CompanyWatcher = CompanyWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                val lv = o.getJSONObject("levels"); for (k in lv.keys()) w.levels[k] = lv.getInt(k)
                val bl = o.getJSONArray("blocked")
                for (i in 0 until bl.length()) bl.getJSONObject(i).let { w.blocked[it.getLong("id")] = it.getString("reason") }
                val sp = o.getJSONObject("supply"); for (k in sp.keys()) w.supply[k] = sp.getInt(k)
                w.seeded = o.optBoolean("seeded")
            }.onFailure { w.levels.clear(); w.blocked.clear(); w.supply.clear(); w.seeded = false }
        }
    }
}
