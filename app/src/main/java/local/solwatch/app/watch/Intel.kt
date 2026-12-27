package local.solwatch.app.watch

import local.solwatch.app.ui.TimeText
import org.json.JSONArray
import org.json.JSONObject

/** d43: one rival line on the Intel tab. [timeMs] is when it is ready (build) or lands (move) or happened (fight); null = no time known (queued). */
data class IntelRow(val companyId: Long, val company: String, val npc: Boolean, val text: String, val timeMs: Long?, val extra: String = "", val placeId: String = "", val ref: String = "",
    /** d53: the row as three lines: the company, then [place] (a route for a move), then [units]. Empty on rows saved before d53 (they fall back to [text]). */
    val place: String = "", val units: String = "",
    /** 0.5.1d1: the Intel tab it belongs to: "corp", "navy" (an alliance's navy), "npc" or "holdout". Rows saved before d1 only had [npc]. */
    val group: String = if (npc) Intel.NPC else Intel.CORP)

/** What Intel shows, taken from one `/fleets/map` read. Our own company is left out; the placeholder build (queued, day 9,999,961) is "queued". */
data class IntelView(val atMs: Long, val building: List<IntelRow>, val moving: List<IntelRow>, val fights: List<IntelRow>, val parked: List<IntelRow> = emptyList(),
    /** d52: rival builds the app saw that have since finished (kept 3 days), newest first. */
    val finished: List<IntelRow> = emptyList())

object Intel {
    const val STATE = "intel_view"
    const val MEMORY_STATE = "intel_memory"
    const val MAX_FIGHTS = 40
    const val WEEK_MS = 7 * 24 * 3_600_000L
    const val DAY_MS = 24 * 3_600_000L

    const val CORP = "corp"
    const val NAVY = "navy"
    const val NPC = "npc"
    /** 0.5.1d21: a player company that is dark for now; it goes back to Corps when it returns. */
    const val DARK = "dark"
    const val HOLDOUT = "holdout"
    /** Kind the company list gives a navy that an alliance owns (`navyOf` set); see CombatParse.companyKinds. */
    const val PLAYER_NAVY = "player_navy"

    /**
     * 0.5.1d1: which Intel tab a company is on. Corps = player companies; Navies = navies an alliance owns (players run them);
     * NPC = faction navies, pirates, exchanges and Halcyon (the game gives Halcyon no kind, so its name decides); Holdouts =
     * `independent` (a player company nobody plays any more). Without the company list, a name ending "Navy" counts as NPC.
     */
    fun groupOf(id: Long, name: String, kinds: Map<Long, String>, dark: Set<Long>): String =
        groupOf(id, name, kinds).let { if (it == CORP && id in dark) DARK else it }

    /** The company's name as shown: "Vesper Group (dark)". The row itself keeps the plain name, which finds the logo. */
    fun title(r: IntelRow): String = if (r.group == DARK) "${r.company} (dark)" else r.company

    fun groupOf(id: Long, name: String, kinds: Map<Long, String>): String {
        if (name.contains("Halcyon", ignoreCase = true)) return NPC
        return when (val k = kinds[id]) {
            null -> if (name.endsWith("Navy")) NPC else CORP
            PLAYER_NAVY -> NAVY
            "independent" -> HOLDOUT
            "navy", "pirate", "exchange" -> NPC
            else -> CORP
        }
    }

    fun isNpc(id: Long, name: String, kinds: Map<Long, String>): Boolean = groupOf(id, name, kinds) == NPC

    /** d54: a place for the lead line; "LEO/c67" (a company's own site, c + company number) reads "LEO, Dynamics Reaction's site". */
    internal fun placeLine(id: String, placeNames: Map<String, String>, names: Map<Long, String>): String {
        val m = Regex("^(.+)/c(\\d+)$").find(id)
        val owner = m?.groupValues?.get(2)?.toLongOrNull()?.let { names[it] }
        if (m != null && owner != null && placeNames[id] == null) return placeText(m.groupValues[1], placeNames) + ", " + owner + "'s site"
        return placeText(id, placeNames)
    }

