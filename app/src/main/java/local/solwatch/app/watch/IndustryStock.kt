package local.solwatch.app.watch

import org.json.JSONObject

/**
 * `/industry/flows` `stock[]` row, rates in units a game day (negative = outflow):
 * `{placeId, goodId, ratePerDay, mined, made, consumed, upkeep, bought, sold, lost, routedIn, routedOut}`.
 * Only what "running out" needs is kept: [consumed] (production inputs) and [upkeep] (maintenance).
 */
data class FlowLine(val consumed: Double, val upkeep: Double)

object FlowsParse {
    /** "place|good" to its flow line. Rows without a place or good are skipped; a missing list gives an empty result. */
    fun stock(body: String): Map<String, FlowLine> {
        val arr = JSONObject(body).optJSONArray("stock") ?: return emptyMap()
        val out = HashMap<String, FlowLine>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val place = if (m.isNull("placeId")) "" else m.optString("placeId", "")
            val good = if (m.isNull("goodId")) "" else m.optString("goodId", "")
            if (place.isEmpty() || good.isEmpty()) continue
            out["$place|$good"] = FlowLine(num(m, "consumed"), num(m, "upkeep"))
        }
        return out
    }

    private fun num(m: JSONObject, k: String): Double = if (m.has(k) && !m.isNull(k)) m.optDouble(k, 0.0).let { if (it.isNaN()) 0.0 else it } else 0.0
}

/** Some of [goodId] on its way to [placeId], landing on game day [arriveDay]. */
data class GoodDelivery(val placeId: String, val goodId: String, val arriveDay: Double, val qty: Double, val how: String)

/**
 * What is on its way, for any good (read from `/industry`, 4 Dec 2026):
 *  - [timed]: a vehicle's current leg (`destinationId` + `arriveDay`) with the good aboard, and mass-driver shipments;
 *  - [standing]: "place|good" pairs a looping vehicle will keep serving (good aboard or loaded at another stop, and a stop at the place) whose
 *    arrival time the API does not give.
 * A stop set to "Up to target" (`upTo`) unloads only what the place is short of against its Keep stocked target, so it never counts as a delivery:
 * the good just rides round (the He-3 trap the industry advisor found at Tycho).
 */
