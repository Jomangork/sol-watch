package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/** One mission (a launched craft) from `/craft`. Statuses seen: preparing, transit, active, complete, failed, derelict. */
data class CraftMission(
    val id: Long, val companyId: Long, val name: String, val status: String, val destinationId: String,
    val launchDay: Double, val arriveDay: Double, val endDay: Double, val outcome: String, val rangeQueued: Boolean,
    val launchRegion: String,
    val payloadId: String = "",
    /** The site a crew or supplies mission is for (`siteId`, e.g. "io/outpost1"); empty when none. */
    val siteId: String = "",
    val crew: Int = 0,
    /** Tonnes of `crew_supplies` in the cargo. */
    val suppliesQty: Double = 0.0,
)

/** What `/craft` says that the watcher uses. Losses and capsules stay as raw items (capsules have never been seen). */
class CraftData(
    val missions: List<CraftMission>,
    val losses: List<JSONObject>,
    /** Missions in safe mode: missionId -> the hazard incident that caused it (null = the player did it). */
    val safeMode: Map<Long, Long?>,
    val capsules: List<JSONObject>,
)

object CraftParse {
    fun parse(body: String): CraftData {
        val o = JSONObject(body)
        val missions = ArrayList<CraftMission>()
        o.optJSONArray("missions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                if (!m.has("id") || m.isNull("id")) continue
                missions += CraftMission(
                    m.optLong("id"), m.optLong("companyId", -1), m.optString("name", "").ifEmpty { "Craft #${m.optLong("id")}" },
                    m.optString("status", ""), m.optString("destinationId", ""),
                    day(m, "launchDay"), day(m, "arriveDay"), day(m, "endDay"), m.optString("outcome", "").let { if (it == "null") "" else it },
                    m.optBoolean("rangeQueued"), m.optString("launchRegion", "").let { if (it == "null") "" else it },
                    m.optString("payloadId", "").let { if (it == "null") "" else it },
                    m.optString("siteId", "").let { if (it == "null") "" else it },
                    m.optInt("crew", 0),
                    m.optJSONObject("cargo")?.optDouble("crew_supplies", 0.0)?.takeIf { !it.isNaN() } ?: 0.0,
                )
            }
        }
        val safe = LinkedHashMap<Long, Long?>()
        o.optJSONArray("safeMode")?.let { arr ->
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                if (!s.has("missionId") || s.isNull("missionId")) continue
                safe[s.optLong("missionId")] = if (s.has("eventId") && !s.isNull("eventId")) s.optLong("eventId") else null
            }
        }
        return CraftData(missions, objects(o.optJSONArray("losses")), safe, objects(o.optJSONArray("capsules")))
    }

    private fun day(m: JSONObject, k: String): Double = if (m.has(k) && !m.isNull(k)) m.optDouble(k, Double.NaN) else Double.NaN

    private fun objects(arr: JSONArray?): List<JSONObject> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
}

/**
 * Our craft: launches, arrivals, completions, failures, safe mode, losses and escape capsules. Pure logic.
 * Rules from the old bridge:
 *  - the first look only records every craft's status (nothing is announced for what already happened);
 *  - a craft that is new later is our own launch (we made it), so it is not announced, but its arrival is still tracked;
 *  - a status change is announced: transit = launched (quiet), active = arrived, complete = completed (a craft we
 *    decommissioned ourselves is not), failed, anything else = "is now X"; a craft we abandoned (derelict) drifting on is not news;
 *  - safe mode caused by a hazard is one line per hazard ("N craft entered safe mode"), one we set ourselves is per craft;
 *  - a new loss (ids only grow) names the craft, cause, crew and value; escape capsules are announced when they appear and when they go.
 * d36: launches and completions found in one read are grouped into one alert each (see [groupPerRead]); arrivals keep their due-time read.
 * Arrivals are not polled for: [nextDueMs] says when the next craft in transit is due so the scheduler can read once just
 * after it (several arrivals within a minute share one read). A craft late past its time is looked at once a minute for a few minutes.
 */
