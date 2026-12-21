package local.solwatch.app.watch

import org.json.JSONObject
import java.util.Locale

/**
 * How a pillar stands. OK = covered and made on the spot. STOCKED = covered for now from goods held or brought in, but not
 * made here (it runs down if nothing keeps making it). WARN = running low. BAD = short. NONE = not needed yet (nothing there
 * to power, feed or crew).
 */
enum class PillarState { OK, STOCKED, WARN, BAD, NONE, UNKNOWN }

data class Pillar(val id: String, val name: String, val state: PillarState, val headline: String, val detail: String = "")

/**
 * The overall verdict for a place. Self-sustained = every pillar that applies is OK (made on the spot). [holdingUp] = nothing is
 * short or low, but at least one pillar only runs on stock (STOCKED). Both are null when something is unknown or nothing applies.
 */
data class PillarReport(val placeId: String, val pillars: List<Pillar>) {
    val applicable: List<Pillar> get() = pillars.filter { it.state != PillarState.NONE }
    val selfSustained: Boolean? get() = when {
        applicable.any { it.state == PillarState.UNKNOWN } -> null
        applicable.isEmpty() -> null
        else -> applicable.all { it.state == PillarState.OK }
    }
    val holdingUp: Boolean? get() = when {
        applicable.any { it.state == PillarState.UNKNOWN } -> null
        applicable.isEmpty() -> null
        else -> applicable.none { it.state == PillarState.WARN || it.state == PillarState.BAD } && applicable.any { it.state == PillarState.STOCKED }
    }
}

/**
 * The self-sustained pillars of one place, read from replies the app already knows how to read. Pure logic.
 *  - Power: `/industry` `power.places[]` (`share`, `lifeShare`: assumed the fraction of needed power and life-support power
 *    delivered; 1 = covered) and `power.plants[]`; fuel days from the notes' burn rates (fission 0.01 t, fusion 0.05 t a
 *    level a game day; Sampled in the advisor notes, not proven).
 *  - Mechanical supplies (good id [MECHANICAL]): the place's stock and its own change a game day (`industry.stock[]`), the
 *    upkeep the sites there ask for (`/industry/flows` `sites[].upkeepPerDay`). Needed once there is any site.
 *  - Organic supplies (good id [ORGANIC], crew food): `/company` `sustainment[]` (`crew`, `needed`, `staffing`,
 *    `supplies {held, drawPerDay, madePerDay, netDaysLeft}`). Needed once there is crew.
 * The list of pillars is data (see [PILLAR_IDS]) so a game change to the goods needs a new id here, not a new design.
 * Thresholds are real days left: BAD under [badBelowDays] (1), WARN under [warnBelowDays] (3, the game's own amber line).
 * UNKNOWN is used when a needed reply is missing. `timeScale` is game days per real day (24 in the game's clock).
 */
object PillarCheck {
    const val MECHANICAL = "supplies"
    const val ORGANIC = "crew_supplies"
    val PILLAR_IDS = listOf("power", "mechanical", "organic")

