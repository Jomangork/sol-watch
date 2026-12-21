package local.solwatch.app.watch

import org.json.JSONObject

/** One plant row from `/industry` `power.plants[]`. */
data class PowerPlant(val id: Long, val placeId: String, val kind: String, val level: Int, val buildingLevel: Int?)

/** One place's power state from `power.places[]`. */
data class PowerPlace(val placeId: String, val share: Double, val lifeShare: Double)

/** The power part of an `/industry` reply. */
data class PowerState(
    val plants: List<PowerPlant>, val places: List<PowerPlace>, val rulesDay: Double?, val fuel: Map<String, Double>,
    /** "place|good" to the stock's own change a game day (negative = other sites use it), for the same keys as [fuel]. */
    val fuelRate: Map<String, Double> = emptyMap(),
) {
    companion object {
        /** Stock goods that plants burn (the notes call them `nuclear_fuel` and `he3`; `helium_3` kept as a guess). */
        val FISSION_FUEL = setOf("nuclear_fuel")
        val FUSION_FUEL = setOf("he3", "helium_3")

        /** Null when the reply has no `power` section. `fuel` is "place|good" to stock quantity for the two fuels. */
        fun parse(body: String): PowerState? {
            val root = JSONObject(body)
            val p = root.optJSONObject("power") ?: return null
            val plants = ArrayList<PowerPlant>()
            p.optJSONArray("plants")?.let { a ->
                for (i in 0 until a.length()) {
                    val m = a.optJSONObject(i) ?: continue
                    val place = m.optString("placeId", ""); val kind = m.optString("kind", "")
                    if (place.isEmpty() || kind.isEmpty() || !m.has("id")) continue
                    plants += PowerPlant(
                        m.optLong("id"), place, kind, m.optInt("level", 0),
                        if (m.isNull("buildingLevel")) null else (m.opt("buildingLevel") as? Number)?.toInt(),
                    )
                }
            }
            val places = ArrayList<PowerPlace>()
            p.optJSONArray("places")?.let { a ->
                for (i in 0 until a.length()) {
                    val m = a.optJSONObject(i) ?: continue
                    val place = m.optString("placeId", "")
                    if (place.isEmpty()) continue
                    places += PowerPlace(place, m.optDouble("share", 1.0), m.optDouble("lifeShare", 1.0))
                }
            }
            val rules = if (p.has("rulesDay") && !p.isNull("rulesDay")) (p.opt("rulesDay") as? Number)?.toDouble() else null
            val fuel = HashMap<String, Double>()
            val rate = HashMap<String, Double>()
            for (s in IndustryParse.stock(body)) if (s.goodId in FISSION_FUEL || s.goodId in FUSION_FUEL) {
                fuel["${s.placeId}|${s.goodId}"] = s.qty
                rate["${s.placeId}|${s.goodId}"] = s.rate
            }
            return PowerState(plants, places, rules, fuel, rate)
        }
    }
}

/**
 * Power alerts from the `/industry` read the app already makes (no extra download). Pure logic. Kinds:
 *  - `power_short`: a place's `share` (the fraction of the power it needs that it gets) is below 1 (announced the first time it
 *    is seen so, even at the first look), and again at each worse step (90, 75, 50, 25%);
 *  - `power_life_short`: its `lifeShare` fell below 1 (crew at risk);
 *  - `power_fuel` / `power_fuel_soon`: fission fuel (0.01 t a level a game day) or fusion fuel (0.05 t) at a place
 *    runs out, at 72, 48, 24, 12, 6, 1 real hours at full burn plus any other use of the stock (the first three Gentle, the
 *    rest Loud). d37: plus a one-off `power_fuel_critical` alert about 15 minutes before it runs out (flagged critical). Fusion fuel is skipped where other sites already use the stock: the Industry stock alerts cover it;
 *  (A finished plant level is NOT announced here: the construction list already gives "Construction finished" for it, seen live
 *  on 2026-11-19 and 20 for dozens of fission plant levels; a second alert would only double up.)
 * Rules: the first look records fuel and says nothing about it, but announces places already short; nothing fires twice; a recovery or a refill starts the warnings again;
 * saved state survives a restart. UNVERIFIED against a real shortage: the meaning of `share`/`lifeShare` and the burn
 * rates are from the advisor project's notes (the game's rules start around game day 12411).
 */
