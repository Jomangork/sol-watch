package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A delivery of organic supplies on its way to a place: [qty] tonnes landing on game day [arriveDay]. */
data class Delivery(val placeId: String, val arriveDay: Double, val qty: Double, val how: String)

/**
 * Where organic supplies on the way can be seen (all read live, 3 Dec 2026):
 *  - pods: `/craft` missions (preparing or transit) with `cargo.crew_supplies`, to `siteId` (or `destinationId` when no site, e.g. LEO);
 *    a crew pod that carries its own supplies counts;
 *  - vehicles: `/industry` `industry.vehicles[]` with a `destinationId` and `arriveDay`; cargo in `cargoGoodId`/`cargoQty` and `extraCargo[]`
 *    (seen: surface trains; freighters, tugs and the other surface vehicles use the same list, not yet seen carrying supplies);
 *  - mass drivers: `/industry` `surface.shipments[]` (`toId`, `arriveDay`, `cargo[]`).
 * Local production is already part of `/company` `sustainment[].supplies.netDaysLeft`.
 */
private fun t(x: Double): String = String.format(Locale.ROOT, "%.0f", x)

object SupplyDeliveries {
    const val GOODS = "crew_supplies"
    private val FLYING = setOf("preparing", "transit")

    fun fromCraft(missions: List<CraftMission>, myId: Long?): List<Delivery> {
        if (myId == null) return emptyList()
        return missions.filter { it.companyId == myId && it.status in FLYING && it.suppliesQty > 0.0 && !it.arriveDay.isNaN() }
            .map { Delivery(it.siteId.ifEmpty { it.destinationId }, it.arriveDay, it.suppliesQty, "pod") }
            .filter { it.placeId.isNotEmpty() }
    }

    fun fromIndustry(body: String): List<Delivery> {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Delivery>()
        o.optJSONObject("industry")?.optJSONArray("vehicles")?.let { a ->
            for (i in 0 until a.length()) {
                val v = a.optJSONObject(i) ?: continue
                val dest = if (v.isNull("destinationId")) "" else v.optString("destinationId", "")
                val arrive = if (v.isNull("arriveDay")) Double.NaN else v.optDouble("arriveDay", Double.NaN)
                if (dest.isEmpty() || arrive.isNaN()) continue
                var qty = 0.0
                if (v.optString("cargoGoodId") == GOODS) qty += v.optDouble("cargoQty", 0.0)
                v.optJSONArray("extraCargo")?.let { ex -> for (j in 0 until ex.length()) ex.optJSONObject(j)?.let { if (it.optString("goodId") == GOODS) qty += it.optDouble("qty", 0.0) } }
                if (qty > 0.0) out += Delivery(dest, arrive, qty, v.optString("kind", "vehicle").replace('_', ' '))
            }
        }
        o.optJSONObject("surface")?.optJSONArray("shipments")?.let { a ->
            for (i in 0 until a.length()) {
                val s = a.optJSONObject(i) ?: continue
                val to = s.optString("toId", "")
                val arrive = s.optDouble("arriveDay", Double.NaN)
                if (to.isEmpty() || arrive.isNaN()) continue
                var qty = 0.0
                s.optJSONArray("cargo")?.let { c -> for (j in 0 until c.length()) c.optJSONObject(j)?.let { if (it.optString("goodId") == GOODS) qty += it.optDouble("qty", 0.0) } }
                if (qty > 0.0) out += Delivery(to, arrive, qty, "mass driver")
            }
        }
        return out
    }

    /**
     * Standing routes that carry organic supplies: place id to the ids of vehicles with a stop that loads `crew_supplies` (alone or among
     * `also`) and a stop at that place. Their timing is not known (a looping vehicle's next arrival is not in the API), so they only ever
     * add a hint to a warning; they are never counted as a delivery. Seen 3 Dec 2026: a surface train loading 100 t at one place.
     */
    fun standingCarriers(industryBody: String): Map<String, List<Long>> {
        val a = runCatching { JSONObject(industryBody).optJSONObject("industry")?.optJSONArray("vehicles") }.getOrNull() ?: return emptyMap()
        val out = HashMap<String, MutableList<Long>>()
        for (i in 0 until a.length()) {
            val v = a.optJSONObject(i) ?: continue
            val stops = v.optJSONArray("stops") ?: continue
            var carries = false
            val places = ArrayList<String>()
            for (j in 0 until stops.length()) {
                val st = stops.optJSONObject(j) ?: continue
                places += st.optString("placeId", "")
                val load = st.optJSONObject("load") ?: continue
                if (load.optString("goodId") == GOODS) carries = true
                load.optJSONArray("also")?.let { al -> for (k in 0 until al.length()) if (al.optJSONObject(k)?.optString("goodId") == GOODS) carries = true }
            }
            if (carries) for (p in places.filter { it.isNotEmpty() }.distinct()) out.getOrPut(p) { ArrayList() } += v.optLong("id")
        }
        return out
    }