    fun build(
        body: String, myId: Long?, names: Map<Long, String>, kinds: Map<Long, String>, unitNames: Map<String, String>,
        placeNames: Map<String, String>, clock: GameClock?, nowMs: Long, dark: Set<Long> = emptySet(),
    ): IntelView {
        val o = JSONObject(body)
        fun who(id: Long): Pair<String, String> = (names[id] ?: "Company #$id").let { it to groupOf(id, it, kinds, dark) }
        fun ms(day: Double): Long? = if (clock == null || day.isNaN()) null else clock.realMsFor(day)
        val building = ArrayList<IntelRow>()
        o.optJSONArray("unitBuilds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val b = arr.optJSONObject(i) ?: continue
                val co = b.optLong("companyId", -1)
                if (co < 0 || co == myId) continue
                val ready = if (b.has("readyDay") && !b.isNull("readyDay")) b.optDouble("readyDay") else Double.NaN
                val queued = b.optBoolean("waiting", false) || ready.isNaN() || ready > 1_000_000.0
                val (n, grp) = who(co)
                val what = unitsText(mapOf(b.optString("unitId", "ship") to b.optInt("count", 1).coerceAtLeast(1)), unitNames)
                building += IntelRow(co, n, grp == NPC, "$what ${placeWhere(b.optString("placeId", ""), placeNames)}", if (queued) null else ms(ready), if (queued) "queued" else "", b.optString("placeId", ""), b.optString("id", ""),
                    placeLine(b.optString("placeId", ""), placeNames, names), what, grp)
            }
        }
        val moving = ArrayList<IntelRow>()
        val data = CombatParse.fleetMap(body)
        for (m in data.moves) {
            if (m.companyId < 0 || m.companyId == myId) continue
            if (!m.arriveDay.isNaN() && clock != null && clock.realMsFor(m.arriveDay) < nowMs) continue
            val (n, grp) = who(m.companyId)
            val what = if (m.dark) "Unidentified ships" else unitsText(m.units, unitNames)
            moving += IntelRow(m.companyId, n, grp == NPC, "$what, ${placeText(m.fromId, placeNames)} to ${placeText(m.toId, placeNames)}", ms(m.arriveDay), if (m.dark) "dark" else "", m.toId, "", "${placeLine(m.fromId, placeNames, names)} \u2192 ${placeLine(m.toId, placeNames, names)}", what, grp)
        }
        val fights = ArrayList<Triple<Double, IntelRow, Unit>>()
        for (b in data.battles) {
            val a = b.optLong("attackerId", -1)
            val d = b.optLong("defenderId", -1)
            val (an, agrp) = who(a)
            val (dn, _) = who(d)
            val day = b.optDouble("day", Double.NaN)
            val seized = if (b.optBoolean("seized")) " The place was seized." else ""
            fights += Triple(if (day.isNaN()) -1.0 else day, IntelRow(a, an, agrp == NPC, "$an attacked $dn ${placeWhere(b.optString("placeId"), placeNames)}.$seized", ms(day), d.toString(), b.optString("placeId", ""), "", placeLine(b.optString("placeId"), placeNames, names), "Attacked $dn" + if (b.optBoolean("seized")) " \u00b7 place seized" else "", agrp), Unit)
        }
        // d44: fleets sitting at a place, biggest first; a hulk count (wrecked ships still floating) is not listed
        val parked = ArrayList<IntelRow>()
        o.optJSONArray("fleets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val co = f.optLong("companyId", -1)
                if (co < 0 || co == myId) continue
                val u = CombatParse.units(f.optJSONObject("units"))
                if (u.isEmpty()) continue
                val (n, grp) = who(co)
                val total = u.values.sum()
                parked += IntelRow(co, n, grp == NPC, "${unitsText(u, unitNames)} ${placeWhere(f.optString("placeId", ""), placeNames)}", null, "$total ship" + if (total == 1) "" else "s", f.optString("placeId", ""), "", placeLine(f.optString("placeId", ""), placeNames, names), unitsText(u, unitNames), grp)
            }
        }
        return IntelView(
            nowMs,
            building.sortedWith(compareBy({ it.timeMs ?: Long.MAX_VALUE }, { it.company })),
            moving.sortedWith(compareBy({ it.timeMs ?: Long.MAX_VALUE }, { it.company })),
            fights.sortedByDescending { it.first }.take(MAX_FIGHTS).map { it.second },
            parked.sortedWith(compareByDescending<IntelRow> { it.extra.substringBefore(' ').toIntOrNull() ?: 0 }.thenBy { it.company }),
        )
    }

    /** d53: the lead line of a row (the place, or the route for a move); old rows without it fall back to their sentence. */
    fun lead(r: IntelRow): String = r.place.ifEmpty { r.text }.replaceFirstChar { it.uppercase() }

    /** d53: the status wording by list: "Lands in 2h 31m", "Ready in 40m", "Queued", "Parked", "20d 15h ago", "Finished 2h ago". */
    fun status(kind: String, r: IntelRow, nowMs: Long): String {
        fun inT(ms: Long, now: String, word: String) = if (ms <= nowMs) now else "$word in " + TimeText.compact(ms - nowMs)
        val t = r.timeMs
        return when (kind) {
            "build" -> if (t == null) "Queued" else inT(t, "Ready now", "Ready")
            "move" -> (if (r.extra == "dark") "Unidentified \u00b7 " else "") + (if (t == null) "Landing time unknown" else inT(t, "Landing now", "Lands"))
            "park" -> "Parked"
            "fight" -> if (t == null) "Time unknown" else TimeText.compact((nowMs - t).coerceAtLeast(0)) + " ago \u00b7 " + stamp(t)
            "done" -> if (t == null) "Finished" else "Finished " + TimeText.compact((nowMs - t).coerceAtLeast(0)) + " ago"
            else -> ""
        }
    }

    /** 0.5.1d2: a real date and time on the phone's clock, "16 Dec, 3:42 PM". */
    fun stamp(ms: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
        java.time.format.DateTimeFormatter.ofPattern("d MMM, h:mm a", java.util.Locale.ENGLISH).format(java.time.Instant.ofEpochMilli(ms).atZone(zone))

    /** 0.5.1d2: the line above the fights list: when the newest fight was, or that none were seen. Null when something happened in the last 24 hours (the list says it). */
    fun lastConflictLine(fights: List<IntelRow>, nowMs: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String? {
        val newest = fights.mapNotNull { it.timeMs }.maxOrNull() ?: return if (fights.isEmpty()) "No conflicts seen yet" else null
        if (newest >= nowMs - DAY_MS) return null
        return "Last conflict: " + stamp(newest, zone) + " (" + TimeText.compact((nowMs - newest).coerceAtLeast(0)) + " ago)"
    }

    /** d53: the Home card. [summary] is the one line; [rows] the list when opened (soonest rival builds first, then a few Corps fleets on the move). */
    class HomeCard(val summary: String, val rows: List<IntelRow>)

    fun homeCard(v: IntelView?, nowMs: Long): HomeCard {
        if (v == null) return HomeCard("No fleet read saved yet.", emptyList())
        val hour = 3_600_000L
        val builds = v.building.filter { it.timeMs != null }
        val soon = builds.count { it.timeMs!! <= nowMs + hour }
        val corpMoves = v.moving.filter { it.group == CORP }
        val parts = ArrayList<String>()
        parts += if (soon == 0) "No rival builds ready within the hour" else "$soon rival build${if (soon == 1) "" else "s"} ready within the hour"
        if (corpMoves.isNotEmpty()) parts += "${corpMoves.size} Corps fleet${if (corpMoves.size == 1) "" else "s"} moving"
        val done = v.finished.count { it.timeMs != null && it.timeMs >= nowMs - 24 * hour }
        if (done > 0) parts += "$done finished in the last day"
        return HomeCard(parts.joinToString(" · "), builds.take(5) + corpMoves.take(3))
    }

    /**
     * d52: remembers rival builds. [prevJson] is the memory from last time (`tracking`: the timed builds seen then; `finished`).
     * A tracked build that is no longer listed counts as finished when its ready time has come (or is within 15 minutes);
     * one that vanished much earlier (cancelled, captured) is dropped without a word. Finished ones are kept 3 days, 30 at most.
     * Returns the view with `finished` filled in, and the new memory to save.
     */
    fun remember(v: IntelView, prevJson: String?, nowMs: Long, dark: Set<Long> = emptySet()): Pair<IntelView, String> {
        val prev = runCatching { JSONObject(prevJson ?: "{}") }.getOrDefault(JSONObject())
        fun read(k: String) = prev.optJSONArray(k)?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                IntelRow(it.optLong("id"), it.optString("co"), it.optBoolean("npc"), it.optString("t"), if (it.isNull("ms")) null else it.optLong("ms"), it.optString("x"), it.optString("p"), it.optString("r"), it.optString("pl"), it.optString("un"), it.optString("g").ifEmpty { if (it.optBoolean("npc")) NPC else CORP })
            }
        } ?: emptyList()
        val now = v.building.filter { it.ref.isNotEmpty() && it.timeMs != null }
        val liveKeys = v.building.map { it.companyId.toString() + "|" + it.ref }.toSet()
        val done = ArrayList<IntelRow>()
        for (t in read("tracking")) if ((t.companyId.toString() + "|" + t.ref) !in liveKeys && t.timeMs != null && t.timeMs <= nowMs + 15 * 60_000L) done += t
        val keep = (done + read("finished")).distinctBy { it.companyId.toString() + "|" + it.ref }
            .filter { it.timeMs != null && it.timeMs >= nowMs - 3 * 24 * 3_600_000L }
            .sortedByDescending { it.timeMs }.take(30)
            .map { if (it.group == CORP || it.group == DARK) it.copy(group = if (it.companyId in dark) DARK else CORP) else it }
        val mem = JSONObject().put("tracking", rows(now)).put("finished", rows(keep)).toString()
        return v.copy(finished = keep) to mem
    }

    private fun rows(list: List<IntelRow>) = JSONArray().also { a ->
        for (r in list) a.put(JSONObject().put("id", r.companyId).put("co", r.company).put("npc", r.npc).put("t", r.text).put("ms", r.timeMs ?: JSONObject.NULL).put("x", r.extra).put("p", r.placeId).put("r", r.ref).put("pl", r.place).put("un", r.units).put("g", r.group))
    }

    fun toJson(v: IntelView): String = JSONObject().put("at", v.atMs).put("building", rows(v.building)).put("moving", rows(v.moving)).put("fights", rows(v.fights)).put("parked", rows(v.parked)).put("finished", rows(v.finished)).toString()

    fun parse(json: String?): IntelView? = runCatching {
        val o = JSONObject(json ?: return null)
        fun rows(k: String): List<IntelRow> = o.optJSONArray(k)?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                IntelRow(it.optLong("id"), it.optString("co"), it.optBoolean("npc"), it.optString("t"), if (it.isNull("ms")) null else it.optLong("ms"), it.optString("x"), it.optString("p"), it.optString("r"), it.optString("pl"), it.optString("un"), it.optString("g").ifEmpty { if (it.optBoolean("npc")) NPC else CORP })
            }
        } ?: emptyList()
        IntelView(o.optLong("at"), rows("building"), rows("moving"), rows("fights"), rows("parked"), rows("finished"))
    }.getOrNull()
}
