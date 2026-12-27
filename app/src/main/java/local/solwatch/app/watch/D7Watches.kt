package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * Watches the second research slot (Update 105). The first look only remembers. When the project that ran there ends or is replaced,
 * one alert says so; when the slot is then empty the alert says the slot is idle. A project that is only just running is not alerted
 * (you started it yourself). The slot can also hold a failure investigation ("investigation:140"), which is not a technology.
 */
class Research2Watch(private val store: Store? = null) {
    private var seeded = false
    private var techId: String? = null
    private var startDay: Double? = null
    /** When the slot last changed (real ms); a "moved on" note right after another change is you switching projects, so it stays quiet. */
    private var lastChangeMs = 0L

    /** True once a project has ever been seen in the second slot, so the slot exists (you start with one slot; the game gives no flag for the second). */
    var slotSeen = false
        private set

    init {
        runCatching {
            store?.loadState(STATE)?.let { s ->
                val o = JSONObject(s)
                lastChangeMs = o.optLong("lastChangeMs", 0L)
                slotSeen = o.optBoolean("slotSeen", false)
                seeded = o.optBoolean("seeded")
                techId = o.optString("techId", "").ifEmpty { null }
                startDay = if (o.has("startDay")) o.optDouble("startDay") else null
            }
        }
    }

    private fun label(names: TechNames, id: String) = if (id.startsWith("investigation")) "The failure investigation" else names.name(id)

    fun update(job2: ResearchJob?, names: TechNames, clock: GameClock?, nowMs: Long, job1: ResearchJob? = null): List<Alert> {
        val out = ArrayList<Alert>()
        val day = clock?.gameDayAt(nowMs) ?: 0.0
        if (seeded) {
            val before = techId
            val same = job2 != null && job2.techId == before && job2.startDay == startDay
            if (before != null && !same) {
                val what = label(names, before)
                // 0.5.1d8: when the first project finishes, the game moves the second one UP into the first slot (same tech and start day), it did not finish
                val movedUp = job1 != null && job1.techId == before && job1.startDay == startDay
                if (movedUp) {
                    val left = job1?.completeDay?.let { it - day }?.takeIf { !it.isNaN() && it > 0 }
                    val leftText = if (left != null) " About ${ResearchWatcher.durationText(left)} left." else ""
                    if (job2 == null) {
                        out += Alert(
                            "research2_done", Priority.NORMAL, "Second research slot is free",
                            "$what moved up into the first slot.$leftText The second slot is empty: pick a project for it.",
                            day, nowMs, "research2:movedup:$before:${startDay ?: 0.0}", "research check", "Research",
                        )
                    }
                } else if (job2 == null) {
                    out += Alert(
                        "research2_done", Priority.NORMAL, "Second research slot is idle",
                        "$what in the second slot is done or stopped, and the slot is empty now. Pick the next project.",
                        day, nowMs, "research2:idle:$before:${startDay ?: 0.0}", "research check", "Research",
                    )
                } else if (nowMs - lastChangeMs >= SWITCH_QUIET_MS) {
                    out += Alert(
                        "research2_done", Priority.LOW, "Second research slot moved on",
                        "$what in the second slot is done or stopped. Now running there: ${label(names, job2.techId)}.",
                        day, nowMs, "research2:next:$before:${startDay ?: 0.0}", "research check", "Research",
                    )
                }
            }
        }
        if (job2 != null && !slotSeen) { slotSeen = true; runCatching { store?.saveState(STATE, JSONObject().put("seeded", true).put("lastChangeMs", lastChangeMs).put("slotSeen", true).also { o -> job2.techId.let { o.put("techId", it) }; if (!job2.startDay.isNaN()) o.put("startDay", job2.startDay) }.toString()) } }
        val changed = !seeded || techId != job2?.techId || startDay != job2?.startDay
        seeded = true
        techId = job2?.techId
        startDay = job2?.startDay
        if (changed) lastChangeMs = nowMs
        if (changed) runCatching {
            val o = JSONObject().put("seeded", true).put("lastChangeMs", lastChangeMs).put("slotSeen", slotSeen)
            techId?.let { o.put("techId", it) }
            startDay?.let { if (!it.isNaN()) o.put("startDay", it) }
            store?.saveState(STATE, o.toString())
        }
        return out
    }