class Inbound(val timed: List<GoodDelivery> = emptyList(), val standing: Set<String> = emptySet(), val served: Set<String> = emptySet()) {
    companion object {
        val NONE = Inbound()

        fun parse(body: String): Inbound {
            val o = runCatching { JSONObject(body) }.getOrNull() ?: return NONE
            val timed = ArrayList<GoodDelivery>()
            val standing = HashSet<String>()
            val served = HashSet<String>()
            fun str(m: JSONObject, k: String) = if (m.isNull(k)) "" else m.optString(k, "")
            o.optJSONObject("industry")?.optJSONArray("vehicles")?.let { a ->
                for (i in 0 until a.length()) {
                    val v = a.optJSONObject(i) ?: continue
                    val aboard = LinkedHashMap<String, Double>()
                    if (str(v, "cargoGoodId").isNotEmpty()) aboard[str(v, "cargoGoodId")] = v.optDouble("cargoQty", 0.0)
                    v.optJSONArray("extraCargo")?.let { ex -> for (j in 0 until ex.length()) ex.optJSONObject(j)?.let { e ->
                        if (str(e, "goodId").isNotEmpty()) aboard[str(e, "goodId")] = (aboard[str(e, "goodId")] ?: 0.0) + e.optDouble("qty", 0.0)
                    } }
                    val stops = ArrayList<Triple<String, Boolean, Set<String>>>() // place, upTo, goods loaded there
                    v.optJSONArray("stops")?.let { sa -> for (j in 0 until sa.length()) sa.optJSONObject(j)?.let { st ->
                        val loads = HashSet<String>()
                        st.optJSONObject("load")?.let { l ->
                            if (str(l, "goodId").isNotEmpty()) loads += str(l, "goodId")
                            l.optJSONArray("also")?.let { al -> for (k in 0 until al.length()) al.optJSONObject(k)?.let { if (str(it, "goodId").isNotEmpty()) loads += str(it, "goodId") } }
                        }
                        stops += Triple(str(st, "placeId"), st.optBoolean("upTo", false), loads)
                    } }
                    val dest = str(v, "destinationId")
                    val arrive = if (v.isNull("arriveDay")) Double.NaN else v.optDouble("arriveDay", Double.NaN)
                    val kind = str(v, "kind").ifEmpty { "vehicle" }.replace('_', ' ')
                    if (dest.isNotEmpty() && !arrive.isNaN() && stops.none { it.first == dest && it.second }) {
                        for ((g, q) in aboard) if (q > 0.0) timed += GoodDelivery(dest, g, arrive, q, kind)
                    }
                    val goods = aboard.keys + stops.flatMap { it.third }
                    for (g in goods) for ((place, upTo, _) in stops) {
                        if (place.isEmpty() || upTo) continue
                        val loadedElsewhere = stops.any { it.first != place && g in it.third }
                        if (g in aboard || loadedElsewhere) standing += "$place|$g"
                    }
                    // d36 item 3: a confirmed route, up-to stops included: the vehicle loads the good at another stop of its loop (or carries it)
                    // and stops at this place. A stop that only loads the good at this very place does not count for it.
                    for (g in goods) for ((place, upTo, _) in stops) {
                        if (place.isEmpty() || upTo) continue // an up-to stop here means the good can ride round (the He-3 trap)
                        if (g in aboard || stops.any { it.first != place && g in it.third }) served += "$place|$g"
                    }
                    if (dest.isNotEmpty() && stops.none { it.first == dest && it.second }) for ((g, q) in aboard) if (q > 0.0) served += "$dest|$g"
                }
            }
            o.optJSONObject("surface")?.optJSONArray("shipments")?.let { a ->
                for (i in 0 until a.length()) {
                    val sh = a.optJSONObject(i) ?: continue
                    val to = str(sh, "toId")
                    val arrive = sh.optDouble("arriveDay", Double.NaN)
                    if (to.isEmpty() || arrive.isNaN()) continue
                    sh.optJSONArray("cargo")?.let { c -> for (j in 0 until c.length()) c.optJSONObject(j)?.let {
                        if (str(it, "goodId").isNotEmpty() && it.optDouble("qty", 0.0) > 0.0) timed += GoodDelivery(to, str(it, "goodId"), arrive, it.optDouble("qty", 0.0), "mass driver")
                    } }
                }
            }
            return Inbound(timed, standing, served)
        }
    }
}

/**
 * Stock our sites use running out. Pure logic, ported from the old bridge's countdown and `IndustryWatcher` (read, not run):
 *  - a stock counts only when it is FALLING because of production use or maintenance (`consumed` or `upkeep` below zero in
 *    `/industry/flows`); one falling for any other reason, or not falling, is left alone but its warnings are kept;
 *  - hours left = quantity / use rate (1 game day = 1 real hour), warned at the marks 72, 48, 24, 12, 6 and 1 hours (d37), once each,
 *    naming the latest mark crossed; 72, 48 and 24 arrive as normal alerts, 12 and below as urgent (the owner, 2026-11-19; d37);
 *  - the first look records and says nothing; a stock first seen later, already low, is announced;
 *  - warnings come back only after a real refill (at least [refillFactor] times what it had when last warned): a stock made
 *    and used at about the same rate wobbles and must not be warned again and again;
 *  - one already effectively empty (under [emptyHours] hours, or under [emptyQty] left) is not announced: the stopped-site
 *    alert covers it;
 *  - everything found in one read is grouped: one alert per place and per urgency, listing the goods.
 */