    /**
     * What the sites at [place] can make of [goodIds] a game day, from `/industry/flows` `sites[]`. A site held only by our own
     * choice (`heldBy` none, "keepLimit" = full at our keep limit, "paused") counts at its full `nominalPerDay`: it is able and
     * stopped on purpose, so it does not make the place less self-sustained. A site held by something it lacks ("input",
     * "staffing", "upkeep") counts at what it really outputs. Null when the flows were not read.
     */
    fun capacity(flows: JSONObject?, place: String, vararg goodIds: String): Double? {
        val arr = flows?.optJSONArray("sites") ?: return null
        var sum = 0.0
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            if (m.optString("placeId") != place || m.optString("goodId") !in goodIds) continue
            val held = if (m.isNull("heldBy")) "" else m.optString("heldBy", "")
            sum += if (held.isEmpty() || held == "keepLimit" || held == "paused") m.optDouble("nominalPerDay", 0.0) else m.optDouble("outputPerDay", 0.0)
        }
        return sum
    }

    fun check(
        placeId: String, industryBody: String?, flowsBody: String?, companyBody: String?,
        goodNames: Map<String, String> = emptyMap(), timeScale: Double = 24.0, badBelowDays: Double = 1.0, warnBelowDays: Double = 3.0,
    ): PillarReport {
        val industry = industryBody?.let { runCatching { JSONObject(it) }.getOrNull() }
        val flows = flowsBody?.let { runCatching { JSONObject(it) }.getOrNull() }
        val company = companyBody?.let { runCatching { JSONObject(it) }.getOrNull() }
        return PillarReport(
            placeId,
            listOf(
                power(placeId, industry, flows, company, timeScale, badBelowDays, warnBelowDays),
                mechanical(placeId, industry, flows, goodNames[MECHANICAL] ?: "Mechanical supplies", timeScale, badBelowDays, warnBelowDays),
                organic(placeId, company, flows, goodNames[ORGANIC] ?: "Organic supplies", timeScale, badBelowDays, warnBelowDays),
            ),
        )
    }

    private fun power(place: String, industry: JSONObject?, flows: JSONObject?, company: JSONObject?, scale: Double, bad: Double, warn: Double): Pillar {
        val name = "Power"
        val p = industry?.optJSONObject("power") ?: return Pillar("power", name, PillarState.UNKNOWN, "Power data was not read.")
        val plants = p.optJSONArray("plants")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            .filter { it.optString("placeId") == place && it.optInt("level", 0) > 0 }
        val row = p.optJSONArray("places")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            .firstOrNull { it.optString("placeId") == place }
        val hasSites = industry.optJSONObject("industry")?.optJSONArray("sites")?.let { a ->
            (0 until a.length()).any { a.optJSONObject(it)?.optString("regionId") == place }
        } ?: false
        if (plants.isEmpty() && row == null) {
            return if (hasSites) Pillar("power", name, PillarState.BAD, "Sites here but no power plant.", "Off Earth, operations run only as far as the place has power.")
            else Pillar("power", name, PillarState.NONE, "No power plant and nothing to power yet.")
        }
        val kinds = plants.groupBy { it.optString("kind") }.map { (k, v) -> "$k ${v.sumOf { it.optInt("level", 0) }}" }.sorted().joinToString(", ")
        val share = row?.optDouble("share", 1.0) ?: 1.0
        val life = row?.optDouble("lifeShare", 1.0) ?: 1.0
        // fuel: days at full burn, in real days
        val stock = industry.optJSONObject("industry")?.optJSONArray("stock")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            .filter { it.optString("regionId") == place }
        fun qty(vararg ids: String) = stock.filter { it.optString("goodId") in ids }.sumOf { it.optDouble("qty", 0.0) }
        val fissionLevels = plants.filter { it.optString("kind") == "fission" }.sumOf { it.optInt("level", 0) }
        val fusionLevels = plants.filter { it.optString("kind") == "fusion" }.sumOf { it.optInt("level", 0) }
        var fuelDays: Double? = null
        var fuelNote = ""
        if (fissionLevels > 0) {
            val d = qty("nuclear_fuel") / (0.01 * fissionLevels) / scale
            // fuel the sites here make (what they really output) against what the plants burn and other sites use
            val fl = flows?.optJSONArray("sites")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty().filter { it.optString("placeId") == place }
            val netFuel = if (flows == null) null else fl.filter { it.optString("goodId") == "nuclear_fuel" }.sumOf { it.optDouble("outputPerDay", 0.0) } -
                0.01 * fissionLevels - fl.sumOf { it.optJSONObject("inputsPerDay")?.optDouble("nuclear_fuel", 0.0) ?: 0.0 }
            if (netFuel != null && netFuel >= -1e-9) fuelNote = "Enriched uranium is made here faster than it is used (net ${String.format(Locale.ROOT, "%+.2f", netFuel)} t a game day)."
            else { fuelDays = if (netFuel != null) qty("nuclear_fuel") / -netFuel / scale else d; fuelNote = "Enriched uranium lasts about ${days(fuelDays)}" + (if (netFuel != null) " counting what is made here." else " (0.01 t a level a game day, from the notes).") }
        }
        if (fusionLevels > 0) {
            val d = qty("he3", "helium_3") / (0.05 * fusionLevels) / scale
            fuelDays = if (fuelDays == null) d else minOf(fuelDays, d)
            fuelNote += (if (fuelNote.isEmpty()) "" else " ") + "Helium-3 lasts about ${days(d)}."
        }
        // fuel counts as made here when a site at the place makes it (fission fuel, helium-3); solar and batteries need none
        val siteRows = industry.optJSONObject("industry")?.optJSONArray("sites")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            .filter { it.optString("regionId") == place && it.optInt("level", 0) > 0 }
        fun makesFuel(need: Double, vararg ids: String): Boolean {
            val cap = capacity(flows, place, *ids) ?: return siteRows.any { it.optString("goodId") in ids } // flows not read: any site will do
            return cap >= need
        }
        val fuelMissing = (fissionLevels > 0 && !makesFuel(0.01 * fissionLevels, "nuclear_fuel")) ||
            (fusionLevels > 0 && !makesFuel(0.05 * fusionLevels, "he3", "helium_3"))
        // Before power.rulesDay the game's own share stays 1, so a plant that makes less than the sites draw is judged by the app's own sum.
        // Once the rules are live (rulesDay null, seen 2026-11-29) the game's share is the truth: it counts batteries and solar, which the sum does not.
        val live = p.has("rulesDay") && p.isNull("rulesDay")
        val people = company?.optJSONArray("sustainment")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty().firstOrNull { it.optString("placeId") == place }?.optDouble("crew", 0.0) ?: 0.0
        val kids = company?.optJSONObject("people")?.optJSONObject(place)?.let { it.optDouble("children", 0.0) + it.optDouble("settlers", 0.0) } ?: 0.0
        val card = PowerRules.powerCard(plants, siteRows, people + kids)
        val building = plants.mapNotNull { it.optInt("buildingLevel", 0).takeIf { b -> b > 0 } }.maxOrNull()
        val short = !live && card.net < -0.005 && card.made > 0
        val state = when {
            life < 0.999 -> PillarState.BAD
            share < 0.999 -> PillarState.BAD
            short && building != null -> PillarState.WARN
            short -> PillarState.BAD
            fuelDays != null && fuelDays < bad -> PillarState.BAD
            fuelDays != null && fuelDays < warn -> PillarState.WARN
            fuelMissing -> PillarState.STOCKED
            else -> PillarState.OK
        }
        val head = when {
            life < 0.999 -> "Life support gets only ${pct(life)} of its power."
            share < 0.999 -> "Gets only ${pct(share)} of the power it needs." + (if (live) " (the game's own figure)" else "")
            short -> "Short ${String.format(Locale.ROOT, "%.1f", -card.net)} MW: the plants make ${String.format(Locale.ROOT, "%.0f", card.made)} MW and the sites and people draw ${String.format(Locale.ROOT, "%.1f", card.drawn)} MW (the app's sum)." +
                (if (building != null) " Plant level $building is being built." else "")
            state == PillarState.STOCKED -> "Covered, on fuel held here (not made here)."
            else -> "Covered."
        }
        val sumNote = if (live && (share < 0.999 || card.net < -0.005) && card.made + card.drawn > 0)
            "The app's own sum: plants make ${String.format(Locale.ROOT, "%.0f", card.made)} MW, sites and people draw ${String.format(Locale.ROOT, "%.1f", card.drawn)} MW (batteries and solar not counted)." else ""
        return Pillar("power", name, state, head, listOf(if (kinds.isEmpty()) "No plants listed." else "Plants: $kinds.", fuelNote, sumNote).filter { it.isNotEmpty() }.joinToString(" "))
    }

    private fun mechanical(place: String, industry: JSONObject?, flows: JSONObject?, label: String, scale: Double, bad: Double, warn: Double): Pillar {
        if (industry == null) return Pillar("mechanical", label, PillarState.UNKNOWN, "Industry data was not read.")
        val sites = flows?.optJSONArray("sites")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty().filter { it.optString("placeId") == place }
        val upkeep = sites.sumOf { it.optJSONObject("upkeepPerDay")?.optDouble(MECHANICAL, 0.0) ?: 0.0 }
        val row = industry.optJSONObject("industry")?.optJSONArray("stock")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            .firstOrNull { it.optString("regionId") == place && it.optString("goodId") == MECHANICAL }
        val have = row?.optDouble("qty", 0.0) ?: 0.0
        val rate = row?.optDouble("rate", 0.0) ?: 0.0
        if (flows == null) return Pillar("mechanical", label, PillarState.UNKNOWN, "Upkeep data was not read.")
        if (sites.isEmpty()) return Pillar("mechanical", label, PillarState.NONE, "No sites here yet, so nothing to keep supplied.")
        val detail = "Held ${t(have)}, upkeep ${t(upkeep)} a game day, stock changes ${signed(rate)} a game day."
        return when {
            have <= 0.0 && upkeep > 0.0 -> Pillar("mechanical", label, PillarState.BAD, "None held; the sites need ${t(upkeep)} a game day.", detail)
            rate >= -1e-9 -> Pillar("mechanical", label, PillarState.OK, "Made here: stock is steady or growing (${t(have)} held).", detail)
            (capacity(flows, place, MECHANICAL) ?: 0.0) >= upkeep && upkeep > 0.0 ->
                Pillar("mechanical", label, PillarState.OK, "Made here: the works can cover the upkeep (${t(capacity(flows, place, MECHANICAL) ?: 0.0)} a game day of capacity).", detail)
            else -> {
                val d = have / -rate / scale
                val state = if (d < bad) PillarState.BAD else if (d < warn) PillarState.WARN else PillarState.STOCKED
                Pillar("mechanical", label, state, "Held stock only: about ${days(d)} left at today's use.", detail)
            }
        }
    }

    private fun organic(place: String, company: JSONObject?, flows: JSONObject?, label: String, scale: Double, bad: Double, warn: Double): Pillar {
        if (company == null) return Pillar("organic", label, PillarState.UNKNOWN, "Company data was not read.")
        val row = company.optJSONArray("sustainment")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            .firstOrNull { it.optString("placeId") == place }
        val crew = row?.optDouble("crew", 0.0) ?: 0.0
        if (row == null || crew <= 0.0) return Pillar("organic", label, PillarState.NONE, "No crew here yet, so no food needed.")
        val needed = row.optDouble("needed", 0.0)
        val s = row.optJSONObject("supplies")
        val crewLine = "Crew ${crew.toInt()} of ${needed.toInt()} needed."
        if (s == null) return Pillar("organic", label, PillarState.UNKNOWN, "No supplies figure for this place.", crewLine)
        val held = s.optDouble("held", 0.0)
        // the game's draw counts adults only: add the children and settlers at the same rate per person (1.05 kg a person a game day, 0.67 at Tros)
        val kids = company.optJSONObject("people")?.optJSONObject(place)?.let { it.optDouble("children", 0.0) + it.optDouble("settlers", 0.0) } ?: 0.0
        val draw = maxOf(s.optDouble("drawPerDay", 0.0), (crew + kids) * PowerRules.kgPerPerson(place) / 1000.0)
        val made = s.optDouble("madePerDay", 0.0)
        val net = if (s.isNull("netDaysLeft")) null else (s.opt("netDaysLeft") as? Number)?.toDouble()
        val detail = "$crewLine Held ${t(held)}, eaten ${t(draw)} and made ${t(made)} a game day."
        if (net == null) return Pillar("organic", label, PillarState.OK, "Made on site: it covers what the crew eats.", detail)
        // production that is stopped only by our own keep limit (or paused) still counts: the place makes its own
        val cap = capacity(flows, place, ORGANIC)
        if (cap != null && cap > 0.0 && cap >= draw) {
            return Pillar("organic", label, PillarState.OK, "Made here: the refinery can cover the crew (${t(cap)} a game day of capacity); it is idle while the stock sits at the keep limit.", detail)
        }
        val d = (if (draw > made) minOf(net, held / (draw - made)) else net) / scale
        val state = if (d < bad) PillarState.BAD else if (d < warn) PillarState.WARN else PillarState.STOCKED
        return Pillar("organic", label, state, "Held stock only: about ${days(d)} left.", detail)
    }

    private fun pct(x: Double) = PowerWatcher.pctText(x) + "%"
    private fun t(x: Double) = if (x > 0.0 && x < 0.1) String.format(Locale.ROOT, "%.0f", x * 1000) + " kg" else (if (x >= 100) String.format(Locale.ROOT, "%,.0f", x) else String.format(Locale.ROOT, "%,.1f", x)) + " t"
    private fun signed(x: Double) = (if (x >= 0) "+" else "-") + t(Math.abs(x))
    private fun days(d: Double) = if (d >= 365) "over a year" else if (d >= 2) "${Math.round(d)} real days" else "${Math.round(d * 24)} real hours"
}
