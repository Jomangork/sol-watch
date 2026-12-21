package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * Something our yards are working on, from `/fleets`: a refit (`unitRefits`) or a new ship build (`unitBuilds`).
 * Shape seen live on 2026-11-19: `{id, placeId, unitId, count, ships[] (refits only), startDay (builds only),
 * readyDay, loadout, template}`. 1 game day = 1 real hour.
 */
data class YardItem(
    val kind: String, // "refit" or "build"
    val id: Long,
    val placeId: String,
    val unitId: String,
    val count: Int,
    val ships: List<String>,
    val startDay: Double,
    val readyDay: Double,
    val template: String,
    /** Builds only: true = the yard is waiting for parts (the game gives such a build a placeholder start and ready day). */
    val waiting: Boolean = false,
) {
    val key: String get() = "$kind:$id"
}

object YardParse {
    /** Our own refits and builds. The alliance navy's builds (under `navy`) are not ours and are not read here. */
    fun parse(body: String): List<YardItem> {
        val o = JSONObject(body)
        val out = ArrayList<YardItem>()
        fun take(kind: String, arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                if (!m.has("id") || m.isNull("id")) continue
                val ships = m.optJSONArray("ships")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() } } ?: emptyList()
                out += YardItem(
                    kind, m.optLong("id"), m.optString("placeId", ""), m.optString("unitId", ""), m.optInt("count", 1).coerceAtLeast(1), ships,
                    if (m.has("startDay") && !m.isNull("startDay")) m.optDouble("startDay") else Double.NaN,
                    if (m.has("readyDay") && !m.isNull("readyDay")) m.optDouble("readyDay") else Double.NaN,
                    m.optString("template", "").let { if (it == "null") "" else it },
                    m.optBoolean("waiting", false),
                )
            }
        }
        take("refit", o.optJSONArray("unitRefits"))
        take("build", o.optJSONArray("unitBuilds"))
        return out
    }

    /** d23: ids of craft refits (work bill refs) get this offset, apart from fleet and craft build ids. */
    const val CRAFT_REFIT_OFFSET = 2_000_000_000_000L

    /**
     * d23: refits of freighters and other craft, from `/company` `workBills[]` with `kind: "vehicle_refit"`
     * (`{ref, what: "the refit of Logwood-8", placeId, readyDay}`, sampled 2026-12-15: six at `orbit/ganymede`). They are not in
     * `/fleets` `unitRefits`. The craft's name comes from `what`; its class is not given, so the card shows the name only.
     */
    fun craftRefits(companyBody: String): List<YardItem> {
        val arr = JSONObject(companyBody).optJSONArray("workBills") ?: return emptyList()
        val out = ArrayList<YardItem>()
        for (i in 0 until arr.length()) {
            val w = arr.optJSONObject(i) ?: continue
            if (w.optString("kind") != "vehicle_refit") continue
            val ref = w.optString("ref", "").toLongOrNull() ?: continue
            val name = w.optString("what", "").removePrefix("the refit of ").trim()
            out += YardItem(
                "refit", CRAFT_REFIT_OFFSET + ref, w.optString("placeId", ""), "", 1, if (name.isEmpty()) emptyList() else listOf(name),
                Double.NaN, if (w.has("readyDay") && !w.isNull("readyDay")) w.optDouble("readyDay") else Double.NaN, "",
            )
        }
        return out
    }

    /** d21: craft ids are their own numbers, so they get this offset to never clash with a fleet build id. */
    const val CRAFT_ID_OFFSET = 1_000_000_000_000L

    /**
     * d21: freighters and other craft being built, from `/industry` `industry.vehicleBuilds[]` = `{id, placeId, kind, orderedDay, readyDay}`
     * (sampled 2026-12-14: six `heavy_freighter` at `orbit/ganymede`). They are not in `/fleets`, so the Home ships card missed them.
     * Shown as builds of one craft each; `orderedDay` stands in for the start. Null when the reply has no such list.
     */
    fun craftBuilds(industryBody: String): List<YardItem>? {
        val arr = JSONObject(industryBody).optJSONObject("industry")?.optJSONArray("vehicleBuilds") ?: return null
        val out = ArrayList<YardItem>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            if (!m.has("id") || m.isNull("id")) continue
            val kind = m.optString("kind", "")
            if (kind.isEmpty() || kind == "null") continue
            out += YardItem(
                "build", CRAFT_ID_OFFSET + m.optLong("id"), m.optString("placeId", ""), kind, 1, emptyList(),
                if (m.has("orderedDay") && !m.isNull("orderedDay")) m.optDouble("orderedDay") else Double.NaN,
                if (m.has("readyDay") && !m.isNull("readyDay")) m.optDouble("readyDay") else Double.NaN,
                "",
            )
        }
        return out
    }
}

/** Words for yard items. */
object YardText {
    fun unit(item: YardItem, unitNames: Map<String, String>): String =
        unitNames[item.unitId] ?: item.unitId.replace('_', ' ').replaceFirstChar { it.uppercase() }

    /** "Sunbird-3 (Fast auxiliary)" for a refit, "1 Corvette" for a build. */
    fun what(item: YardItem, unitNames: Map<String, String>): String {
        val unit = unit(item, unitNames)
        return if (item.kind == "refit") {
            val names = item.ships.joinToString(", ").ifEmpty { "${item.count} ${unit}" }
            if (item.ships.isEmpty() || unit.isBlank()) names else "$names ($unit)"
        } else {
            "${item.count} $unit"
        }
    }

    fun where(item: YardItem, placeNames: Map<String, String>): String = placeText(item.placeId, placeNames)

    fun noun(kind: String) = if (kind == "refit") "Refit" else "Ship build"
}