class StockWatcher(
    private val marksHours: List<Int> = CountdownWatcher.LEGACY_MARKS,
    private val refillFactor: Double = 1.25,
    private val emptyHours: Double = 0.25,
    private val emptyQty: Double = 0.05,
) {
    /** [refills]: real refills seen since the stock last ran out (d36, item 3); [lastQuietMs]: when a "something refills it" note last went out. */
    private class St(var level: Int?, var amount: Double?, var episode: Int = 0, var refills: Int = 0, var lastQuietMs: Long = 0L)

    private val items = LinkedHashMap<String, St>()
    private var seeded = false

    /** d37: "place|good" for which the 15-minute critical warning has gone out in this run-down. */
    private val critical = LinkedHashSet<String>()

    /** When each good that is really being used up is predicted to run out, from the last read. Soonest first. */
    @Volatile var forecasts: List<Forecast> = emptyList()
        private set

    private class Hit(val line: StockLine, val mark: Int, val hours: Double, val reason: String, val episode: Int, val standing: Boolean = false, val late: String = "", val refilled: Boolean = false)

    /** What the deliveries do for a falling stock: nothing known, a late one, a route that serves it, or one that lands in time. */
    private enum class Cover { NONE, STANDING, COVERED }

    private fun cover(s: StockLine, gameNow: Double, inbound: Inbound): Pair<Cover, String> {
        val outDay = gameNow + s.qty / -s.rate
        val mine = inbound.timed.filter { it.placeId == s.placeId && it.goodId == s.goodId && it.arriveDay >= gameNow }.sortedBy { it.arriveDay }
        val inTime = mine.filter { it.arriveDay <= outDay }
        if (inTime.isNotEmpty() && inTime.sumOf { it.qty } >= -s.rate * MIN_DAYS) return Cover.COVERED to ""
        val late = if (mine.isNotEmpty() && inTime.isEmpty()) {
            val h = mine.first().arriveDay - gameNow
            " A ${mine.first().how} with ${amount(mine.first().qty)} t lands in ${ResearchWatcher.durationText(h)}, after it runs out."
        } else if (inTime.isNotEmpty()) " The delivery on the way is too small to cover ${MIN_DAYS.toInt()} days of use." else ""
        // a timed delivery that is late or too small is the whole story; only with none known does a standing route give the heads-up
        val key = "${s.placeId}|${s.goodId}"
        return (if (mine.isEmpty() && (key in inbound.standing || key in inbound.served)) Cover.STANDING else Cover.NONE) to late
    }

    fun update(
        stock: List<StockLine>,
        flows: Map<String, FlowLine>,
        goods: Map<String, GoodInfo>,
        placeNames: Map<String, String>,
        clock: GameClock?,
        nowMs: Long,
        inbound: Inbound = Inbound.NONE,
    ): List<Alert> {
        if (clock == null) return emptyList()
        val gameNow = clock.gameDayAt(nowMs)
        val first = !seeded
        val checked = HashSet<String>()
        val hits = ArrayList<Hit>()
        val critOut = ArrayList<Alert>()
        for (s in stock) {
            val key = "${s.placeId}|${s.goodId}"
            val use = flows[key]
            val consumed = use?.consumed ?: 0.0
            val upkeep = use?.upkeep ?: 0.0
            if (s.rate >= 0 || s.qty <= 0 || (consumed >= 0 && upkeep >= 0)) {
                if (key in items) checked += key // not counting down now: keep its warnings as they are
                critical -= key // no longer running down: the critical warning can come again next time
                if (s.qty <= 0 || s.qty < emptyQty) items[key]?.refills = 0 // it really ran out: refills are counted afresh
                continue
            }
            val hours = s.qty / -s.rate // 1 game day = 1 real hour
            checked += key
            // d37: the 15-minute critical warning for what would halt the place (mechanical supplies, Helium-3), once per run-down
            if (s.goodId in CRITICAL_GOODS) {
                if (hours > CRITICAL_RESET_HOURS) critical -= key
                else if (hours > 0.0 && hours <= CRITICAL_HOURS && s.qty >= emptyQty && key !in critical) {
                    critical += key
                    if (!first && cover(s, gameNow, inbound).first != Cover.COVERED) {
                        val gName = goods[s.goodId]?.name ?: s.goodId
                        val where = placeText(s.placeId, placeNames)
                        critOut += Alert(
                            "stock_critical", Priority.URGENT, "$gName runs out at $where in 15 minutes",
                            "$gName at $where runs out in about 15 minutes at the current use (${amount(s.qty)} left). Sites that need it will stop.",
                            gameNow, nowMs, "stockcrit:$key:${nowMs / 3_600_000L}", "/industry", "Industry", critical = true,
                        )
                    }
                }
            }
            val mark = check(key, hours, s.qty, first) ?: continue
            if (hours < emptyHours || s.qty < emptyQty) continue
            val (cov, late) = cover(s, gameNow, inbound)
            if (cov == Cover.COVERED) continue // a delivery lands in time and is big enough: nothing to warn about
            val st = items.getValue(key)
            // d36 item 3: an "up to target" stop can't be read as a delivery, so a stock already refilled twice is taken as served by a route:
            // only the quiet note, at most once a day, until it really hits zero
            val refilled = cov == Cover.NONE && late.isEmpty() && st.refills >= REFILLS_QUIET
            if (refilled || cov == Cover.STANDING) {
                if (nowMs - st.lastQuietMs < DAY_MS) continue
                st.lastQuietMs = nowMs
            }
            hits += Hit(s, mark, hours, if (upkeep < 0 && consumed >= 0) "maintenance" else "production input", st.episode, cov == Cover.STANDING || refilled, late, refilled)
        }
        items.keys.retainAll(checked)
        critical.retainAll(checked)
        forecasts = stock.mapNotNull { s ->
            val use = flows["${s.placeId}|${s.goodId}"]
            val consumed = use?.consumed ?: 0.0
            val upkeep = use?.upkeep ?: 0.0
            if (s.rate >= 0 || s.qty <= 0 || (consumed >= 0 && upkeep >= 0)) return@mapNotNull null
            val h = s.qty / -s.rate
            if (h < emptyHours || s.qty < emptyQty) return@mapNotNull null
            val (cov, _) = cover(s, gameNow, inbound)
            if (cov == Cover.COVERED) return@mapNotNull null
            val name = goods[s.goodId]?.name ?: s.goodId
            Forecast(nowMs + (h * 3_600_000).toLong(), "$name out at ${placeText(s.placeId, placeNames)}", "${amount(s.qty)} left, using ${amount(-s.rate)} a game day" + if (cov == Cover.STANDING) "; a route brings more" else "")
        }.sortedBy { it.atMs }
        seeded = true
        return group(hits, goods, placeNames, gameNow, nowMs) + critOut
    }

    /** The mark just crossed (the lowest one reached) or null. */
    private fun check(key: String, hours: Double, amount: Double, first: Boolean): Int? {
        val level = marksHours.filter { hours <= it }.minOrNull()
        val st = items[key]
        if (st == null) {
            items[key] = St(level, amount)
            return if (level == null || first) null else level
        }
        val old = st.level
        val rising = old != null && (level == null || level > old)
        val lastAmount = st.amount
        if (rising && lastAmount != null && amount < lastAmount * refillFactor) return null // looks further away only because the use rate dipped
        if (level != old || lastAmount == null) st.amount = amount
        if (rising) { st.episode += 1; st.refills += 1 }
        st.level = level
        if (level == null || (old != null && level >= old)) return null
        // d36 item 4: a stock draining so fast that the next smaller mark is under an hour away skips this one (the smaller one says it)
        val next = marksHours.filter { it < level }.maxOrNull()
        if (next != null && hours - next < 1.0) return null
        return level
    }

    private fun group(hits: List<Hit>, goods: Map<String, GoodInfo>, placeNames: Map<String, String>, gameNow: Double, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val groups = hits.groupBy { Triple(it.line.placeId, it.mark <= 12 && !it.standing, it.standing) }
        for ((k, list) in groups.entries.sortedBy { e -> e.value.minOf { it.hours } }) {
            val (place, soon, standing) = k
            val where = placeText(place, placeNames)
            val sorted = list.sortedBy { it.hours }
            fun name(h: Hit) = goods[h.line.goodId]?.name ?: h.line.goodId
            val title: String
            val text: String
            if (sorted.size == 1) {
                val h = sorted[0]
                title = if (standing) "${name(h)} falling at $where, a route serves it" else "${name(h)} running out at $where"
                text = "${name(h)} at $where will be gone in ${ResearchWatcher.durationText(h.hours)} (${h.mark} h warning). " +
                    "${h.reason.replaceFirstChar { it.uppercase() }}: ${amount(h.line.qty)} left, using ${amount(-h.line.rate)} a game day." +
                    (if (h.refilled) " It has been refilled before, so a route probably tops it up; this is only a heads-up until it hits zero."
                    else if (standing) " A train or other route that carries it stops here, but I cannot time it, so this is only a heads-up." else h.late)
            } else {
                title = if (standing) "Stock falling at $where, routes serve it" else "Stock running out at $where"
                text = "${sorted.size} goods are running low at $where:\n" + sorted.joinToString("\n") { h ->
                    "• ${name(h)}: out in ${ResearchWatcher.durationText(h.hours)} (${h.mark} h warning), ${amount(h.line.qty)} left"
                }
            }
            val key = "stock:$place:${if (standing) "d" else if (soon) "s" else "n"}:" + sorted.sortedBy { it.line.goodId }.joinToString(",") { "${it.line.goodId}@${it.mark}#${it.episode}" }
            out += Alert(
                if (standing) "stock_delivery_expected" else if (soon) "stock_running_out_soon" else "stock_running_out",
                if (standing) Priority.LOW else if (soon) Priority.URGENT else Priority.NORMAL,
                title, text, gameNow, nowMs, key, "/industry", "Industry",
            )
        }
        return out
    }

    private fun amount(v: Double) = when {
        v >= 100 -> "%,.0f".format(java.util.Locale.ROOT, v)
        v >= 1 -> "%,.1f".format(java.util.Locale.ROOT, v)
        v > 0 -> java.math.BigDecimal(v).round(java.math.MathContext(2)).stripTrailingZeros().toPlainString() // two significant figures: 0.13, 0.013
        else -> "0"
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put(
        "items",
        JSONObject().also { o ->
            items.forEach { (k, v) ->
                o.put(k, JSONObject().put("l", v.level ?: JSONObject.NULL).put("a", v.amount ?: JSONObject.NULL).put("e", v.episode).put("r", v.refills).put("q", v.lastQuietMs))
            }
        },
    ).put("crit", org.json.JSONArray(critical.toList())).toString()

    companion object {
        /** d37: goods whose running out halts a place: mechanical supplies (upkeep of every site) and fusion fuel. Fission fuel is [PowerWatcher]'s. */
        val CRITICAL_GOODS: Set<String> = setOf("supplies") + PowerState.FUSION_FUEL
        const val CRITICAL_HOURS = 0.25
        const val CRITICAL_RESET_HOURS = 1.0

        /** A delivery has to bring at least this many days of use to count as covering the stock. */
        const val MIN_DAYS = 3.0

        /** A stock refilled this many times since it last ran out is taken as served by a route (quiet note only). */
        const val REFILLS_QUIET = 2
        private const val DAY_MS = 24 * 3_600_000L

        /** A damaged saved state starts fresh: the next read is a first look (silent). */
        fun restore(json: String): StockWatcher = StockWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                val items = o.getJSONObject("items")
                for (k in items.keys()) {
                    val m = items.getJSONObject(k)
                    w.items[k] = St(if (m.isNull("l")) null else m.getInt("l"), if (m.isNull("a")) null else m.getDouble("a"), m.optInt("e", 0), m.optInt("r", 0), m.optLong("q", 0L))
                    // d37: the old 4 h mark became 6 h
                    w.items[k]?.let { st -> if (st.level == 4) st.level = 6 }
                }
                o.optJSONArray("crit")?.let { a -> for (i in 0 until a.length()) w.critical += a.getString(i) }
                w.seeded = o.optBoolean("seeded")
            }.onFailure { w.items.clear(); w.critical.clear(); w.seeded = false }
        }
    }
}