    /** Place id to real hours until its first delivery lands (deliveries already past are ignored). */
    fun arrivalHours(deliveries: List<Delivery>, clock: GameClock?, nowMs: Long): Map<String, Double> {
        if (clock == null) return emptyMap()
        val now = clock.gameDayAt(nowMs)
        return deliveries.filter { it.arriveDay >= now }.groupBy { it.placeId }
            .mapValues { (_, l) -> (l.minOf { it.arriveDay } - now) / clock.timeScale * 24.0 }
    }
}

/**
 * Organic supplies falling at a place that has crew (the owner's rules, 3 Dec 2026). From 72 hours before the stock runs out, at each mark (72, 48, 24, 12, 6, 1; d37). 72, 48 and 24 are Gentle, 12 and below Loud. Also one critical warning about 15 minutes before they run out (no delivery in time):
 *  - a delivery lands in time and brings at least [MIN_DAYS] days of use: ONE QUIET notice ("on the way");
 *  - no delivery, a delivery that lands after the stock runs out, or one too small: URGENT, with the reason.
 * Once supplies are back above the first mark the marks start again.
 * What happens at zero (crew leaving, supplies back) is [CrewRisk].
 */
class SupplyOutlook(private val store: Store? = null, private val marks: List<Int> = CountdownWatcher.LEGACY_MARKS) {
    private val crossed = HashMap<String, Int>()
    /** d37: places whose 15-minute critical warning has gone out in this run-down. */
    private val critical = HashSet<String>()

    init {
        runCatching {
            store?.loadState(STATE)?.let { s ->
                val o = JSONObject(s)
                for (k in o.keys()) crossed[k] = o.getInt(k)
            }
            store?.loadState(STATE_CRIT)?.let { s ->
                val a = org.json.JSONArray(s)
                for (i in 0 until a.length()) critical += a.getString(i)
            }
        }
    }