class PowerWatcher(private val marksHours: List<Int> = CountdownWatcher.LEGACY_MARKS) {
    private var seeded = false
    private val shortStep = LinkedHashMap<String, Int>()
    private val lifeShort = LinkedHashMap<String, Boolean>()
    private val fuelMark = LinkedHashMap<String, Int>()
    /** d37: "place|plant kind" for which the 15-minute critical warning went out in this run-down; cleared once the fuel is back above [CRITICAL_RESET_HOURS]. */
    private val fuelCritical = LinkedHashSet<String>()
    /** "s:place" / "l:place" once a shortfall there has been announced; cleared on recovery. Lets a place that was already short
     *  at the first look (or before an update that added this) be announced once instead of staying silent. */
    private val told = LinkedHashSet<String>()

    fun update(s: PowerState, placeNames: Map<String, String>, clock: GameClock?, nowMs: Long): List<Alert> {
        if (clock == null) return emptyList()
        val first = !seeded
        val gameDay = clock.gameDayAt(nowMs)
        val out = ArrayList<Alert>()
        fun name(id: String) = placeNames[id] ?: id.replace('_', ' ').replace('/', ' ').trim().replaceFirstChar { it.uppercase() }

        // shortfall and life support: announce a place the first time it is seen short (even at the first look), then each worse step
        val seen = HashSet<String>()
        for (pl in s.places) {
            seen += pl.placeId
            val step = STEPS.indexOfLast { pl.share < it - EPS }
            val before = shortStep[pl.placeId]
            shortStep[pl.placeId] = step
            val sKey = "s:${pl.placeId}"
            if (step >= 0) {
                if (sKey !in told || (before != null && step > before)) {
                    told += sKey
                    val pct = pctText(pl.share)
                    out += Alert(
                        "power_short", Priority.NORMAL, "Power short at ${name(pl.placeId)}",
                        "${name(pl.placeId)} gets only $pct% of the power it needs. Production there may slow.",
                        gameDay, nowMs, "pshort:${pl.placeId}:$step", "/industry", "Power",
                    )
                }
            } else told -= sKey
            val lifeNow = pl.lifeShare < 1.0 - EPS
            lifeShort[pl.placeId] = lifeNow
            val lKey = "l:${pl.placeId}"
            if (lifeNow) {
                if (lKey !in told) {
                    told += lKey
                    val pct = pctText(pl.lifeShare)
                    out += Alert(
                        "power_life_short", Priority.URGENT, "Life support short at ${name(pl.placeId)}",
                        "Life support at ${name(pl.placeId)} gets only $pct% of its power. The crew there is at risk.",
                        gameDay, nowMs, "plife:${pl.placeId}:${nowMs / 3_600_000L}", "/industry", "Power",
                    )
                }
            } else told -= lKey
        }
        shortStep.keys.retainAll(seen); lifeShort.keys.retainAll(seen)
        told.retainAll { it.substringAfter(':') in seen }

        // fuel
        val byPlace = s.plants.filter { it.level > 0 }.groupBy { it.placeId }
        val fuelSeen = HashSet<String>()
        for ((place, plants) in byPlace) {
            for ((kindName, goods, perLevel) in FUELS) {
                val levels = plants.filter { it.kind == kindName }.sumOf { it.level }
                if (levels <= 0) continue
                val good = goods.firstOrNull { s.fuel.containsKey("$place|$it") } ?: goods.first()
                val qty = s.fuel["$place|$good"] ?: 0.0
                val key = "$place|$kindName"
                val rate = s.fuelRate["$place|$good"] ?: 0.0
                // Fusion fuel (helium-3) is also an input of refineries: when other sites use it, the Industry "stock running out"
                // alerts already cover that stock (seen live at Jupiter, 2026-11-20), so this one stays out of the way.
                if (kindName == "fusion" && rate < -EPS) continue
                fuelSeen += key
                // plants burn [perLevel] a level a game day; anything else using the stock (a negative rate) adds to the drain
                // d36: fuel made at the same place (a positive rate) offsets the burn; /industry stock rates do not include the plants' burn
                val drain = perLevel * levels - maxOf(0.0, rate) + maxOf(0.0, -rate)
                val hours = if (drain <= EPS) Double.POSITIVE_INFINITY else qty / drain / clock.timeScale * 24.0
                val crossed = if (hours > marksHours.first()) -1 else marksHours.indexOfLast { hours <= it }
                // d37: one extra, critical warning about 15 minutes before the plants would halt (once per run-down)
                if (hours > CRITICAL_RESET_HOURS) fuelCritical -= key
                else if (hours > 0.0 && hours <= CRITICAL_HOURS && key !in fuelCritical) {
                    fuelCritical += key
                    if (!first) {
                        val fuelName = if (kindName == "fusion") "Helium-3" else "Enriched uranium"
                        out += Alert(
                            "power_fuel_critical", Priority.URGENT, "$fuelName runs out at ${name(place)} in 15 minutes",
                            "$fuelName for the $kindName plants at ${name(place)} runs out in about 15 minutes at full burn. The plants will halt.",
                            gameDay, nowMs, "pfuelc:$key:${nowMs / 3_600_000L}", "/industry", "Power", critical = true,
                        )
                    }
                }
                val before = fuelMark[key]
                if (before == null) {
                    fuelMark[key] = crossed
                } else if (crossed > before) {
                    fuelMark[key] = crossed
                    if (!first && hours > 0.0) {
                        val mark = marksHours[crossed]
                        val fuelName = if (kindName == "fusion") "Helium-3" else "Enriched uranium"
                        out += Alert(
                            if (mark <= 12) "power_fuel_soon" else "power_fuel",
                            if (mark <= 12) Priority.URGENT else Priority.NORMAL,
                            "$fuelName low for the $kindName plants at ${name(place)}",
                            "$fuelName for the $kindName plants at ${name(place)} runs out in ${spoken(hours, mark)} at full burn ($mark h warning).",
                            gameDay, nowMs, "pfuel:$key:$mark", "/industry", "Power",
                        )
                    }
                } else if (crossed < before) {
                    fuelMark[key] = crossed // refilled
                }
            }
        }
        fuelMark.keys.retainAll(fuelSeen)
        fuelCritical.retainAll(fuelSeen)

        seeded = true
        return out
    }

