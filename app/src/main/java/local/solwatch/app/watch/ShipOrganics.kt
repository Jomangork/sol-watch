package local.solwatch.app.watch

import org.json.JSONObject

/*
 * 0.5.1d7: organic supplies aboard SHIPS (own fleets and the alliance Navy), from the `/fleets` read the app already makes.
 * Each ship has `crew` and `food` (organic supplies in tonnes). Measured burn: about 0.001 t per crew per game day
 * (Redoubt-10: 90 crew, 0.0899 t a day; matches NOTES.md, 1.04 kg per person per game day). A full pantry is about 0.578 t per crew.
 * Before this, nothing watched ship pantries: crews aboard Navy ships starved with no warning (Quarterstaff-2/-4/-5/-6, Dabchick-1, 24 Dec 2026).
 * Ships with no crew are skipped. SAMPLED, not proven in a live run: the burn rate is the same on every hull.
 */
data class ShipPantry(val name: String, val placeId: String, val crew: Int, val food: Double, val navy: Boolean) {
    /** Game days of food left at the measured burn rate. */
    val daysLeft: Double get() = if (crew <= 0) Double.POSITIVE_INFINITY else food / (crew * ShipOrganicsWatcher.BURN_PER_CREW_DAY)
}

object ShipOrganicsParse {
    fun parse(body: String): List<ShipPantry> {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val out = ArrayList<ShipPantry>()
        fun fleets(arr: org.json.JSONArray?, navy: Boolean) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val place = f.optString("placeId", "")
                val cond = f.optJSONObject("condition") ?: continue
                for (u in cond.keys()) {
                    val ships = cond.optJSONObject(u)?.optJSONArray("ships") ?: continue
                    for (j in 0 until ships.length()) {
                        val s = ships.optJSONObject(j) ?: continue
                        if (!s.has("food") || !s.has("crew")) continue
                        val name = s.optString("name", "").ifEmpty { u }
                        out += ShipPantry(name, place, s.optInt("crew", 0), s.optDouble("food", 0.0), navy)
                    }
                }
            }
        }
        fleets(root.optJSONArray("fleets"), false)
        fleets(root.optJSONObject("navy")?.optJSONArray("fleets"), true)
        return out
    }
}

/**
 * Marks at 72, 48, 24 and 6 real hours left, and "out" (food at zero with crew aboard). 72 and 48 are Normal (amber on the card),
 * 24 and below are Urgent (red). One alert per place per step, listing the ships. The first look announces ships already short
 * (once; the state is saved). A refill above 72 h starts the warnings again.
 */
class ShipOrganicsWatcher(private val marks: List<Int> = listOf(72, 48, 24, 6)) {
    private val step = LinkedHashMap<String, Int>() // ship name -> last step handled (marks.size = out)
    private val OUT get() = marks.size

    private fun stepOf(s: ShipPantry, hours: Double): Int =
        if (s.food <= 0.0) OUT else marks.indexOfLast { hours <= it }

    fun update(ships: List<ShipPantry>, placeName: (String) -> String, clock: GameClock?, nowMs: Long, hereNote: (String) -> String = { "" }): List<Alert> {
        if (clock == null) return emptyList()
        val day = clock.gameDayAt(nowMs)
        val fresh = LinkedHashMap<String, MutableList<Pair<ShipPantry, Int>>>() // "place|navy" -> ships newly at a worse step
        val seen = HashSet<String>()
        for (s in ships) {
            if (s.crew <= 0) continue
            seen += s.name
            val hours = s.daysLeft / clock.timeScale * 24.0
            val st = stepOf(s, hours)
            val before = step[s.name]
            if (st < 0) { step.remove(s.name); continue }
            if (before != null && st <= before) continue
            step[s.name] = st
            fresh.getOrPut("${s.placeId}|${s.navy}") { ArrayList() } += s to st
        }
        step.keys.retainAll(seen)
        val out = ArrayList<Alert>()
        for ((k, list) in fresh) {
            val place = k.substringBefore('|')
            val where = placeName(place)
            val worst = list.maxOf { it.second }
            val owner = if (list.first().first.navy) "Navy ship" else "ship"
            val plural = list.size > 1
            val kind = if (list.first().first.navy) "Navy ${owner.removePrefix("Navy ")}" else owner
            val lines = list.joinToString("; ") { (s, st) -> "${s.name} (${s.crew} crew, ${if (st == OUT) "out" else leftText(s.daysLeft / clock.timeScale * 24.0)})" }
            val urgent = worst >= marks.indexOf(24).coerceAtLeast(0)
            val title = if (worst == OUT) "Organic supplies are out aboard ${if (plural) "${list.size} ${kind}s" else list.first().first.name} at $where"
            else "Organic supplies running low aboard ${if (plural) "${list.size} ${kind}s" else list.first().first.name} at $where"
            val tail = if (worst == OUT) " Crew starve when the pantry is empty. Resupply or bring them to a supplied place."
            else " Resupply or bring them to a supplied place before it runs out."
            out += Alert(
                "ship_organics", if (urgent) Priority.URGENT else Priority.NORMAL, title, "$lines.$tail${hereNote(place).let { if (it.isEmpty()) "" else " $it" }}",
                day, nowMs, "shiporg:$k:$worst:${nowMs / 3_600_000L}", "/fleets", "Craft",
            )
        }
        return out
    }

    /** For the "Needs you now" card: every ship with crew and under 72 h of food; red under 24 h or out, amber above. */
    fun attentionLines(ships: List<ShipPantry>, placeName: (String) -> String, clock: GameClock?, hereNote: (String) -> String = { "" }): List<AttentionLine> {
        if (clock == null) return emptyList()
        val groups = LinkedHashMap<String, MutableList<Pair<ShipPantry, Double>>>()
        for (s in ships) {
            if (s.crew <= 0) continue
            val hours = if (s.food <= 0.0) 0.0 else s.daysLeft / clock.timeScale * 24.0
            if (hours > marks.first()) continue
            groups.getOrPut("${s.placeId}|${s.navy}") { ArrayList() } += s to hours
        }
        val out = ArrayList<AttentionLine>()
        for ((k, list) in groups) {
            val place = k.substringBefore('|')
            val where = placeName(place)
            val red = list.any { it.second <= 24.0 }
            val navy = list.first().first.navy
            val names = list.joinToString(", ") { (s, h) -> "${s.name} (${s.crew} crew, ${if (h <= 0.0) "out" else leftText(h)})" }
            out += AttentionLine(
                "shiporg",
                (if (navy) "Navy ships" else "Ships") + " low on organics at $where",
                "$names. Resupply or bring them to a supplied place.${hereNote(place).let { if (it.isEmpty()) "" else " $it" }}",
                amber = !red, key = "shiporg:$k", snooze = !red,
            )
        }
        return out
    }

    fun snapshotJson(): String {
        val m = JSONObject()
        step.forEach { (k, v) -> m.put(k, v) }
        return m.toString()
    }

    private fun leftText(h: Double) = if (h < 1.0) "under 1 h left" else "about ${h.toInt()} h left"

    companion object {
        /** Tonnes of organics per crew per game day, measured on Redoubt-10 (range 0.00084 to 0.00114). */
        const val BURN_PER_CREW_DAY = 0.001

        fun restore(json: String): ShipOrganicsWatcher = ShipOrganicsWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                for (k in o.keys()) w.step[k] = o.getInt(k)
            }
        }
    }
}