class CraftWatcher(private val slackMs: Long = 5_000, private val retryMs: Long = 60_000, private val maxRetries: Int = 5) {
    private var seeded = false
    private val statuses = LinkedHashMap<Long, String>()
    private val arrive = HashMap<Long, Double>()
    private val queued = HashSet<Long>()
    private val safe = HashSet<Long>()
    private val safeEvents = HashSet<Long>()
    private var newestLoss = 0L
    private val capsules = LinkedHashMap<String, String>()
    private val lateChecks = HashMap<Long, Int>()
    private var lastData: List<CraftMission> = emptyList()

    fun update(data: CraftData, myCompanyId: Long?, clock: GameClock?, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val gameNow = clock?.gameDayAt(nowMs) ?: Double.NaN
        val missions = data.missions.filter { myCompanyId == null || it.companyId == myCompanyId }
        lastData = missions
        fun real(day: Double) = if (day.isNaN() || clock == null) nowMs else clock.realMsFor(day)

        if (seeded) {
            for (m in missions) {
                val old = statuses[m.id] ?: continue // new later = our own launch: say nothing
                val dest = tidy(m.destinationId)
                if (m.id in queued && !m.rangeQueued && m.status != "transit" && m.status != "failed") {
                    out += a("craft_on_pad", Priority.LOW, "Craft on the pad", "${m.name} left the queue and is on the pad${if (m.launchRegion.isNotEmpty()) " at ${tidy(m.launchRegion)}" else ""}.",
                        m.launchDay, real(m.launchDay), "craft:${m.id}:pad")
                }
                if (old == m.status || old == "derelict") continue
                val outcome = if (m.outcome.isNotEmpty()) " ${m.outcome.trimEnd('.')}." else ""
                out += when {
                    m.status == "transit" -> a("craft_launched", Priority.LOW, "Craft launched", "${m.name} launched for $dest.", m.launchDay, real(m.launchDay), "craft:${m.id}:transit")
                    m.status == "active" -> a("craft_arrived", Priority.NORMAL, "Craft arrived", "${m.name} arrived at $dest and is operating.$outcome", m.arriveDay, real(m.arriveDay), "craft:${m.id}:active")
                    m.status == "complete" && m.outcome.contains("decommission", true) -> continue // our own choice
                    m.status == "complete" -> a("craft_completed", Priority.NORMAL, "Craft mission complete", "${m.name} completed.$outcome", m.endDay, real(m.endDay), "craft:${m.id}:complete")
                    m.status == "failed" -> a("craft_failed", Priority.URGENT, "Craft failed", "${m.name} failed!$outcome", m.endDay, real(m.endDay), "craft:${m.id}:failed")
                    else -> a("craft_status", Priority.NORMAL, "Craft status changed", "${m.name} is now ${m.status} (was $old).", gameNow, nowMs, "craft:${m.id}:${m.status}")
                }
            }

            val byEvent = LinkedHashMap<Long, Int>()
            for ((missionId, event) in data.safeMode) {
                if (missionId in safe) continue
                if (event == null) {
                    val name = missions.firstOrNull { it.id == missionId }?.name ?: "Craft #$missionId"
                    out += a("craft_safe_mode", Priority.NORMAL, "Craft in safe mode", "$name entered safe mode.", gameNow, nowMs, "craft:$missionId:safe")
                } else if (event !in safeEvents) {
                    byEvent[event] = (byEvent[event] ?: 0) + 1
                }
            }
            for ((event, count) in byEvent) {
                out += a("craft_safe_mode", Priority.NORMAL, "Craft in safe mode", "$count craft entered safe mode because of a hazard.", gameNow, nowMs, "craft:safeevent:$event")
                safeEvents += event
            }

            for (l in data.losses) {
                val id = l.optLong("id", -1)
                if (id <= newestLoss) continue
                val day = if (l.has("day") && !l.isNull("day")) l.optDouble("day") else Double.NaN
                out += a(
                    "craft_lost", Priority.URGENT, "Craft lost",
                    "${l.optString("name", "A craft")}${l.optString("type", "").let { if (it.isEmpty()) "" else " ($it)" }} lost: ${l.optString("cause", "unknown cause")}. " +
                        "Crew lost ${l.optInt("crewLost", 0)}, saved ${l.optInt("crewSaved", 0)}. Value lost ${money(l.optDouble("valueLost", Double.NaN))}.",
                    day, real(day), "craft:loss:$id",
                )
            }
        }

        // capsules: an item is announced when it appears (even on the first look: crews out in space matter) and when it goes
        val nowCaps = data.capsules.associate { capsuleKey(it) to describeCapsule(it) }
        for ((k, text) in nowCaps) if (k !in capsules) {
            out += a("escape_capsule", Priority.URGENT, "Escape capsules or captives", text, gameNow, nowMs, "capsule:$k:on")
        }
        if (seeded) for ((k, text) in capsules) if (k !in nowCaps) {
            out += a("escape_capsule_gone", Priority.NORMAL, "Capsules no longer listed", "$text No longer listed (picked up, handed over or lost).", gameNow, nowMs, "capsule:$k:off")
        }
        capsules.clear()
        capsules.putAll(nowCaps)

        // remember
        for (m in missions) if (m.status == "transit" && m.arriveDay.isFinite()) {
            val late = clock != null && clock.realMsFor(m.arriveDay) + slackMs <= nowMs
            if (late) lateChecks[m.id] = (lateChecks[m.id] ?: 0) + 1 else lateChecks.remove(m.id)
        }
        lateChecks.keys.retainAll(missions.filter { it.status == "transit" }.map { it.id }.toSet())
        statuses.clear(); missions.forEach { statuses[it.id] = it.status }
        arrive.clear(); missions.forEach { if (it.arriveDay.isFinite()) arrive[it.id] = it.arriveDay }
        queued.clear(); missions.filter { it.rangeQueued }.forEach { queued += it.id }
        safe.clear(); safe.addAll(data.safeMode.keys)
        newestLoss = max(newestLoss, data.losses.maxOfOrNull { it.optLong("id", 0) } ?: 0L)
        seeded = true
        return groupPerRead(out)
    }