    companion object {
        const val STATE = "research2"
        const val SWITCH_QUIET_MS = 10L * 60_000L
    }
}

/**
 * Update 106: frontier crews without life support start to leave (about 10% of the crew a game day, at least 1, beginning about 2 game days after the supplies run out; settlers go back to Earth). The API does not show pay, but it does show
 * when a place's organic supplies are used up (`sustainment[].supplies.netDaysLeft` at 0 or less, with crew there). One alert per place per
 * empty spell; it is allowed again once the place has supplies. (The supply warnings before it come from the company watcher.)
 */
class CrewRisk(private val store: Store? = null) {
    private val flagged = HashSet<String>()
    private val lastCrew = HashMap<String, Double>()
    /** The most crew seen at a place during its current empty spell, to say how many were lost when supplies are back. */
    private val peak = HashMap<String, Double>()
    /** Places whose supplies came back lately, with the game day until which a further crew drop still counts as the same shortage (seen 3 Dec: 18 to 17 twenty minutes after the delivery). */
    private val tail = HashMap<String, Double>()
    /** Places where crew left after supplies returned (kept in memory only, for the "Needs attention" card). */
    private val tailDrop = HashSet<String>()
    private var cardLines: List<AttentionLine> = emptyList()

    /** What still needs attention right now, for the Watch tab card: places out of supplies, or still losing crew. Updated by [update]. */
    fun attentionLines(): List<AttentionLine> = cardLines

    init {
        runCatching {
            store?.loadState(STATE)?.let { s ->
                val o = JSONObject(s)
                val a = o.optJSONArray("flagged")
                if (a != null) for (i in 0 until a.length()) flagged += a.optString(i)
                o.optJSONObject("lastCrew")?.let { m -> for (k in m.keys()) lastCrew[k] = m.getDouble(k) }
                o.optJSONObject("peak")?.let { m -> for (k in m.keys()) peak[k] = m.getDouble(k) }
                o.optJSONObject("tail")?.let { m -> for (k in m.keys()) tail[k] = m.getDouble(k) }
            }
        }
    }

