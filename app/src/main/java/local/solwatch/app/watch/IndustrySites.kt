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
    /** d27: when each stopped group (place + sites) was last told, for the "stopped again" line (kept in memory only; a restart forgets it). */
    private val stopTold = HashMap<String, MutableList<Long>>()
    /** 0.5.1d8: the title of each repeating stop, for the one roll-up line that replaces the 3rd and later alerts. */
    private val stopTitle = HashMap<String, String>()
    private val slow = LinkedHashMap<Long, Posted>()
    /** d34: sites stopped for want of any crew that were already told once; told again only after they ran or got crew. */
    private val noCrew = LinkedHashSet<Long>()
    /** d36: sites already announced as stopped; told again only after they stopped being stopped (a changed game label is not a new stop). */
    private val told = LinkedHashSet<Long>()
    /** d36: places already announced for a power shortage -> since when no site there was power-held (null while the shortage goes on). */
    private val powerTold = LinkedHashMap<String, Long?>()
    private var migrateNoCrew = false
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
        incidents: List<HazardIncident> = emptyList(),
        hits: List<OutpostHit> = emptyList(),
        powerShare: Map<String, Double> = emptyMap(),
    ): List<Alert> {
        if (clock == null) return emptyList()
        val first = !seeded
        val gameNow = clock.gameDayAt(nowMs)
        val newStalls = LinkedHashMap<Long, Pair<String, Int>>()
        val slowNow = HashSet<Long>()
        val groups = LinkedHashMap<Pair<String, String>, LinkedHashMap<String, MutableList<String>>>()
        val groupIds = HashMap<Pair<String, String>, MutableList<Long>>()
        val noCrewNow = HashSet<Long>()
        val selfStuck = HashSet<Pair<String, String>>() // groups with a site stopped for want of mechanical supplies
        val stoppedNow = HashSet<Long>()
        val powerNow = HashSet<String>()
        val powerCands = LinkedHashMap<String, MutableList<Triple<SiteLine, String, Pair<Double?, Int>>>>() // place -> (site, state, (pct, reads))
        val active = HazardText.active(incidents, clock, nowMs)

        fun name(g: String) = goodNames[g] ?: g.replace('_', ' ').replaceFirstChar { it.uppercase() }
        fun atKeepLimit(s: SiteLine): Boolean {
            val limit = keeps["${s.placeId}|${s.goodId}"] ?: return false
            return (stockQty["${s.placeId}|${s.goodId}"] ?: 0.0) >= limit - keepSlack
        }

        fun add(s: SiteLine, state: String, pct: Double?) {
            val why = whyText(s, state, crew, stockQty, ::name, hitNote(s.placeId, hits, placeNames, clock, nowMs) ?: hazardNote(s.placeId, active, clock))
            val share = if (pct != null) ", ${"%.0f".format(java.util.Locale.ROOT, pct)}%" else ""
            val what = "${s.kind} (${name(s.goodId)}$share)"
            val gk = s.placeId to state
            groups.getOrPut(gk) { LinkedHashMap() }.getOrPut(why) { ArrayList() }.add(what)
            groupIds.getOrPut(gk) { ArrayList() }.add(s.siteId)
            if (s.heldBy == "upkeep" && s.limitingGood == "supplies" && state == "stopped") selfStuck += gk
        }

        for (s in sites) {
            val held = s.heldBy
            if (held.isEmpty() || held in IGNORED) continue
            // d7: at a place with 90% or more of its power, a power-held site is demand-limited; the place's own power alert covers real shortages
            if (held == "power" && (powerShare[s.placeId] ?: 0.0) >= 0.9) continue
            if (held == "staffing" && atKeepLimit(s)) continue // the game says staffing, the real cause is our keep limit
            val rawPct = if (s.nominal > 0) 100 * s.output / s.nominal else null
            // d7: "stopped" means making nothing at all. A site making a trickle of an inflated nominal (a refinery sized far above
            // what its neighbours use) is demand-limited, not stalled: Asgard, 24 Dec 2026, 8 of 11 "stopped" sites were producing.
            val state = if (s.output > 0) "slowed" else "stopped"
            if (state == "stopped") stoppedNow += s.siteId
            val power = held == "power"
            val reason = if (power) "power" else "$held/$state" // d36: a power-held site flips between stopped and slowed
            val (oldReason, seenBefore) = stalls[s.siteId] ?: (null to 0)
            val seen = if (oldReason == reason) seenBefore + 1 else 1
            newStalls[s.siteId] = reason to seen
            val announceKey = "${s.siteId}|$state"
            var pct: Double? = null
            if (state == "slowed") {
                pct = rawPct
                if (pct != null && pct >= slowBelowPercent) continue // hardly slowed
                if (power) {
                    powerNow += s.placeId
                    powerCands.getOrPut(s.placeId) { ArrayList() }.add(Triple(s, state, pct to seen))
                    continue
                }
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
            if (power) { // d36: once per place per shortage, decided after the loop
                powerNow += s.placeId
                powerCands.getOrPut(s.placeId) { ArrayList() }.add(Triple(s, state, null to seen))
                continue
            }
            // d34: no crew at all is the whole reason (the game runs a refinery with no crew at 0%): said once, not every 6 hours
            val crewless = held == "staffing" && state == "stopped" && (crew?.get(s.placeId)?.first ?: 1.0) <= 0.0
            if (crewless) {
                noCrewNow += s.siteId
                // d35: state saved before d34 has no list of told no-crew stops: one already stalled counts as told
                if (migrateNoCrew && s.siteId in stalls) noCrew += s.siteId
                if (first || s.siteId in noCrew) { if (first) { announced[announceKey] = nowMs; told += s.siteId }; continue }
            }
            if (first) {
                announced[announceKey] = nowMs
                if (state == "stopped") told += s.siteId
                continue
            }
            // d36: a stopped site is told once; a changed game label (input -> staffing) is not a new stop
            // d36 review: keep the 6 h guard too, so a site that flips between running and stopped (e.g. waiting on train
            // deliveries) is not re-announced at every flip
            val recently = nowMs - (announced[announceKey] ?: Long.MIN_VALUE / 2) < repeatMs
            if (state == "slowed" || (seen >= 2 && s.siteId !in told && !recently) || (crewless && seen >= 2)) {
                announced[announceKey] = nowMs
                if (state == "stopped") told += s.siteId
                add(s, state, pct)
            }
        }

        // d36: power-held sites, once per place per shortage; told again only after the place had none for [recoveryMs]
        val pit = powerTold.entries.iterator()
        while (pit.hasNext()) {
            val e = pit.next()
            if (e.key in powerNow) e.setValue(null)
            else if (e.value == null) e.setValue(nowMs)
            else if (nowMs - e.value!! >= recoveryMs) pit.remove()
        }
        for ((place, cands) in powerCands) {
            if (first) { powerTold[place] = null; continue }
            if (place in powerTold || cands.none { it.third.second >= 2 }) continue
            powerTold[place] = null
            for ((s, state, ps) in cands) add(s, state, ps.first)
        }
        told.retainAll(stoppedNow)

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
        migrateNoCrew = false
        noCrew.retainAll(noCrewNow)
        noCrew += noCrewNow.filter { id -> first || groupIds.values.any { id in it } }
        seeded = true

        val out = ArrayList<Alert>()
        for ((gk, reasons) in groups) {
            val (place, state) = gk
            val where = placeText(place, placeNames)
            val total = reasons.values.sumOf { it.size }
            val title = if (total == 1) "${reasons.values.first().first().replaceFirstChar { c -> c.uppercase() }} $state at $where" else "$total sites $state at $where"
            // d36: a single site's title already says what it is, so the body is just the reason
            val text = (if (total == 1) reasons.keys.first().replaceFirstChar { c -> c.uppercase() } + "."
            else reasons.entries.joinToString("\n") { (why, list) -> "• ${why.replaceFirstChar { c -> c.uppercase() }}: ${list.joinToString(", ")}" }) +
                // d35: mechanical supplies run the plant that makes them, so a place out of them stays stuck
                if (gk in selfStuck) "\nMechanical supplies are needed to make mechanical supplies too, so $where can't restart by itself: send some in (outpost card › Send upkeep here) or move some from another of our places." else ""
            val ids = groupIds.getValue(gk).sorted().joinToString(",")
            // d27: the same sites stopping again within a day (a place that restarts and runs dry again) is told once more, but quietly
            var again = 0
            if (state == "stopped") {
                val times = stopTold.getOrPut("$place:$ids") { ArrayList() }
                times.removeAll { nowMs - it > DAY_MS }
                again = times.size
                times += nowMs
                stopTitle["$place:$ids"] = title
                // 0.5.1d8: the 1st stop is loud, the 2nd is a quiet "again", the 3rd and later are folded into one card line (repeatLines)
                if (again >= 2) continue
            }
            out += Alert(
                if (state == "stopped") (if (again > 0) "site_stopped_again" else "site_stopped") else "site_slowed", if (state == "stopped" && again == 0) Priority.NORMAL else Priority.LOW,
                title, text + if (again > 0) "\nStopped again: ${again + 1}${if (again == 1) "nd" else if (again == 2) "rd" else "th"} time in 24 hours." else "",
                gameNow, nowMs, "sites:$place:$state:$ids:${nowMs / 3_600_000L}", "/industry/flows", "Industry",
            )
        }
        stopTold.entries.removeAll { e -> e.value.isEmpty() || nowMs - e.value.last() > DAY_MS }
        stopTitle.keys.retainAll(stopTold.keys)
        return out
    }

    /** 0.5.1d8: one amber line per site group that has stopped 3 or more times in 24 hours (its further alerts stay quiet). */
    fun repeatLines(nowMs: Long): List<AttentionLine> = stopTold.entries.filter { e ->
        e.value.count { nowMs - it <= DAY_MS } >= 3
    }.map { e ->
        val n = e.value.count { nowMs - it <= DAY_MS }
        AttentionLine("sites", "Keeps stopping: ${stopTitle[e.key] ?: "a site"}", "Stopped $n times in 24 hours. Only the first two get an alert; fix the input to stop it.", amber = true, key = "repeatstop:${e.key}", snooze = true)
    }

    private fun whyText(s: SiteLine, state: String, crew: Map<String, Pair<Double, Double>>?, stockQty: Map<String, Double>, name: (String) -> String, hazard: String? = null): String = when (s.heldBy) {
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
                c.first <= 0.0 && c.second > 0.0 -> "no crew here (${num(c.second)} needed)"
                c.first < c.second && state == "stopped" ->
                    "crew is short (${num(c.first)} here, ${num(c.second)} needed), and something else is missing too (a short crew only slows a site)"
                c.first < c.second -> "not enough crew (${num(c.first)} here, ${num(c.second)} needed)"
                hazard != null -> hazard
                // d47: the second number is what the place NEEDS (sustainment `needed`), not a capacity: "85.7 of 4" read as nonsense at Great Red Spot
                else -> "the game says staffing, but the crew is enough (${num(c.first)} here, ${num(c.second)} needed): possibly a hazard hit or a walkout"
            }
        }
        "power" -> "not enough power"
        else -> s.heldBy.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase()
    }

    /** d43: a hit on OUR outpost here that is still waiting (from `/defense` hazardDamage, kind outpost): names the cause and the time left. Null if none. */
    private fun hitNote(placeId: String, hits: List<OutpostHit>, placeNames: Map<String, String>, clock: GameClock, nowMs: Long): String? {
        val h = hits.filter { it.placeId == placeId && clock.realMsFor(it.deadlineDay) > nowMs }.minByOrNull { it.deadlineDay } ?: return null
        val left = GlanceText.left(clock.realMsFor(h.deadlineDay) - nowMs)
        return "${placeText(placeId, placeNames)}: hit by ${h.cause}, its sites make nothing for about $left more"
    }

    /** d36: the active hazard that explains a crew-full "staffing" hold at this place (only dust on Mars so far), or null. */
    private fun hazardNote(placeId: String, active: List<HazardIncident>, clock: GameClock): String? {
        val body = placeId.substringBefore('/').lowercase()
        val i = active.firstOrNull { body in HazardText.outpostBodies(it.hazardId) } ?: return null
        val end = i.endDay?.let { clock.realMsFor(it) }
        val until = end?.let { " until about " + endText(it) } ?: ""
        return if (i.hazardId == "dust") "Dust storm on ${body.replaceFirstChar { it.uppercase() }}: this outpost isn't dust-sealed, so it runs at about half output$until"
        else "${HazardText.name(i.hazardId, null)} is active here$until"
    }

    /** The end as local clock time (the phone's zone). */
    fun endText(ms: Long): String {
        return java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(java.util.Date(ms))
    }

    private fun qty(v: Double) = if (v >= 100) "%,.0f".format(java.util.Locale.ROOT, v) else "%,.1f".format(java.util.Locale.ROOT, v)
    private fun num(v: Double) = "%.1f".format(java.util.Locale.ROOT, v).removeSuffix(".0")

    fun snapshotJson(): String = JSONObject().put("seeded", seeded)
        .put("stalls", JSONObject().also { o -> stalls.forEach { (k, v) -> o.put(k.toString(), JSONObject().put("r", v.first).put("n", v.second)) } })
        .put("announced", JSONObject().also { o -> announced.forEach { (k, v) -> o.put(k, v) } })
        .put("slow", JSONObject().also { o -> slow.forEach { (k, v) -> o.put(k.toString(), JSONObject().put("p", v.pct ?: JSONObject.NULL).put("o", v.okSince ?: JSONObject.NULL)) } })
        .put("noCrew", org.json.JSONArray(noCrew.toList()))
        .put("told", org.json.JSONArray(told.toList()))
        .put("powerTold", JSONObject().also { o -> powerTold.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } })
        .toString()

    companion object {
        private const val DAY_MS = 24 * 3_600_000L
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
                o.optJSONArray("noCrew")?.let { a -> for (i in 0 until a.length()) w.noCrew += a.getLong(i) } ?: run { w.migrateNoCrew = true }
                // d36: state saved before has no told list: a site already stalled as stopped counts as told
                o.optJSONArray("told")?.let { a -> for (i in 0 until a.length()) w.told += a.getLong(i) }
                    ?: w.stalls.forEach { (id, r) -> if (r.first.endsWith("/stopped")) w.told += id }
                o.optJSONObject("powerTold")?.let { p -> for (k in p.keys()) w.powerTold[k] = if (p.isNull(k)) null else p.getLong(k) }
                w.seeded = o.optBoolean("seeded")
            }.onFailure { w.stalls.clear(); w.announced.clear(); w.slow.clear(); w.noCrew.clear(); w.told.clear(); w.powerTold.clear(); w.seeded = false }
        }
    }
}
