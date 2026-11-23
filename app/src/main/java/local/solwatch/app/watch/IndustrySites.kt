package local.solwatch.app.watch

import org.json.JSONObject

/**
 * `/industry/flows` `sites[]` row: `{siteId, placeId, kind (mine, refinery, factory), goodId, nominalPerDay, outputPerDay,
 * inputsPerDay, upkeepPerDay, heldBy, limitingGood}`. `heldBy` names what the game says limits a site; it is NOT proof the
 * site stopped, and it is not always the true reason (see [SiteWatcher]).
 */
data class SiteLine(
    val siteId: Long,
    val placeId: String,
    val kind: String,
    val goodId: String,
    val nominal: Double,
    val output: Double,
    val heldBy: String,
    val limitingGood: String,
)

object SitesParse {
    fun sites(body: String): List<SiteLine> {
        val arr = JSONObject(body).optJSONArray("sites") ?: return emptyList()
        val out = ArrayList<SiteLine>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            if (!m.has("siteId") || m.isNull("siteId")) continue
            out += SiteLine(
                m.optLong("siteId"), text(m, "placeId"), text(m, "kind"), text(m, "goodId"),
                num(m, "nominalPerDay"), num(m, "outputPerDay"), text(m, "heldBy"), text(m, "limitingGood"),
            )
        }
        return out
    }

    private fun text(m: JSONObject, k: String): String = if (m.has(k) && !m.isNull(k)) m.optString(k, "").let { if (it == "null") "" else it } else ""
    private fun num(m: JSONObject, k: String): Double = if (m.has(k) && !m.isNull(k)) m.optDouble(k, 0.0).let { if (it.isNaN()) 0.0 else it } else 0.0
}

object CrewParse {
    /** Our places' crew from `/company` `sustainment[]` (`{placeId, crew, needed}`): place to (crew, needed). Rows without both numbers are skipped. */
    fun byPlace(body: String): Map<String, Pair<Double, Double>> {
        val arr = JSONObject(body).optJSONArray("sustainment") ?: return emptyMap()
        val out = HashMap<String, Pair<Double, Double>>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val place = if (m.isNull("placeId")) "" else m.optString("placeId", "")
            val crew = m.opt("crew")
            val needed = m.opt("needed")
            if (place.isEmpty() || crew !is Number || needed !is Number) continue
            out[place] = crew.toDouble() to needed.toDouble()
        }
        return out
    }
}

/**
 * Production sites that are held up. Pure logic, ported from the old bridge's stall rules (read, not run), with the reason
 * always stated together with the evidence:
 *  - `heldBy` of "paused" or "keepLimit" is ignored (a site we parked, or full at our own limit); so is a site "held by staffing"
 *    whose own good is at our keep limit: the game labels that "staffing" when the real cause is the limit;
 *  - a site making nothing is STOPPED, one still making something is SLOWED, and a slowed site counts only below
 *    [slowBelowPercent] of its nominal output;
 *  - a stall must hold on two reads in a row before it is announced, and the same stopped site is not announced again within
 *    [repeatMs]; a slowed site is announced again only when [worseByPoints] worse, or after it has run above the bar for [recoveryMs];
 *  - the first look records and says nothing;
 *  - sites stopping at the same place in the same read are ONE alert, grouped by reason.
 * Reasons: out of an input (with its stock), cannot pay upkeep, crew short (with the numbers), or, when the game says "staffing"
 * but crew is not short, said so plainly ("possibly a hazard hit or a walkout"): the game also uses that label for those.
 * Not checked in this version (their data is not read yet): hazard-hit outposts and Clear Sky walkouts, and the Earth-region
 * upkeep special case of the old bridge. Crew is as of the last `/company` read.
 */