    fun snapshotJson(): String = JSONObject()
        .put("seeded", seeded)
        .put("short", JSONObject().also { j -> shortStep.forEach { (k, v) -> j.put(k, v) } })
        .put("life", JSONObject().also { j -> lifeShort.forEach { (k, v) -> j.put(k, v) } })
        .put("fuel", JSONObject().also { j -> fuelMark.forEach { (k, v) -> j.put(k, v) } })
        .put("told", org.json.JSONArray(told.toList()))
        .put("crit", org.json.JSONArray(fuelCritical.toList()))
        .toString()

    private fun spoken(hours: Double, mark: Int): String {
        val h = if (hours >= mark - 1.0 || hours < 1) mark.toDouble() else hours
        return when {
            hours < 1 -> "under an hour"
            h >= 48 && h % 24 == 0.0 -> "${(h / 24).toLong()} days"
            h >= 24 && h % 24 == 0.0 -> "1 day"
            else -> "about ${maxOf(1L, Math.round(h))} hours".replace("about 1 hours", "about 1 hour")
        }
    }

    private data class Fuel(val plant: String, val goods: Set<String>, val perLevelPerGameDay: Double)

    companion object {
        private const val EPS = 0.001
        /** d27: a share just under 100% must not read "100%": from 99.5% up it is cut (not rounded) to one decimal ("99.8"). */
        fun pctText(share: Double): String {
            val p = share * 100
            return if (p >= 99.5 && p < 100.0) String.format(java.util.Locale.ROOT, "%.1f", Math.floor(p * 10) / 10) else Math.round(p).toString()
        }
        /** The critical warning goes out at this many real hours left (15 minutes); it re-arms once the fuel is back above [CRITICAL_RESET_HOURS]. */
        const val CRITICAL_HOURS = 0.25
        const val CRITICAL_RESET_HOURS = 1.0
        /** `share` below each of these is a step: 1 (any shortfall), 0.9, 0.75, 0.5, 0.25. */
        private val STEPS = listOf(1.0, 0.9, 0.75, 0.5, 0.25)
        private val FUELS = listOf(
            Fuel("fission", PowerState.FISSION_FUEL, 0.01),
            Fuel("fusion", PowerState.FUSION_FUEL, 0.05),
        )

        /** A damaged saved state starts fresh: the next read is a first look (silent). */
        fun restore(json: String): PowerWatcher = PowerWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                o.getJSONObject("short").let { j -> for (k in j.keys()) w.shortStep[k] = j.getInt(k) }
                o.getJSONObject("life").let { j -> for (k in j.keys()) w.lifeShort[k] = j.getBoolean(k) }
                o.getJSONObject("fuel").let { j -> for (k in j.keys()) w.fuelMark[k] = j.getInt(k) }
                o.optJSONArray("told")?.let { a -> for (i in 0 until a.length()) w.told += a.getString(i) }
                o.optJSONArray("crit")?.let { a -> for (i in 0 until a.length()) w.fuelCritical += a.getString(i) }
                w.seeded = o.optBoolean("seeded")
            }.onFailure { w.shortStep.clear(); w.lifeShort.clear(); w.fuelMark.clear(); w.told.clear(); w.fuelCritical.clear(); w.seeded = false }
        }
    }
}
