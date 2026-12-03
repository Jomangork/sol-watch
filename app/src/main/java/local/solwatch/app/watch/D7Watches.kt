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

    init {
        runCatching {
            store?.loadState(STATE)?.let { s ->
                val o = JSONObject(s)
                seeded = o.optBoolean("seeded")
                techId = o.optString("techId", "").ifEmpty { null }
                startDay = if (o.has("startDay")) o.optDouble("startDay") else null
            }
        }
    }

    private fun label(names: TechNames, id: String) = if (id.startsWith("investigation")) "The failure investigation" else names.name(id)

    fun update(job2: ResearchJob?, names: TechNames, clock: GameClock?, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val day = clock?.gameDayAt(nowMs) ?: 0.0
        if (seeded) {
            val before = techId
            val same = job2 != null && job2.techId == before && job2.startDay == startDay
            if (before != null && !same) {
                val what = label(names, before)
                if (job2 == null) {
                    out += Alert(
                        "research2_done", Priority.NORMAL, "Second research slot is idle",
                        "$what in the second slot is done or stopped, and the slot is empty now. Pick the next project.",
                        day, nowMs, "research2:idle:$before:${startDay ?: 0.0}", "research check", "Research",
                    )
                } else {
                    out += Alert(
                        "research2_done", Priority.LOW, "Second research slot moved on",
                        "$what in the second slot is done or stopped. Now running there: ${label(names, job2.techId)}.",
                        day, nowMs, "research2:next:$before:${startDay ?: 0.0}", "research check", "Research",
                    )
                }
            }
        }
        val changed = !seeded || techId != job2?.techId || startDay != job2?.startDay
        seeded = true
        techId = job2?.techId
        startDay = job2?.startDay
        if (changed) runCatching {
            val o = JSONObject().put("seeded", true)
            techId?.let { o.put("techId", it) }
            startDay?.let { if (!it.isNaN()) o.put("startDay", it) }
            store?.saveState(STATE, o.toString())
        }
        return out
    }

    companion object {
        const val STATE = "research2"
    }
}

/**
 * Update 106: frontier crews left unpaid or without life support start joining the raiders. The API does not show pay, but it does show
 * when a place's crew supplies are used up (`sustainment[].supplies.netDaysLeft` at 0 or less, with crew there). One alert per place per
 * empty spell; it is allowed again once the place has supplies. (The supply warnings before it come from the company watcher.)
 */
class CrewRisk(private val store: Store? = null) {
    private val flagged = HashSet<String>()
    private val lastCrew = HashMap<String, Double>()
    /** The most crew seen at a place during its current empty spell, to say how many were lost when supplies are back. */
    private val peak = HashMap<String, Double>()

    init {
        runCatching {
            store?.loadState(STATE)?.let { s ->
                val o = JSONObject(s)
                val a = o.optJSONArray("flagged")
                if (a != null) for (i in 0 until a.length()) flagged += a.optString(i)
                o.optJSONObject("lastCrew")?.let { m -> for (k in m.keys()) lastCrew[k] = m.getDouble(k) }
                o.optJSONObject("peak")?.let { m -> for (k in m.keys()) peak[k] = m.getDouble(k) }
            }
        }
    }

    /** [arrivalHours]: place id to real hours until the first supplies delivery lands there (empty when none is known). */
    fun update(companyBody: String, placeNames: Map<String, String>, clock: GameClock?, nowMs: Long, arrivalHours: Map<String, Double> = emptyMap()): List<Alert> {
        val arr = runCatching { JSONObject(companyBody).optJSONArray("sustainment") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Alert>()
        val seen = HashSet<String>()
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
                    "$gone crew left $where since the last check and ${crewNow.toInt()} remain. Crew supplies there are out, and more will keep leaving until supplies arrive.$comingText The game does not say where they go.",
                    day, nowMs, "crew_loss:$place:${crewNow.toInt()}", "company check", "Company",
                )
            }
            if (days <= 0.0) {
                peak[place] = maxOf(peak[place] ?: crewNow, crewNow, before ?: 0.0)
                if (flagged.add(place)) {
                    changed = true
                    out += Alert(
                        "crew_walkoff", Priority.URGENT, "Crew supplies are out at $where",
                        "The ${crewNow.toInt()} crew at $where have no supplies left. Since Update 106 frontier crews without life support start joining the raiders.$comingText",
                        day, nowMs, "crew_out:$place", "company check", "Company",
                    )
                }
            } else if (flagged.remove(place)) {
                changed = true
                val lost = Math.round((peak.remove(place) ?: crewNow) - crewNow).toInt().coerceAtLeast(0)
                out += Alert(
                    "supplies_restored", Priority.NORMAL, "Crew supplies are back at $where",
                    "Crew supplies are available again at $where. " + (if (lost > 0) "$lost crew were lost during the shortage; ${crewNow.toInt()} remain." else "No crew were lost; ${crewNow.toInt()} remain."),
                    day, nowMs, "crew_back:$place:${nowMs / 60_000}", "company check", "Company",
                )
            }
        }
        if (flagged.retainAll(seen)) changed = true
        if (lastCrew.keys.retainAll(seen)) changed = true
        if (peak.keys.retainAll(flagged)) changed = true
        if (changed) runCatching {
            store?.saveState(
                STATE,
                JSONObject().put("flagged", JSONArray().also { a -> flagged.sorted().forEach { a.put(it) } })
                    .put("lastCrew", JSONObject().also { m -> lastCrew.forEach { (k, v) -> m.put(k, v) } })
                    .put("peak", JSONObject().also { m -> peak.forEach { (k, v) -> m.put(k, v) } }).toString(),
            )
        }
        return out
    }

    companion object {
        const val STATE = "crew_risk"
    }
}