class SiteWatcher(
    private val repeatMs: Long = 6 * 3_600_000L,
    private val slowBelowPercent: Double = 90.0,
    private val worseByPoints: Double = 10.0,
    private val recoveryMs: Long = 24 * 3_600_000L,
    private val keepSlack: Double = 0.01,
) {
    private class Posted(var pct: Double?, var okSince: Long?)

    private val stalls = LinkedHashMap<Long, Pair<String, Int>>() // siteId -> (reason, reads in a row)
    private val announced = LinkedHashMap<String, Long>() // "siteId|state" -> when
    private val slow = LinkedHashMap<Long, Posted>()
    private var seeded = false

    fun update(
        sites: List<SiteLine>,
        keeps: Map<String, Double>,
        stockQty: Map<String, Double>,
        crew: Map<String, Pair<Double, Double>>?,
        goodNames: Map<String, String>,
        placeNames: Map<String, String>,
        clock: GameClock?,
        nowMs: Long,
    ): List<Alert> {
        if (clock == null) return emptyList()
        val first = !seeded
        val gameNow = clock.gameDayAt(nowMs)
        val newStalls = LinkedHashMap<Long, Pair<String, Int>>()
        val slowNow = HashSet<Long>()
        val groups = LinkedHashMap<Pair<String, String>, LinkedHashMap<String, MutableList<String>>>()
        val groupIds = HashMap<Pair<String, String>, MutableList<Long>>()

        fun name(g: String) = goodNames[g] ?: g.replace('_', ' ').replaceFirstChar { it.uppercase() }
        fun atKeepLimit(s: SiteLine): Boolean {
            val limit = keeps["${s.placeId}|${s.goodId}"] ?: return false
            return (stockQty["${s.placeId}|${s.goodId}"] ?: 0.0) >= limit - keepSlack
        }

        for (s in sites) {
            val held = s.heldBy
            if (held.isEmpty() || held in IGNORED) continue
            if (held == "staffing" && atKeepLimit(s)) continue // the game says staffing, the real cause is our keep limit
            val state = if (s.output > 0) "slowed" else "stopped"
            val reason = "$held/$state"
            val (oldReason, seenBefore) = stalls[s.siteId] ?: (null to 0)
            val seen = if (oldReason == reason) seenBefore + 1 else 1
            newStalls[s.siteId] = reason to seen
            val announceKey = "${s.siteId}|$state"
            var pct: Double? = null
            if (state == "slowed") {
                pct = if (s.nominal > 0) 100 * s.output / s.nominal else null
                if (pct != null && pct >= slowBelowPercent) continue // hardly slowed
                slowNow += s.siteId
                val posted = slow[s.siteId]
                if (first) {
                    slow.getOrPut(s.siteId) { Posted(pct, null) }
                    continue
                }
                val worse = posted != null && pct != null && posted.pct != null && pct <= posted.pct!! - worseByPoints
                if (seen < 2 || (posted != null && !worse)) continue
                slow[s.siteId] = Posted(pct, null)
            }
            if (first) {
                announced[announceKey] = nowMs
                continue
            }
            val recently = nowMs - (announced[announceKey] ?: Long.MIN_VALUE / 2) < repeatMs
            if (state == "slowed" || (seen == 2 && !recently)) {
                announced[announceKey] = nowMs
                val why = whyText(s, state, crew, stockQty, ::name)
                val share = if (pct != null) ", ${"%.0f".format(java.util.Locale.ROOT, pct)}%" else ""
                val what = "${s.kind} (${name(s.goodId)}$share)"
                val gk = s.placeId to state
                groups.getOrPut(gk) { LinkedHashMap() }.getOrPut(why) { ArrayList() }.add(what)
                groupIds.getOrPut(gk) { ArrayList() }.add(s.siteId)
            }
        }

        // a slowed site that has run above the bar (or stopped being held) long enough may be announced again
        val iter = slow.entries.iterator()
        while (iter.hasNext()) {
            val (id, p) = iter.next()
            if (id in slowNow) p.okSince = null
            else if (p.okSince == null) p.okSince = nowMs
            else if (nowMs - p.okSince!! >= recoveryMs) iter.remove()
        }
        announced.entries.removeAll { nowMs - it.value > repeatMs * 2 }
        stalls.clear()
        stalls.putAll(newStalls)
        seeded = true

        val out = ArrayList<Alert>()
        for ((gk, reasons) in groups) {
            val (place, state) = gk
            val where = placeText(place, placeNames)
            val total = reasons.values.sumOf { it.size }
            val title = if (total == 1) "${reasons.values.first().first().replaceFirstChar { c -> c.uppercase() }} $state at $where" else "$total sites $state at $where"
            val text = reasons.entries.joinToString("\n") { (why, list) -> "• ${why.replaceFirstChar { c -> c.uppercase() }}: ${list.joinToString(", ")}" }
            val ids = groupIds.getValue(gk).sorted().joinToString(",")
            out += Alert(
                if (state == "stopped") "site_stopped" else "site_slowed", if (state == "stopped") Priority.NORMAL else Priority.LOW,
                title, text, gameNow, nowMs, "sites:$place:$state:$ids:${nowMs / 3_600_000L}", "/industry/flows", "Industry",
            )
        }
        return out
    }

    private fun whyText(s: SiteLine, state: String, crew: Map<String, Pair<Double, Double>>?, stockQty: Map<String, Double>, name: (String) -> String): String = when (s.heldBy) {
        "input" -> {
            val limiting = if (s.limitingGood.isEmpty()) "an input" else name(s.limitingGood)
            val have = if (s.limitingGood.isEmpty()) null else stockQty["${s.placeId}|${s.limitingGood}"]
            "out of $limiting" + (have?.let { " (stock ${qty(it)})" } ?: "")
        }
        "upkeep" -> "can't pay upkeep (${if (s.limitingGood.isEmpty()) "goods" else name(s.limitingGood)})"
        "staffing" -> {
            val c = crew?.get(s.placeId)
            when {
                c == null -> "the game says staffing (crew not checked)"
                c.first < c.second && state == "stopped" ->
                    "crew is short (${num(c.first)} of ${num(c.second)}), but a crew shortage only slows production, so something else is missing too"
                c.first < c.second -> "not enough crew (${num(c.first)} of ${num(c.second)})"
                else -> "the game says staffing, but crew is full (${num(c.first)} of ${num(c.second)}): possibly a hazard hit or a walkout"
            }
        }
        else -> s.heldBy
    }

    private fun qty(v: Double) = if (v >= 100) "%,.0f".format(java.util.Locale.ROOT, v) else "%,.1f".format(java.util.Locale.ROOT, v)
    private fun num(v: Double) = "%.1f".format(java.util.Locale.ROOT, v).removeSuffix(".0")

    fun snapshotJson(): String = JSONObject().put("seeded", seeded)
        .put("stalls", JSONObject().also { o -> stalls.forEach { (k, v) -> o.put(k.toString(), JSONObject().put("r", v.first).put("n", v.second)) } })
        .put("announced", JSONObject().also { o -> announced.forEach { (k, v) -> o.put(k, v) } })
        .put("slow", JSONObject().also { o -> slow.forEach { (k, v) -> o.put(k.toString(), JSONObject().put("p", v.pct ?: JSONObject.NULL).put("o", v.okSince ?: JSONObject.NULL)) } })
        .toString()

    companion object {
        private val IGNORED = setOf("paused", "keepLimit")

        /** A damaged saved state starts fresh: the next read is a first look (silent). */
        fun restore(json: String): SiteWatcher = SiteWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                val st = o.getJSONObject("stalls")
                for (k in st.keys()) st.getJSONObject(k).let { w.stalls[k.toLong()] = it.getString("r") to it.getInt("n") }
                val an = o.getJSONObject("announced")
                for (k in an.keys()) w.announced[k] = an.getLong(k)
                val sl = o.getJSONObject("slow")
                for (k in sl.keys()) sl.getJSONObject(k).let { w.slow[k.toLong()] = Posted(if (it.isNull("p")) null else it.getDouble("p"), if (it.isNull("o")) null else it.getLong("o")) }
                w.seeded = o.optBoolean("seeded")
            }.onFailure { w.stalls.clear(); w.announced.clear(); w.slow.clear(); w.seeded = false }
        }
    }
}