    fun update(companyBody: String, deliveries: List<Delivery>, placeNames: Map<String, String>, clock: GameClock?, nowMs: Long): List<Alert> {
        if (clock == null) return emptyList()
        val arr = runCatching { JSONObject(companyBody).optJSONArray("sustainment") }.getOrNull() ?: return emptyList()
        val nowDay = clock.gameDayAt(nowMs)
        val out = ArrayList<Alert>()
        val seen = HashSet<String>()
        var changed = false
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val place = p.optString("placeId", "")
            val s = p.optJSONObject("supplies")
            if (place.isEmpty() || p.optDouble("crew", 0.0) <= 0.0 || s == null) continue
            seen += place
            if (s.isNull("netDaysLeft")) { // production keeps up
                if (crossed.remove(place) != null) changed = true
                continue
            }
            val days = s.optDouble("netDaysLeft", Double.NaN)
            if (days.isNaN() || days <= 0.0) continue // at zero: CrewRisk
            val hours = days / clock.timeScale * 24.0
            // d37: the extra 15-minute critical warning (once per run-down), unless a delivery lands in time and is big enough
            if (hours > CRITICAL_RESET_HOURS) { if (critical.remove(place)) changed = true }
            else if (hours <= CRITICAL_HOURS && place !in critical) {
                critical += place
                changed = true
                val draw0 = s.optDouble("drawPerDay", 0.0)
                val outDay0 = nowDay + days
                val inTime0 = deliveries.filter { it.placeId == place && it.arriveDay >= nowDay && it.arriveDay <= outDay0 }
                if (!(inTime0.isNotEmpty() && (draw0 <= 0.0 || inTime0.sumOf { it.qty } >= draw0 * MIN_DAYS))) {
                    val where0 = placeNames[place] ?: GameText.tidy(place)
                    out += Alert(
                        "supplies_critical", Priority.URGENT, "Organic supplies run out at $where0 in 15 minutes",
                        "Organic supplies at $where0 run out in about 15 minutes and nothing lands in time. The crew will start to leave.",
                        nowDay, nowMs, "supplycrit:$place:${nowMs / 3_600_000L}", "company check", "Company", critical = true,
                    )
                }
            }
            val index = marks.indexOfLast { hours <= it }
            val before = crossed[place]
            if (index < 0) { // above the first mark again
                if (crossed.remove(place) != null) changed = true
                continue
            }
            if (before != null && index <= before) continue
            crossed[place] = index
            changed = true
            val draw = s.optDouble("drawPerDay", 0.0)
            val outDay = nowDay + days
            val mine = deliveries.filter { it.placeId == place && it.arriveDay >= nowDay }.sortedBy { it.arriveDay }
            val inTime = mine.filter { it.arriveDay <= outDay }
            val inTimeQty = inTime.sumOf { it.qty }
            val enough = draw <= 0.0 || inTimeQty >= draw * MIN_DAYS
            val where = placeNames[place] ?: GameText.tidy(place)
            val mark = marks[index]
            val left = if (hours < 1.0) "under an hour" else "about ${hours.toInt()} h"
            fun lands(d: Delivery) = (d.arriveDay - nowDay) / clock.timeScale * 24.0
            fun landsText(d: Delivery) = lands(d).let { h -> if (h < 1.0) "under an hour" else "about ${h.toInt()} h" }
            val key = "supplyflow:$place:$mark"
            if (inTime.isNotEmpty() && enough) {
                val d = inTime.first()
                out += Alert(
                    "supplies_incoming", Priority.LOW, "Supplies falling at $where, delivery on the way",
                    "Organic supplies at $where run out in $left. A ${d.how} with ${t(d.qty)} t lands in ${landsText(d)}.",
                    nowDay, nowMs, key, "company check", "Company",
                )
                continue
            }
            val why = when {
                mine.isEmpty() -> "Nothing is headed there that I can see."
                inTime.isEmpty() -> "The first delivery (a ${mine.first().how}) lands in ${landsText(mine.first())}, after the supplies run out. Crew will leave in the gap."
                else -> "The delivery in time is too small: ${t(inTimeQty)} t covers under ${MIN_DAYS.toInt()} days of use."
            }
            val loud = mark <= LOUD_AT_HOURS
            out += Alert(
                if (loud) "supplies_gap" else "supplies_gap_early", if (loud) Priority.URGENT else Priority.NORMAL, "Organic supplies running out at $where",
                "Organic supplies at $where run out in $left. $why",
                nowDay, nowMs, key, "company check", "Company",
            )
        }
        if (crossed.keys.retainAll(seen)) changed = true
        if (critical.retainAll(seen)) changed = true
        if (changed) runCatching {
            store?.saveState(STATE, JSONObject().also { o -> crossed.forEach { (k, v) -> o.put(k, v) } }.toString())
            store?.saveState(STATE_CRIT, org.json.JSONArray(critical.toList()).toString())
        }
        return out
    }

    companion object {
        const val STATE = "supply_outlook"
        const val STATE_CRIT = "supply_outlook_crit"

        /** Marks at or below this many hours are Loud; the earlier ones are Gentle (d37). */
        const val LOUD_AT_HOURS = 12
        const val CRITICAL_HOURS = 0.25
        const val CRITICAL_RESET_HOURS = 1.0

        /** A delivery has to bring at least this many days of use (game days) to count as covering the place. */
        const val MIN_DAYS = 3.0

        /**
         * The places that are in a supplies gap right now, for the "Needs attention" card: crew there, supplies run out within the first mark
         * (72 hours), and no delivery that lands in time brings enough. Same test as the [supplies_gap] alert, without the memory of marks.
         */
        fun gapLines(
            companyBody: String, deliveries: List<Delivery>, placeNames: Map<String, String>, clock: GameClock?, nowMs: Long,
            standing: Map<String, List<Long>> = emptyMap(), firstMarkHours: Int = CountdownWatcher.LEGACY_MARKS.first(),
        ): List<AttentionLine> {
            if (clock == null) return emptyList()
            val arr = runCatching { JSONObject(companyBody).optJSONArray("sustainment") }.getOrNull() ?: return emptyList()
            val nowDay = clock.gameDayAt(nowMs)
            val out = ArrayList<AttentionLine>()
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val place = p.optString("placeId", "")
                val s = p.optJSONObject("supplies")
                if (place.isEmpty() || p.optDouble("crew", 0.0) <= 0.0 || s == null || s.isNull("netDaysLeft")) continue
                val days = s.optDouble("netDaysLeft", Double.NaN)
                if (days.isNaN() || days <= 0.0) continue // at zero: the crew lines
                val hours = days / clock.timeScale * 24.0
                if (hours > firstMarkHours) continue
                val draw = s.optDouble("drawPerDay", 0.0)
                val outDay = nowDay + days
                val mine = deliveries.filter { it.placeId == place && it.arriveDay >= nowDay }.sortedBy { it.arriveDay }
                val inTime = mine.filter { it.arriveDay <= outDay }
                if (inTime.isNotEmpty() && (draw <= 0.0 || inTime.sumOf { it.qty } >= draw * MIN_DAYS)) continue
                val where = placeNames[place] ?: GameText.tidy(place)
                val left = if (hours < 1.0) "under an hour" else "about ${hours.toInt()} h"
                val why = when {
                    mine.isEmpty() -> "Nothing is headed there that I can see."
                    inTime.isEmpty() -> "The first delivery lands after the supplies run out."
                    else -> "The delivery in time is too small."
                }
                val hint = standing[place]?.let { " A standing route carries organic supplies there, but I cannot time it." } ?: ""
                out += AttentionLine("gap", "Organic supplies running out at $where", "Out in $left. $why$hint")
            }
            return out
        }
    }
}