    /** [arrivalHours]: place id to real hours until the first supplies delivery lands there (empty when none is known). */
    fun update(companyBody: String, placeNames: Map<String, String>, clock: GameClock?, nowMs: Long, arrivalHours: Map<String, Double> = emptyMap()): List<Alert> {
        val arr = runCatching { JSONObject(companyBody).optJSONArray("sustainment") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Alert>()
        val seen = HashSet<String>()
        val card = ArrayList<AttentionLine>()
        var changed = false
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val place = p.optString("placeId", "")
            val s = p.optJSONObject("supplies")
            if (place.isEmpty() || p.optDouble("crew", 0.0) <= 0.0 || s == null) continue
            seen += place
            // no net days left at all means production keeps up: supplies are fine
            val days = if (s.isNull("netDaysLeft")) Double.POSITIVE_INFINITY else s.optDouble("netDaysLeft", Double.NaN)
            if (days.isNaN()) continue
            val crewNow = p.optDouble("crew", 0.0)
            val before = lastCrew[place]
            lastCrew[place] = crewNow
            if (before == null) changed = true
            val where = placeNames[place] ?: GameText.tidy(place)
            val day = clock?.gameDayAt(nowMs) ?: 0.0
            val eta = arrivalHours[place]?.let { h -> if (h < 1.0) "under an hour" else "about ${h.toInt()} h" }
            val comingText = if (eta != null) " Supplies are on the way: the first lands in $eta." else " Nothing is headed there that I can see."
            // Update 106: a short-supplied crew thins out (seen on Outpost One: 2 gone every game day with supplies at 0). Urgent, once per drop.
            if (before != null && days <= 0.0 && before - crewNow >= 0.9) {
                changed = true
                val gone = Math.round(before - crewNow).toInt()
                out += Alert(
                    "crew_walkoff", Priority.URGENT, "Crew leaving $where: $gone gone, ${crewNow.toInt()} left",
                    "$gone crew left $where since the last check and ${crewNow.toInt()} remain. Organic supplies there are out, and more will keep leaving until supplies arrive (settlers go back to Earth).$comingText",
                    day, nowMs, "crew_loss:$place:${crewNow.toInt()}", "company check", "Company",
                )
            }
            // supplies are back, but the crew can still thin out for a while (the last tick of the shortage): same urgency, once per drop
            if (before != null && days > 0.0 && before - crewNow >= 0.9 && (tail[place] ?: 0.0) > day) {
                changed = true
                val gone = Math.round(before - crewNow).toInt()
                out += Alert(
                    "crew_walkoff", Priority.URGENT, "Crew still leaving $where: $gone gone, ${crewNow.toInt()} left",
                    "$gone more crew left $where, ${crewNow.toInt()} remain. Supplies are back there, but crew can still leave for a short while after a shortage. Check the place.",
                    day, nowMs, "crew_loss:$place:${crewNow.toInt()}", "company check", "Company",
                )
                tailDrop += place
            }
            if (days <= 0.0) {
                tail.remove(place)
                tailDrop.remove(place)
                peak[place] = maxOf(peak[place] ?: crewNow, crewNow, before ?: 0.0)
                val jobs = p.optInt("needed", -1)
                val jobsText = if (jobs >= 0) ", $jobs jobs" else ""
                val top = peak[place] ?: crewNow
                card += if (top - crewNow >= 0.9) AttentionLine(
                    "crew", "Crew leaving $where: ${Math.round(top).toInt()} down to ${crewNow.toInt()}",
                    "${crewNow.toInt()} crew$jobsText. Organic supplies are out.$comingText",
                ) else AttentionLine(
                    "crew", "Organic supplies out at $where", "${crewNow.toInt()} crew$jobsText.$comingText",
                )
                if (flagged.add(place)) {
                    changed = true
                    out += Alert(
                        "crew_walkoff", Priority.URGENT, "Organic supplies are out at $where",
                        "The ${crewNow.toInt()} crew at $where have no supplies left. Frontier crews without supplies start to leave about 2 game days later (about 10% a game day, at least 1; settlers go back to Earth).$comingText",
                        day, nowMs, "crew_out:$place", "company check", "Company",
                    )
                }
            } else if (flagged.remove(place)) {
                changed = true
                tail[place] = day + 3.0
                val lost = Math.round((peak.remove(place) ?: crewNow) - crewNow).toInt().coerceAtLeast(0)
                out += Alert(
                    "supplies_restored", Priority.NORMAL, "Organic supplies are back at $where",
                    "Organic supplies are available again at $where. " + (if (lost > 0) "At least $lost crew were lost during the shortage (counted from when the app first saw it); ${crewNow.toInt()} remain. More can still leave for a short while." else "No crew were lost that I saw; ${crewNow.toInt()} remain."),
                    day, nowMs, "crew_back:$place:${nowMs / 60_000}", "company check", "Company",
                )
            }
        }
        if (flagged.retainAll(seen)) changed = true
        if (lastCrew.keys.retainAll(seen)) changed = true
        if (peak.keys.retainAll(flagged)) changed = true
        val dayNow = clock?.gameDayAt(nowMs) ?: 0.0
        if (tail.entries.removeAll { it.value <= dayNow || it.key !in seen }) changed = true
        tailDrop.retainAll { it in tail }
        for (place in tailDrop.sorted()) card += AttentionLine(
            "crew", "Crew still leaving ${placeNames[place] ?: GameText.tidy(place)}",
            "Supplies are back, but crew kept leaving just after. Watching for a few more game hours.",
        )
        cardLines = card
        if (changed) runCatching {
            store?.saveState(
                STATE,
                JSONObject().put("flagged", JSONArray().also { a -> flagged.sorted().forEach { a.put(it) } })
                    .put("lastCrew", JSONObject().also { m -> lastCrew.forEach { (k, v) -> m.put(k, v) } })
                    .put("peak", JSONObject().also { m -> peak.forEach { (k, v) -> m.put(k, v) } })
                    .put("tail", JSONObject().also { m -> tail.forEach { (k, v) -> m.put(k, v) } }).toString(),
            )
        }
        return out
    }

    companion object {
        const val STATE = "crew_risk"
    }
}