    /**
     * d36: launches and completions found in the same read are one alert per kind ("3 craft launched", with a line each),
     * so a busy minute is one notification. A single one keeps its own text. The kind ids stay the same.
     */
    private fun groupPerRead(alerts: List<Alert>): List<Alert> {
        val launched = alerts.filter { it.kind == "craft_launched" }
        val completed = alerts.filter { it.kind == "craft_completed" }
        if (launched.size <= 1 && completed.size <= 1) return alerts
        fun merge(list: List<Alert>, title: (Int) -> String): List<Alert> = when {
            list.size <= 1 -> list
            else -> {
                val first = list.maxByOrNull { it.realMs }!!
                listOf(first.copy(title = title(list.size), text = list.joinToString("\n") { "• ${it.text}" }, key = "group:" + list.joinToString(",") { it.key }))
            }
        }
        val groups = merge(launched) { "$it craft launched" } + merge(completed) { "$it craft missions complete" }
        // the group stands where its first member was, so the order of the rest does not change
        val out = ArrayList<Alert>()
        val placed = HashSet<String>()
        for (x in alerts) {
            if (x.kind != "craft_launched" && x.kind != "craft_completed") { out += x; continue }
            val g = groups.firstOrNull { it.kind == x.kind } ?: continue
            if (placed.add(g.kind)) out += g
        }
        return out
    }

