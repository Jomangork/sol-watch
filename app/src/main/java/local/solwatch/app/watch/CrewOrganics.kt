package local.solwatch.app.watch

import org.json.JSONObject

/**
 * Crew on their way to a place that has no organic supplies (`crew_supplies`) there and none on the way.
 * Shapes read live on 3 Dec 2026 (Outpost One): a crew mission has `crew` > 0 and `siteId` ("io/outpost1"); a supplies mission is a cargo pod with
 * `cargo: {crew_supplies: 434.61}` and the same `siteId`; both are `preparing` until launch, then `transit`, then `complete`. The place's own supplies are
 * `/company` `sustainment[].supplies` (`netDaysLeft`, in game days; a place with no crew yet may have no entry at all).
 * A crew pod to a station has no siteId: its `destinationId` ("LEO", "moon") is used then, but only for a place `/company` lists
 * (`sustainment[]` has "LEO" and "moon"), so crew heading home to Earth never counts. One alert per crew mission.
 */
object CrewOrganics {
    const val GOODS = "crew_supplies"

    /** Fewer game days of supplies than this at the destination (one game day is one real hour) counts as "none there". */
    const val MIN_DAYS = 10.0

    private val FLYING = setOf("preparing", "transit")

    /** Place id to days of organic supplies left, from a `/company` reply. A place listed without a supplies reading counts as 0 days; a null `netDaysLeft` (production keeps up) counts as endless. */
    fun daysByPlace(companyBody: String): Map<String, Double>? {
        val arr = runCatching { JSONObject(companyBody).optJSONArray("sustainment") }.getOrNull() ?: return null
        val out = HashMap<String, Double>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val place = p.optString("placeId", "")
            if (place.isEmpty()) continue
            val s = p.optJSONObject("supplies")
            // `netDaysLeft` is null when the place makes at least what its crew uses (production keeps up): that is plenty, not zero.
            // A place listed with no supplies reading at all still counts as 0 days.
            val d = if (s == null) 0.0 else if (s.isNull("netDaysLeft")) Double.POSITIVE_INFINITY else s.optDouble("netDaysLeft", 0.0)
            out[place] = if (d.isNaN()) 0.0 else d
        }
        return out
    }

    /** Where a mission's cargo or crew ends up: its site, or its destination when it has no site and `/company` lists that place. */
    fun destination(m: CraftMission, daysAt: Map<String, Double>): String =
        if (m.siteId.isNotEmpty()) m.siteId else if (m.destinationId in daysAt) m.destinationId else ""

    fun alerts(
        missions: List<CraftMission>, myId: Long?, daysAt: Map<String, Double>?, names: Map<String, String>, clock: GameClock?, nowMs: Long,
    ): List<Alert> {
        if (myId == null || daysAt == null) return emptyList()
        val out = ArrayList<Alert>()
        val day = clock?.gameDayAt(nowMs) ?: 0.0
        for (m in missions) {
            if (m.companyId != myId || m.status !in FLYING || m.crew <= 0) continue
            val dest = destination(m, daysAt)
            if (dest.isEmpty()) continue
            val have = daysAt[dest] ?: 0.0
            if (have >= MIN_DAYS) continue
            val onTheWay = missions.any { it.companyId == myId && it.status in FLYING && destination(it, daysAt) == dest && it.suppliesQty > 0.0 }
            if (onTheWay) continue
            val where = names[dest] ?: GameText.tidy(dest)
            val stateText = if (m.status == "preparing") "waiting to launch" else "already on the way"
            out += Alert(
                "crew_organics", if (m.status == "transit") Priority.URGENT else Priority.NORMAL, "Crew bound for $where, no organics there or coming",
                "${m.name} ($stateText) carries ${m.crew} crew to $where. The place has ${if (have <= 0.0) "no organic supplies" else "only about ${have.toInt()} days of organic supplies"} and no supplies mission is headed there.",
                day, nowMs, "crew_organics:${m.id}", "craft check", "Craft",
            )
        }
        return out
    }
}
