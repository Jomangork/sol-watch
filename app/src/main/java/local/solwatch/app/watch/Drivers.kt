package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * d35: mass drivers. On 7 Dec 2026 Asgard's driver (id 99) launched every game day to Europa orbit from a booking the owner
 * thought was off, with no standing orders visible in the API, and took all of Asgard's mechanical supplies (`supplies`) and
 * organic supplies (`crew_supplies`): 25 sites stopped and the crew ran out. `/industry/flows` does not count driver launches,
 * so the stock warning never saw it. Everything here comes from `/industry` (`surface.drivers`, `surface.shipments`,
 * `industry.stock`, `industry.keepStocked`), which the app already reads.
 *
 * Words: a driver order's own floor is the game's "Keep" box (never called a keep limit here); a place's
 * `keepStocked` target is its "stock target"; "keep limit" stays the place's cap.
 */
data class DriverOrder(val toId: String, val goodId: String, val perDay: Double?, val keep: Double)
data class MassDriver(val id: Long, val placeId: String, val orders: List<DriverOrder>, val lastLaunchDay: Double?, val readyDay: Double?)
data class DriverShipment(val id: Long, val fromId: String, val toId: String, val cargo: Map<String, Double>, val launchDay: Double)

/** What the driver watcher needs from one `/industry` reply. */
data class DriverData(
    val drivers: List<MassDriver>,
    val shipments: List<DriverShipment>,
    /** place -> good -> stock target (`keepStocked[].targets`): a restock goal (200 days of use), not a danger line. */
    val targets: Map<String, Map<String, Double>>,
    /** place -> good -> use per game day (`keepStocked[].use`). */
    val use: Map<String, Map<String, Double>> = emptyMap(),
) {
    companion object {
        fun parse(industryBody: String): DriverData {
            val o = JSONObject(industryBody)
            val surface = o.optJSONObject("surface")
            val drivers = ArrayList<MassDriver>()
            surface?.optJSONArray("drivers")?.let { a ->
                for (i in 0 until a.length()) {
                    val d = a.optJSONObject(i) ?: continue
                    val place = d.optString("placeId", "")
                    if (place.isEmpty()) continue
                    val orders = ArrayList<DriverOrder>()
                    d.optJSONArray("orders")?.let { oa ->
                        for (j in 0 until oa.length()) {
                            val r = oa.optJSONObject(j) ?: continue
                            orders += DriverOrder(
                                r.optString("toId", ""), r.optString("goodId", ""),
                                if (r.isNull("perDay") || !r.has("perDay")) null else r.optDouble("perDay"),
                                if (r.isNull("keep")) 0.0 else r.optDouble("keep", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                            )
                        }
                    }
                    drivers += MassDriver(d.optLong("id"), place, orders, num(d, "lastLaunchDay"), num(d, "readyDay"))
                }
            }
            val ships = ArrayList<DriverShipment>()
            surface?.optJSONArray("shipments")?.let { a ->
                for (i in 0 until a.length()) {
                    val s = a.optJSONObject(i) ?: continue
                    val cargo = LinkedHashMap<String, Double>()
                    s.optJSONArray("cargo")?.let { ca ->
                        for (j in 0 until ca.length()) {
                            val c = ca.optJSONObject(j) ?: continue
                            val g = c.optString("goodId", "")
                            val q = c.optDouble("qty", 0.0)
                            if (g.isNotEmpty() && q > 0) cargo[g] = (cargo[g] ?: 0.0) + q
                        }
                    }
                    val launch = num(s, "launchDay") ?: continue
                    ships += DriverShipment(s.optLong("id"), s.optString("fromId", ""), s.optString("toId", ""), cargo, launch)
                }
            }
            val targets = HashMap<String, Map<String, Double>>()
            val use = HashMap<String, Map<String, Double>>()
            o.optJSONObject("industry")?.optJSONArray("keepStocked")?.let { a ->
                for (i in 0 until a.length()) {
                    val k = a.optJSONObject(i) ?: continue
                    val place = k.optString("placeId", "")
                    if (place.isEmpty()) continue
                    val m = HashMap<String, Double>()
                    k.optJSONArray("targets")?.let { ta ->
                        for (j in 0 until ta.length()) ta.optJSONObject(j)?.let { t -> t.optString("goodId", "").takeIf { it.isNotEmpty() }?.let { m[it] = t.optDouble("qty", 0.0) } }
                    }
                    targets[place] = m
                    val u = HashMap<String, Double>()
                    k.optJSONArray("use")?.let { ua ->
                        for (j in 0 until ua.length()) ua.optJSONObject(j)?.let { t -> t.optString("goodId", "").takeIf { it.isNotEmpty() }?.let { u[it] = t.optDouble("qty", 0.0) } }
                    }
                    use[place] = u
                }
            }
            return DriverData(drivers, ships, targets, use)
        }

        private fun num(o: JSONObject, k: String): Double? = if (!o.has(k) || o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() }
    }
}

class DriverWatcher {
    private class Run(var sig: String, var count: Int, var told: Boolean)

    private val seenShips = LinkedHashSet<Long>()
    private val runs = LinkedHashMap<Long, Run>() // driver id -> the latest run of alike launches
    private val toldNoKeep = LinkedHashSet<String>() // "driverId|goodId|toId"
    private val toldDrain = LinkedHashSet<String>() // "placeId|goodId"
    private val toldEmpty = LinkedHashSet<String>() // "placeId|goodId"
    private var seeded = false

    fun update(
        data: DriverData,
        stock: Map<String, Double>,
        crew: Map<String, Pair<Double, Double>>?,
        goodNames: Map<String, String>,
        placeNames: Map<String, String>,
        clock: GameClock?,
        nowMs: Long,
    ): List<Alert> {
        if (clock == null) return emptyList()
        val first = !seeded
        val gameNow = clock.gameDayAt(nowMs)
        val out = ArrayList<Alert>()
        fun good(g: String) = goodNames[g] ?: GameText.tidy(g)
        fun place(p: String) = placeNames[p] ?: GameText.tidy(p)
        fun watched(p: String, g: String) = g in CORE || data.targets[p]?.containsKey(g) == true
        fun floor(p: String, g: String) = data.targets[p]?.get(g) ?: 0.0
        fun qty(p: String, g: String) = stock["$p|$g"] ?: 0.0

        val summary = ArrayList<String>()

        // 1. Orders on a watched good with Keep 0: once each (on the first look, gathered into one summary)
        val ordersNow = HashSet<String>()
        for (d in data.drivers) for (o in d.orders) {
            if (o.goodId.isEmpty() || !watched(d.placeId, o.goodId) || o.keep > 0.0) continue
            val key = "${d.id}|${o.goodId}|${o.toId}"
            ordersNow += key
            if (!toldNoKeep.add(key)) continue
            val line = "${place(d.placeId)}'s mass driver: ${good(o.goodId)} to ${place(o.toId)} has Keep 0, so it can ship all of it" +
                floor(d.placeId, o.goodId).takeIf { it > 0 }?.let { " (stock target there ${amount(it)})" }.orEmpty() + "."
            if (first) summary += line
            else out += Alert(
                "driver_no_keep", Priority.NORMAL, "Mass driver at ${place(d.placeId)}: Keep 0 on ${good(o.goodId)}",
                "$line Set Keep on the order in the game to hold some back.", gameNow, nowMs, "driver_keep:$key", "/industry", "Industry",
            )
        }
        toldNoKeep.retainAll(ordersNow)

        // "Low" = under a day of use (24 game days; 1 game day = 1 real hour). The stock target is 200 days of use: a restock
        // goal, so a place a little under it is not in danger (live data, 7 Dec: Tycho and Pallas sit just under theirs).
        fun perDay(p: String, g: String) = data.use[p]?.get(g) ?: 0.0
        fun low(p: String, g: String) = perDay(p, g) * LOW_DAYS
        fun lasts(p: String, g: String, left: Double): String {
            val u = perDay(p, g)
            return if (left <= EMPTY) "nothing left" else if (u > 0) "${amount(left)} left, ${ResearchWatcher.durationText(left / u)} of use" else "${amount(left)} left"
        }
        // told ones come back into play once the place has refilled (to twice the low line, or a little when its use is unknown)
        fun refilled(key: String): Boolean {
            val (p, g) = key.split("|").let { it[0] to it.getOrElse(1) { "" } }
            val l = low(p, g)
            return if (l > 0) qty(p, g) >= 2 * l else qty(p, g) >= 1.0
        }
        toldEmpty.removeAll { refilled(it) }
        val drainHits = HashSet<String>()

        // 2. New launches: repeated launches that the standing orders do not explain, and a launch that emptied a place
        val byDriver = data.drivers.associateBy { it.placeId }
        val newShips = data.shipments.filter { it.id !in seenShips && it.fromId in byDriver }.sortedBy { it.launchDay }
        val runsFirst = if (first) data.shipments.filter { it.fromId in byDriver }.sortedBy { it.launchDay } else newShips
        for (s in runsFirst) {
            val d = byDriver.getValue(s.fromId)
            val explained = d.orders.isNotEmpty() && s.cargo.keys.all { g -> d.orders.any { it.goodId == g } }
            val sig = s.toId + ":" + s.cargo.keys.sorted().joinToString(",")
            val r = runs[d.id]
            if (r != null && r.sig == sig) r.count++ else runs[d.id] = Run(sig, 1, false)
            val run = runs.getValue(d.id)
            if (!explained && run.count >= 2 && !run.told) {
                run.told = true
                val what = s.cargo.keys.joinToString(", ") { good(it) }
                val times = if (first) "at least ${run.count} times" else "${run.count} times"
                val line = "${place(d.placeId)}'s mass driver has launched $times to ${place(s.toId)} ($what)" +
                    if (d.orders.isEmpty()) " with no standing orders showing" else " with goods its standing orders don't list"
                if (first) summary += "$line."
                else out += Alert(
                    "driver_repeat", Priority.NORMAL, "Mass driver at ${place(d.placeId)} still launching?",
                    "$line. Still meant? If not, stop its orders or booking in the game.", gameNow, nowMs, "driver_repeat:${d.id}:${s.id}", "/industry", "Industry",
                )
            }
        }
        if (!first) for (s in newShips) {
            val lines = ArrayList<String>()
            val hit = ArrayList<String>()
            var allEmpty = true
            for ((g, sent) in s.cargo) {
                if (!watched(s.fromId, g)) continue
                val left = qty(s.fromId, g)
                val empty = left <= EMPTY
                if (!empty && !(left < low(s.fromId, g))) continue
                val key = "${s.fromId}|$g|" + if (empty) "0" else "l" // running low and reaching nothing are told apart
                if (!toldEmpty.add(key)) continue
                if (!empty) allEmpty = false
                hit += good(g)
                lines += "${good(g)}: took ${amount(sent)}, ${lasts(s.fromId, g, left)}." + effect(g, s.fromId, crew)
            }
            if (lines.isEmpty()) continue
            val where = place(s.fromId)
            out += Alert(
                "driver_emptied", Priority.URGENT,
                (if (allEmpty) "Mass driver emptied " else "Mass driver left little ") + hit.joinToString(", ") + " at $where",
                "The launch to ${place(s.toId)}:\n" + lines.joinToString("\n") { "• $it" },
                gameNow, nowMs, "driver_empty:${s.fromId}:${s.id}", "/industry", "Industry",
            )
        }
        seenShips.clear()
        data.shipments.forEach { seenShips += it.id }

        // 3. The next launch would leave a watched good with under a day of use, or none: one alert per driver
        for (d in data.drivers) {
            val last = d.lastLaunchDay ?: continue
            val mine = data.shipments.filter { it.fromId == d.placeId }.sortedBy { it.launchDay }
            val gap = if (mine.size >= 2) (mine[mine.size - 1].launchDay - mine[mine.size - 2].launchDay).coerceIn(0.2, 10.0) else 1.0
            if (gameNow - last > 3 * gap) continue // idle: no launch for a while
            val next = d.readyDay?.takeIf { it > gameNow } ?: (last + gap)
            if (next > gameNow + 1.5 || next < gameNow - 0.25) continue
            val lastCargo = mine.lastOrNull()?.cargo.orEmpty()
            val goodsHere = (lastCargo.keys + d.orders.map { it.goodId }).filter { it.isNotEmpty() && watched(d.placeId, it) }.toSet()
            val lines = ArrayList<String>()
            val hit = ArrayList<String>()
            var anyKeep = false
            for (g in goodsHere) {
                val have = qty(d.placeId, g)
                val ordered = d.orders.filter { it.goodId == g }
                val keep = ordered.maxOfOrNull { it.keep } ?: 0.0
                val take = maxOf(lastCargo[g] ?: 0.0, ordered.sumOf { (it.perDay ?: 0.0) * gap }, if (ordered.any { it.perDay == null }) have else 0.0)
                if (take <= 0.0 || have <= EMPTY) continue
                val after = if (have <= keep) have else maxOf(keep, have - take)
                val hits = after < have - EMPTY && (after <= EMPTY || after < low(d.placeId, g))
                if (!hits) continue
                val key = "${d.placeId}|$g|" + if (after <= EMPTY) "0" else "l"
                drainHits += key
                if (!toldDrain.add(key)) continue
                if (keep > 0) anyKeep = true
                hit += good(g)
                lines += "${good(g)}: would take about ${amount(have - after)} of ${amount(have)}, ${lasts(d.placeId, g, after)}" +
                    (if (keep > 0) " (its order keeps back ${amount(keep)})." else ".") + effect(g, d.placeId, crew)
            }
            if (lines.isEmpty()) continue
            val where = place(d.placeId)
            val toText = mine.lastOrNull()?.toId?.let { " to ${place(it)}" } ?: d.orders.firstOrNull()?.toId?.let { " to ${place(it)}" }.orEmpty()
            // d36 (ready, 7 Dec): a booking does not show in the API (Asgard: no orders, no ready time, before and after the owner
            // stopped it), so for a driver with no standing orders the next launch is only a guess from the last ones: say so.
            val booked = d.orders.isEmpty()
            val due = next <= gameNow
            val whenText = if (due) "was due to launch again ${ResearchWatcher.durationText(gameNow - next)} ago$toText"
            else "launches again in ${ResearchWatcher.durationText(next - gameNow)}$toText"
            val lead = when {
                booked && due -> "$where's mass driver $whenText, going by its last launches (a booking doesn't show in the game's data). If you stopped the booking, ignore this."
                booked -> "If its booking is still on, $where's mass driver $whenText, going by its last launches (a booking doesn't show in the game's data)."
                else -> "$where's mass driver $whenText."
            }
            out += Alert(
                "driver_will_drain", Priority.URGENT, (if (booked) "Mass driver may drain " else "Mass driver about to drain ") + "${hit.joinToString(", ")} at $where",
                lead + (if (anyKeep) "" else " Nothing is kept back (Keep 0 or no standing order).") +
                    "\n" + lines.joinToString("\n") { "• $it" },
                gameNow, nowMs, "driver_drain:${d.id}:${"%.2f".format(java.util.Locale.ROOT, next)}", "/industry", "Industry",
            )
        }
        // a drain warning comes back only when the next launch no longer threatens the place and it has refilled
        toldDrain.removeAll { it !in drainHits && refilled(it) }
        if (first && summary.isNotEmpty()) out += Alert(
            "driver_setup", Priority.NORMAL, "Mass drivers that can empty a place",
            summary.joinToString("\n") { "• $it" } + "\nSet Keep on those orders in the game to hold some back. Sol Watch now warns before a launch would leave a place with under a day of mechanical supplies, organic supplies or fuel.",
            gameNow, nowMs, "driver_setup", "/industry", "Industry",
        )
        seeded = true
        return out
    }

    private fun effect(g: String, p: String, crew: Map<String, Pair<Double, Double>>?): String = when (g) {
        "supplies" -> " Every site there uses mechanical supplies for upkeep and stops without them, the plant that makes them too, so the place can't restart by itself."
        "crew_supplies" -> (crew?.get(p)?.first?.takeIf { it > 0 }?.let { " The ${it.toInt()} crew there" } ?: " The crew there") +
            " ration for 2 real days once they run out, then start to die (settlers leave)."
        "nuclear_fuel" -> " The fission plants there burn it; without it their power fails."
        else -> ""
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded)
        .put("ships", JSONArray(seenShips.toList()))
        .put("runs", JSONObject().also { o -> runs.forEach { (k, v) -> o.put(k.toString(), JSONObject().put("s", v.sig).put("n", v.count).put("t", v.told)) } })
        .put("noKeep", JSONArray(toldNoKeep.toList()))
        .put("drain", JSONArray(toldDrain.toList()))
        .put("empty", JSONArray(toldEmpty.toList()))
        .toString()

    companion object {
        /** Goods a place cannot do without: mechanical supplies (upkeep), organic supplies (crew), nuclear fuel (power). */
        val CORE = setOf("supplies", "crew_supplies", "nuclear_fuel")
        const val EMPTY = 0.05
        /** Under this many game days of use (real hours) left counts as low. */
        const val LOW_DAYS = 24.0

        fun amount(v: Double): String = if (v >= 100) "%,.0f".format(java.util.Locale.ROOT, v) else "%,.1f".format(java.util.Locale.ROOT, v).removeSuffix(".0")

        /** A damaged saved state starts fresh: the next read is a first look. */
        fun restore(json: String): DriverWatcher = DriverWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                o.optJSONArray("ships")?.let { a -> for (i in 0 until a.length()) w.seenShips += a.getLong(i) }
                o.optJSONObject("runs")?.let { r -> for (k in r.keys()) r.getJSONObject(k).let { w.runs[k.toLong()] = Run(it.getString("s"), it.getInt("n"), it.getBoolean("t")) } }
                o.optJSONArray("noKeep")?.let { a -> for (i in 0 until a.length()) w.toldNoKeep += a.getString(i) }
                o.optJSONArray("drain")?.let { a -> for (i in 0 until a.length()) w.toldDrain += a.getString(i) }
                o.optJSONArray("empty")?.let { a -> for (i in 0 until a.length()) w.toldEmpty += a.getString(i) }
                w.seeded = o.optBoolean("seeded")
            }.onFailure { w.seenShips.clear(); w.runs.clear(); w.toldNoKeep.clear(); w.toldDrain.clear(); w.toldEmpty.clear(); w.seeded = false }
        }
    }
}