    /**
     * When the next craft in transit is due (Unix ms): just after its arrival time. One that is already late is looked
     * at again every [retryMs] for [maxRetries] reads, then left to the slow safety read. Null when nothing is in transit.
     */
    fun nextDueMs(nowMs: Long, clock: GameClock?): Long? {
        if (clock == null) return null
        var best: Long? = null
        for (m in lastData) {
            if (m.status != "transit" || !m.arriveDay.isFinite()) continue
            val due = clock.realMsFor(m.arriveDay) + slackMs
            val at = if (due > nowMs) due else if ((lateChecks[m.id] ?: 0) <= maxRetries) nowMs + retryMs else continue
            if (best == null || at < best) best = at
        }
        return best
    }

    fun snapshotJson(): String = JSONObject()
        .put("seeded", seeded)
        .put("statuses", JSONObject().also { o -> statuses.forEach { (k, v) -> o.put(k.toString(), v) } })
        .put("arrive", JSONObject().also { o -> arrive.forEach { (k, v) -> o.put(k.toString(), v) } })
        .put("queued", JSONArray(queued.toList())).put("safe", JSONArray(safe.toList())).put("safeEvents", JSONArray(safeEvents.toList()))
        .put("newestLoss", newestLoss)
        .put("capsules", JSONObject().also { o -> capsules.forEach { (k, v) -> o.put(k, v) } }).toString()

    private fun a(kind: String, p: Priority, title: String, text: String, day: Double, realMs: Long, key: String) =
        Alert(kind, p, title, text, day, realMs, key, "/craft", "Craft")

    companion object {
        fun tidy(id: String): String = id.replace('_', ' ').replace(':', ' ').trim().replaceFirstChar { it.uppercase() }.ifEmpty { "somewhere" }

        /** Money in the game is millions of dollars. */
        fun money(millions: Double): String = if (millions.isNaN()) "unknown" else MoneyText.rate(millions)

        /** 0.5.1d3: for the "Needs you now" card. Escape capsules or captives still listed: red. Safe mode that WE set (not a hazard): amber, dismiss it for a craft kept there on purpose. */
        fun attentionLines(data: CraftData, names: Map<Long, String>): List<AttentionLine> {
            val out = ArrayList<AttentionLine>()
            for (c in data.capsules) out += AttentionLine("capsules", "Escape capsules or captives", describeCapsule(c), key = "capsule:" + capsuleKey(c))
            for ((id, event) in data.safeMode) if (event == null) {
                val name = names[id] ?: "Craft #$id"
                out += AttentionLine("safe", "$name is in safe mode", "You put it in safe mode. If you are keeping it there on purpose, dismiss this.", amber = true, key = "safe:$id")
            }
            return out
        }

        private fun capsuleKey(o: JSONObject) = if (o.has("id") && !o.isNull("id")) o.get("id").toString() else "h" + o.toString().hashCode()
        private fun describeCapsule(o: JSONObject): String {
            val where = listOf("placeId", "segmentId", "destinationId", "where").firstNotNullOfOrNull { k -> o.optString(k, "").takeIf { it.isNotEmpty() } }
            return "An escape capsule or captive crew is listed" + (where?.let { " near ${tidy(it)}" } ?: "") + "."
        }

        fun restore(json: String): CraftWatcher = CraftWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                o.optJSONObject("statuses")?.let { x -> for (k in x.keys()) w.statuses[k.toLong()] = x.optString(k) }
                o.optJSONObject("arrive")?.let { x -> for (k in x.keys()) w.arrive[k.toLong()] = x.optDouble(k) }
                o.optJSONArray("queued")?.let { x -> for (i in 0 until x.length()) w.queued += x.optLong(i) }
                o.optJSONArray("safe")?.let { x -> for (i in 0 until x.length()) w.safe += x.optLong(i) }
                o.optJSONArray("safeEvents")?.let { x -> for (i in 0 until x.length()) w.safeEvents += x.optLong(i) }
                w.newestLoss = o.optLong("newestLoss")
                o.optJSONObject("capsules")?.let { x -> for (k in x.keys()) w.capsules[k] = x.optString(k) }
            }
        }
    }
}
