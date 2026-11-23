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

/**
 * Stock our sites use running out. Pure logic, ported from the old bridge's countdown and `IndustryWatcher` (read, not run):
 *  - a stock counts only when it is FALLING because of production use or maintenance (`consumed` or `upkeep` below zero in
 *    `/industry/flows`); one falling for any other reason, or not falling, is left alone but its warnings are kept;
 *  - hours left = quantity / use rate (1 game day = 1 real hour), warned at the marks 72, 48, 24, 12, 4 and 1 hours, once each,
 *    naming the latest mark crossed; 72 and 48 arrive as normal alerts, 24 and below as urgent (the owner, 2026-11-19);
 *  - the first look records and says nothing; a stock first seen later, already low, is announced;
 *  - warnings come back only after a real refill (at least [refillFactor] times what it had when last warned): a stock made
 *    and used at about the same rate wobbles and must not be warned again and again;
 *  - one already effectively empty (under [emptyHours] hours, or under [emptyQty] left) is not announced: the stopped-site
 *    alert covers it;
 *  - everything found in one read is grouped: one alert per place and per urgency, listing the goods.
 */
class StockWatcher(
    private val marksHours: List<Int> = CountdownWatcher.DEFAULT_MARKS,
    private val refillFactor: Double = 1.25,
    private val emptyHours: Double = 0.25,
    private val emptyQty: Double = 0.05,
) {
    private class St(var level: Int?, var amount: Double?, var episode: Int = 0)

    private val items = LinkedHashMap<String, St>()
    private var seeded = false

    /** When each good that is really being used up is predicted to run out, from the last read. Soonest first. */
    @Volatile var forecasts: List<Forecast> = emptyList()
        private set

    private class Hit(val line: StockLine, val mark: Int, val hours: Double, val reason: String, val episode: Int)

    fun update(
        stock: List<StockLine>,
        flows: Map<String, FlowLine>,
        goods: Map<String, GoodInfo>,
        placeNames: Map<String, String>,
        clock: GameClock?,
        nowMs: Long,
    ): List<Alert> {
        if (clock == null) return emptyList()
        val gameNow = clock.gameDayAt(nowMs)
        val first = !seeded
        val checked = HashSet<String>()
        val hits = ArrayList<Hit>()
        for (s in stock) {
            val key = "${s.placeId}|${s.goodId}"
            val use = flows[key]
            val consumed = use?.consumed ?: 0.0
            val upkeep = use?.upkeep ?: 0.0
            if (s.rate >= 0 || s.qty <= 0 || (consumed >= 0 && upkeep >= 0)) {
                if (key in items) checked += key // not counting down now: keep its warnings as they are
                continue
            }
            val hours = s.qty / -s.rate // 1 game day = 1 real hour
            checked += key
            val mark = check(key, hours, s.qty, first) ?: continue
            if (hours < emptyHours || s.qty < emptyQty) continue
            hits += Hit(s, mark, hours, if (upkeep < 0 && consumed >= 0) "maintenance" else "production input", items.getValue(key).episode)
        }
        items.keys.retainAll(checked)
        forecasts = stock.mapNotNull { s ->
            val use = flows["${s.placeId}|${s.goodId}"]
            val consumed = use?.consumed ?: 0.0
            val upkeep = use?.upkeep ?: 0.0
            if (s.rate >= 0 || s.qty <= 0 || (consumed >= 0 && upkeep >= 0)) return@mapNotNull null
            val h = s.qty / -s.rate
            if (h < emptyHours || s.qty < emptyQty) return@mapNotNull null
            val name = goods[s.goodId]?.name ?: s.goodId
            Forecast(nowMs + (h * 3_600_000).toLong(), "$name out at ${placeText(s.placeId, placeNames)}", "${amount(s.qty)} left, using ${amount(-s.rate)} a day")
        }.sortedBy { it.atMs }
        seeded = true
        return group(hits, goods, placeNames, gameNow, nowMs)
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
        if (rising) st.episode += 1
        st.level = level
        return if (level == null || (old != null && level >= old)) null else level
    }

    private fun group(hits: List<Hit>, goods: Map<String, GoodInfo>, placeNames: Map<String, String>, gameNow: Double, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val groups = hits.groupBy { it.line.placeId to (it.mark <= 24) }
        for ((k, list) in groups.entries.sortedBy { e -> e.value.minOf { it.hours } }) {
            val (place, soon) = k
            val where = placeText(place, placeNames)
            val sorted = list.sortedBy { it.hours }
            fun name(h: Hit) = goods[h.line.goodId]?.name ?: h.line.goodId
            val title: String
            val text: String
            if (sorted.size == 1) {
                val h = sorted[0]
                title = "${name(h)} running out at $where"
                text = "${name(h)} at $where will be gone in ${ResearchWatcher.durationText(h.hours)} (${h.mark} h warning). " +
                    "${h.reason.replaceFirstChar { it.uppercase() }}: ${amount(h.line.qty)} left, using ${amount(-h.line.rate)} a day."
            } else {
                title = "Stock running out at $where"
                text = "${sorted.size} goods are running low at $where:\n" + sorted.joinToString("\n") { h ->
                    "• ${name(h)}: out in ${ResearchWatcher.durationText(h.hours)} (${h.mark} h warning), ${amount(h.line.qty)} left"
                }
            }
            val key = "stock:$place:${if (soon) "s" else "n"}:" + sorted.sortedBy { it.line.goodId }.joinToString(",") { "${it.line.goodId}@${it.mark}#${it.episode}" }
            out += Alert(
                if (soon) "stock_running_out_soon" else "stock_running_out", if (soon) Priority.URGENT else Priority.NORMAL,
                title, text, gameNow, nowMs, key, "/industry", "Industry",
            )
        }
        return out
    }

    private fun amount(v: Double) = if (v >= 100) "%,.0f".format(java.util.Locale.ROOT, v) else "%,.1f".format(java.util.Locale.ROOT, v)

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put(
        "items",
        JSONObject().also { o ->
            items.forEach { (k, v) ->
                o.put(k, JSONObject().put("l", v.level ?: JSONObject.NULL).put("a", v.amount ?: JSONObject.NULL).put("e", v.episode))
            }
        },
    ).toString()

    companion object {
        /** A damaged saved state starts fresh: the next read is a first look (silent). */
        fun restore(json: String): StockWatcher = StockWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                val items = o.getJSONObject("items")
                for (k in items.keys()) {
                    val m = items.getJSONObject(k)
                    w.items[k] = St(if (m.isNull("l")) null else m.getInt("l"), if (m.isNull("a")) null else m.getDouble("a"), m.optInt("e", 0))
                }
                w.seeded = o.optBoolean("seeded")
            }.onFailure { w.items.clear(); w.seeded = false }
        }
    }
}
