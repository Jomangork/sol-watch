package local.solwatch.app.watch

import org.json.JSONObject

/**
 * An alliance facility of OURS was seized by another company (`/alliance` `facilities[].seized`: who, the day, and a `chooseBy`
 * deadline for the choice). `/alliance` lists every alliance's facilities, so only those with our own `allianceId` count: the
 * first samples (2026-12-05) were another alliance's shipyard and depot at Pluto, which must stay silent.
 */
object Seizure {
    private val KIND_NAMES = mapOf("shipyard" to "shipyard", "navy_base" to "navy base", "depot" to "depot", "works" to "works")

    fun alerts(body: String, place: (String) -> String, clock: GameClock?, nowMs: Long): List<Alert> {
        val o = JSONObject(body)
        val mine = o.optJSONObject("alliance")?.takeIf { !it.isNull("id") }?.optLong("id", -1) ?: return emptyList()
        if (mine < 0) return emptyList()
        val arr = o.optJSONArray("facilities") ?: return emptyList()
        val out = ArrayList<Alert>()
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            if (f.isNull("allianceId") || f.optLong("allianceId", -1) != mine) continue
            val s = f.optJSONObject("seized") ?: continue
            val id = f.optLong("id", -1)
            val kind = f.optString("kind", "facility")
            val what = KIND_NAMES[kind] ?: kind.replace('_', ' ')
            val placeId = f.optString("placeId", "")
            val where = if (placeId.isEmpty()) "" else " at ${place(placeId)}"
            val by = s.optString("byName", "").ifEmpty { "another company" }
            val seizedDay = s.optDouble("day", Double.NaN)
            val chooseBy = s.optDouble("chooseBy", Double.NaN)
            val choice = s.optString("choice", "")
            // 1 game day = 1 real hour, so the days left are the hours left.
            val left = if (chooseBy.isNaN() || clock == null) null else chooseBy - clock.gameDayAt(nowMs)
            val deadline = when {
                left == null -> if (chooseBy.isNaN()) "" else " Decide by game day ${chooseBy.toLong()}."
                left <= 0 -> " The time to decide has passed."
                left < 1 -> " Under an hour left to decide."
                else -> " About ${left.toInt()} hours left to decide."
            }
            val current = if (choice.isEmpty()) "" else " The choice now set is: $choice."
            out += Alert(
                "facility_seized", if (left != null && left <= 0) Priority.NORMAL else Priority.URGENT, "Alliance $what seized",
                "Your alliance's $what$where was seized by $by.$current$deadline",
                if (seizedDay.isNaN()) (clock?.gameDayAt(nowMs) ?: 0.0) else seizedDay, nowMs,
                "seized:$id:${if (seizedDay.isNaN()) 0 else seizedDay.toLong()}", "alliance check", "Politics",
                who = Who.company(s.optString("byName", "")),
            )
        }
        return out
    }
}