/**
 * Refits and new ship builds at our yards. Pure logic. Rules (same as the other watchers):
 *  - the first look only records what is there (nothing is announced);
 *  - a new item is announced as started (quiet), and its finish time is remembered;
 *  - an item that leaves the list at or near its ready time is announced as finished; one that leaves clearly before
 *    its ready time is announced as cancelled or removed (the game's list is assumed to drop an item when it is done);
 *  - nothing fires twice (every alert has a key), and the saved state survives a restart;
 *  - like craft arrivals, [nextDueMs] tells the scheduler when to read again, just after the next ready time
 *    (a few times a minute apart if the item is late), so the ordinary read can stay slow.
 */
class YardWatcher(private val slackMs: Long = 5_000, private val earlyMs: Long = 300_000, private val retryMs: Long = 60_000, private val maxRetries: Int = 5) {
    private var seeded = false
    private val known = LinkedHashMap<String, YardItem>()
    private val lateChecks = HashMap<String, Int>()

    fun update(items: List<YardItem>, unitNames: Map<String, String>, placeNames: Map<String, String>, clock: GameClock?, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val gameNow = clock?.gameDayAt(nowMs) ?: Double.NaN
        val current = LinkedHashMap<String, YardItem>().also { m -> items.forEach { m[it.key] = it } }

        if (seeded) {
            for ((key, item) in current) if (key !in known) {
                // d27: a build waiting for parts has a placeholder ready day (about 10,000,000): say so instead of a ready time
                val left = if (item.waiting || (!gameNow.isNaN() && item.readyDay > gameNow + 1_000_000.0)) " Waiting for parts." else if (item.readyDay.isNaN() || gameNow.isNaN()) "" else " Ready in ${ResearchWatcher.durationText((item.readyDay - gameNow).coerceAtLeast(0.0))}."
                out += alert(
                    "${item.kind}_started", Priority.LOW, "${YardText.noun(item.kind)} started",
                    "${YardText.noun(item.kind)} started: ${YardText.what(item, unitNames)} at ${YardText.where(item, placeNames)}.$left",
                    gameNow, nowMs, "yard:$key:started",
                )
            }
            for ((key, item) in known) if (key !in current) {
                val readyMs = if (item.readyDay.isNaN() || clock == null) null else clock.realMsFor(item.readyDay)
                val early = readyMs != null && nowMs < readyMs - earlyMs
                val what = "${YardText.what(item, unitNames)} at ${YardText.where(item, placeNames)}"
                out += if (early) {
                    alert("${item.kind}_cancelled", Priority.NORMAL, "${YardText.noun(item.kind)} left the queue",
                        "${YardText.noun(item.kind)} of $what left the yard list before its ready time: cancelled or removed.",
                        gameNow, nowMs, "yard:$key:cancelled")
                } else {
                    alert("${item.kind}_finished", Priority.NORMAL, "${YardText.noun(item.kind)} finished",
                        "${YardText.noun(item.kind)} finished: $what.",
                        item.readyDay.takeUnless { it.isNaN() } ?: gameNow, readyMs ?: nowMs, "yard:$key:finished")
                }
            }
        }

        // late items: still listed after their ready time
        for ((key, item) in current) {
            val late = clock != null && !item.readyDay.isNaN() && clock.realMsFor(item.readyDay) + slackMs <= nowMs
            if (late) lateChecks[key] = (lateChecks[key] ?: 0) + 1 else lateChecks.remove(key)
        }
        lateChecks.keys.retainAll(current.keys)
        known.clear()
        known.putAll(current)
        seeded = true
        return out
    }

    /** The next moment to read again (Unix ms): just after the earliest ready time. Null when nothing is in the yards. */
    fun nextDueMs(nowMs: Long, clock: GameClock?): Long? {
        if (clock == null) return null
        var best: Long? = null
        for ((key, item) in known) {
            if (item.readyDay.isNaN()) continue
            val due = clock.realMsFor(item.readyDay) + slackMs
            val at = if (due > nowMs) due else if ((lateChecks[key] ?: 0) <= maxRetries) nowMs + retryMs else continue
            if (best == null || at < best) best = at
        }
        return best
    }

    /** What is in the yards right now (for the calendar). */
    fun items(): List<YardItem> = known.values.toList()

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put(
        "items",
        JSONArray().also { arr ->
            known.values.forEach {
                arr.put(
                    JSONObject().put("kind", it.kind).put("id", it.id).put("placeId", it.placeId).put("unitId", it.unitId).put("count", it.count)
                        .put("ships", JSONArray(it.ships)).put("startDay", num(it.startDay)).put("readyDay", num(it.readyDay)).put("template", it.template).put("waiting", it.waiting),
                )
            }
        },
    ).toString()

    private fun num(d: Double): Any = if (d.isNaN() || d.isInfinite()) JSONObject.NULL else d

    private fun alert(kind: String, p: Priority, title: String, text: String, day: Double, realMs: Long, key: String) =
        Alert(kind, p, title, text, day, realMs, key, "/fleets", "Fleets")

    companion object {
        fun restore(json: String): YardWatcher = YardWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                o.optJSONArray("items")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val m = arr.optJSONObject(i) ?: continue
                        val ships = m.optJSONArray("ships")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
                        val item = YardItem(
                            m.optString("kind"), m.optLong("id"), m.optString("placeId"), m.optString("unitId"), m.optInt("count", 1), ships,
                            if (m.isNull("startDay")) Double.NaN else m.optDouble("startDay"), if (m.isNull("readyDay")) Double.NaN else m.optDouble("readyDay"),
                            m.optString("template"), m.optBoolean("waiting", false),
                        )
                        w.known[item.key] = item
                    }
                }
            }
        }
    }
}
