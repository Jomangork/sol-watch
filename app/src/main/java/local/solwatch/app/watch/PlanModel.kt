package local.solwatch.app.watch

import org.json.JSONObject
import java.util.Locale

/** What the plan can read about one place. Parsed from `/industry` and `/company` (see [PlanFacts.parse]). */
class PlanFacts(
    val placeId: String,
    val ours: Boolean,
    /** Sites here: kind (mine, refinery, factory), good, level, level being built (null = none building). */
    val sites: List<SiteFact>,
    /** Power plants here: kind, level, level being built. */
    val plants: List<SiteFact>,
    val stock: Map<String, Double>,
    val crew: Double,
    val habitatLevel: Int,
    val pillars: PillarReport?,
    /** Mechanical supplies the sites here use a game day (from the flows); null when unknown or no sites. */
    val upkeep: Double? = null,
    /** Mechanical supplies a game day per site level across all our sites (an estimate for planning); null when unknown. */
    val upkeepPerLevel: Double? = null,
    /** Tonnes of organic supplies the crew would eat over the upkeep buffer (crew now, planned crew or the 6 a landing brings, whichever is most). */
    val organicTargetT: Double? = null,
    /** Tonnes of mechanical supplies to hold over the buffer: typed figure, else today's upkeep, else an estimate from our own sites; null if none of those is known. */
    val mechanicalTargetT: Double? = null,
    /** Tonnes of enriched uranium to hold for the fission levels here (or planned, or one level at least) over the buffer. */
    val fuelTargetT: Double? = null,
    /** The upkeep buffer in game days (real days x 24). */
    val bufferGameDays: Double = 48.0,
) {
    class SiteFact(val kind: String, val goodId: String, val level: Int, val building: Int?)

    companion object {
        fun parse(placeId: String, ours: Boolean, industryBody: String?, companyBody: String?, pillars: PillarReport?, flowsBody: String? = null, kit: KitSettings = KitSettings()): PlanFacts {
            val ind = industryBody?.let { runCatching { JSONObject(it) }.getOrNull() }
            val com = companyBody?.let { runCatching { JSONObject(it) }.getOrNull() }
            fun rows(o: JSONObject?, vararg path: String): List<JSONObject> {
                var cur: JSONObject? = o
                for (i in 0 until path.size - 1) cur = cur?.optJSONObject(path[i])
                val a = cur?.optJSONArray(path.last()) ?: return emptyList()
                return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            }
            fun building(m: JSONObject) = if (m.isNull("buildingLevel")) null else (m.opt("buildingLevel") as? Number)?.toInt()
            val sites = rows(ind, "industry", "sites").filter { it.optString("regionId") == placeId }
                .map { SiteFact(it.optString("kind"), it.optString("goodId"), it.optInt("level", 0), building(it)) }
            val plants = rows(ind, "power", "plants").filter { it.optString("placeId") == placeId }
                .map { SiteFact(it.optString("kind"), "", it.optInt("level", 0), building(it)) }
            val stock = HashMap<String, Double>()
            for (s in rows(ind, "industry", "stock")) if (s.optString("regionId") == placeId) stock[s.optString("goodId")] = s.optDouble("qty", 0.0)
            val flows = flowsBody?.let { runCatching { JSONObject(it) }.getOrNull() }
            val flowSites = rows(flows, "sites").filter { it.optString("placeId") == placeId }
            val upkeep = if (flows == null || flowSites.isEmpty()) null else flowSites.sumOf { it.optJSONObject("upkeepPerDay")?.optDouble(PillarCheck.MECHANICAL, 0.0) ?: 0.0 }
            val levelById = rows(ind, "industry", "sites").associate { it.optLong("id") to it.optInt("level", 0) }
            var upSum = 0.0; var lvlSum = 0
            for (fs in rows(flows, "sites")) {
                val lv = levelById[fs.optLong("siteId")] ?: 0
                if (lv <= 0) continue
                upSum += fs.optJSONObject("upkeepPerDay")?.optDouble(PillarCheck.MECHANICAL, 0.0) ?: 0.0
                lvlSum += lv
            }
            val perLevel = if (lvlSum > 0) upSum / lvlSum else null
            val crewNow = rows(com, "sustainment").firstOrNull { it.optString("placeId") == placeId }?.optDouble("crew", 0.0) ?: 0.0
            val gameDays = kit.bufferDays * KitPlanner.GAME_DAYS_PER_REAL_DAY
            val organicTarget = kit.organicT ?: (maxOf(crewNow, kit.crew.toDouble(), 6.0) * PowerRules.kgPerPerson(placeId) / 1000.0 * gameDays)
            val mechTarget = kit.mechanicalT ?: upkeep?.let { it * gameDays } ?: perLevel?.let { it * maxOf(1, kit.count(KitCatalog.STANDARD)) * gameDays }
            val fissionNow = plants.filter { it.kind == "fission" }.sumOf { it.level }
            val fuelTarget = maxOf(fissionNow, kit.count("fission"), 1) * KitPlanner.FUEL_T_PER_LEVEL_GAME_DAY * gameDays
            val row = rows(com, "sustainment").firstOrNull { it.optString("placeId") == placeId }
            return PlanFacts(
                placeId, ours, sites, plants, stock, row?.optDouble("crew", 0.0) ?: 0.0,
                if (row == null || row.isNull("habitatLevel")) 0 else row.optInt("habitatLevel", 0), pillars, upkeep, perLevel, organicTarget, mechTarget, fuelTarget, gameDays,
            )
        }
    }
}

/** One readable condition. A step with no readable condition does not belong in a plan (no manual ticks). */
sealed interface Cond {
    /** A mine, refinery or factory of [goodId] at level [level] or more (kind: "mine", "refinery", "factory"). */
    data class Site(val kind: String, val goodId: String, val level: Int) : Cond
    /** A power plant of [kind] (fission, fusion, solar, battery) at [level] or more. */
    data class Plant(val kind: String, val level: Int) : Cond
    data class Stock(val goodId: String, val qty: Double) : Cond
    data class Crew(val n: Int) : Cond
    data class Habitat(val level: Int) : Cond
    object Claimed : Cond
    /** Enough of a supply held at the place to last the upkeep buffer: `crew_supplies` (organic) or `supplies` (mechanical). */
    data class Supply(val goodId: String, val levels: Int = 0) : Cond
    /** A pillar from [PillarCheck] is OK or running on stock. A place with nothing there yet does not pass. */
    data class PillarOk(val id: String) : Cond
}

enum class StepState { DONE, BUILDING, TODO, UNKNOWN }

/** [kit] is a [KitCatalog] id when the step needs a kit built (shown as what to bring); [hint] says in plain words what it takes. */
data class Step(val title: String, val cond: Cond, val kit: String? = null, val hint: String = "")
data class Stage(val title: String, val steps: List<Step>)
/** [notes] are plain-words findings for the plot (for example what it cannot make for lack of a deposit); they are not steps. */
data class Phase(val id: Int, val title: String, val why: String, val stages: List<Stage>, val notes: List<String> = emptyList())

/** [left] is how many kits the step still needs (a plant step asks for several levels at once). */
data class StepResult(val step: Step, val state: StepState, val now: String, val left: Int = 1)
data class StageResult(val stage: Stage, val steps: List<StepResult>) {
    val done: Int get() = steps.count { it.state == StepState.DONE }
}
data class PhaseResult(val phase: Phase, val stages: List<StageResult>) {
    val done: Int get() = stages.sumOf { it.done }
    val total: Int get() = stages.sumOf { it.steps.size }
}

/**
 * The plan: Phase, then Stage (at most [MAX_STEPS] steps), then Step. Phases 0 to 4 follow the brainstorm and can be skipped
 * by the player (kept outside this file). Every step is a condition read from the game; there are no manual ticks.
 * The default template is only a starting suggestion, built from the Ganymede plan: it is data, so it can be changed without
 * touching the checking code. Phase 4 (link and export) is parked and has no steps yet.
 */
object PlanModel {
    const val MAX_STEPS = 10

    private val BASE: List<Phase> = listOf(
        Phase(
            0, "Claim, kit and supplies", "Hold the plot, land the first crew, and have the kit and the supplies to keep everything running until Phase 1 is done.",
            listOf(
                Stage("Claim and crew", listOf(
                    Step("Plot is ours", Cond.Claimed, hint = "Land a cargo pod with a mission: every mission claims a plot nobody holds. Allies share a claim, so founding something here makes it ours."),
                    Step("Habitat level 1", Cond.Habitat(1), hint = "The Colony start mission lands a habitat and 6 crew. Habitat levels can also be added from the place's Habitat card."),
                    Step("Six crew landed", Cond.Crew(6), hint = "Colony start lands 6 crew. More come in crew pods (4 seats each) from your station."),
                )),
                Stage("Kit at the plot", listOf(
                    Step("8 structures held", Cond.Stock("structure", 8.0), hint = "Ship them here. A standard kit is 8 structures, 4 power units and 2 avionics for each building."),
                    Step("4 power units held", Cond.Stock("power_unit", 4.0), hint = "Ship them here, as part of the standard kit."),
                    Step("2 avionics held", Cond.Stock("avionics", 2.0), hint = "Ship them here, as part of the standard kit."),
                )),
                Stage("Supplies until Phase 1", listOf(
                    Step("Organic supplies for the crew", Cond.Supply(PillarCheck.ORGANIC), hint = "Crew eat organic supplies from the day they land. A Colony start pod brings 365 days; if you ship crew yourself, ship their food too. The Kit planner counts it."),
                    Step("Enriched uranium for the first plant", Cond.Supply("nuclear_fuel"), hint = "A fission plant burns 0.01 t of enriched uranium a level a game day, and without power nothing runs off Earth. Bring enough to last until the fuel refinery is built. The Kit planner counts it when you add fission levels."),
                    Step("Mechanical supplies for upkeep and builds", Cond.Supply(PillarCheck.MECHANICAL), hint = "Builds and sites use mechanical supplies, and off Earth everything stops when they run out. Bring enough to last until Phase 1 is done. The Kit planner counts it."),
                )),
            ),
        ),
        Phase(
            1, "Sustain", "Every pillar green: power, mechanical supplies, and organic supplies once there is crew.",
            listOf(
                Stage("Power", listOf(
                    Step("A fission plant", Cond.Plant("fission", 1), kit = "fission", hint = "A fission plant burns 0.01 t of enriched uranium a level a game day, so bring fuel or build a fuel refinery."),
                    Step("Power covers the place", Cond.PillarOk("power"), hint = "Add plant levels until the place gets all the power it needs. Off Earth, sites and crew run only as far as there is power."),
                )),
                Stage("Supplies", listOf(
                    Step("Mechanical supplies holding up", Cond.PillarOk("mechanical"), hint = "Every site eats mechanical supplies each day. Ship some, or build the mechanical supplies refinery or factory (listed below under Upkeep goods, with what feeds it)."),
                    Step("Organic supplies holding up", Cond.PillarOk("organic"), hint = "Crew eat organic supplies (about 1.05 kg a person a game day (children count too)). Ship them with the crew, or build a greenhouse refinery."),
                )),
            ),
        ),
        Phase(
            2, "Make its own kits", "Parts made on the spot instead of shipped.",
            listOf(
                Stage("Kit factories", listOf(
                    Step("Structure factory", Cond.Site("factory", "structure", 1), kit = KitCatalog.STANDARD, hint = "Needs power and mechanical supplies for upkeep."),
                    Step("Power unit factory", Cond.Site("factory", "power_unit", 1), kit = KitCatalog.STANDARD, hint = "Needs power and mechanical supplies for upkeep."),
                    Step("Avionics factory", Cond.Site("factory", "avionics", 1), kit = KitCatalog.STANDARD, hint = "Needs power and mechanical supplies for upkeep."),
                )),
            ),
        ),
        Phase(
            3, "Local industry", "Turn the plot's deposits into goods, and make its own mechanical supplies.",
            listOf(
                Stage("Mechanical supplies", listOf(
                    Step("Mechanical supplies refinery", Cond.Site("refinery", "supplies", 1), kit = KitCatalog.STANDARD, hint = "Makes mechanical supplies from metal or volatile ices, so it needs those mined here or shipped in."),
                    Step("Mechanical supplies factory", Cond.Site("factory", "supplies", 1), kit = KitCatalog.STANDARD, hint = "Works with the refinery above."),
                )),
                Stage("Metals", listOf(
                    Step("Iron-nickel mine", Cond.Site("mine", "iron_nickel", 1), kit = KitCatalog.STANDARD, hint = "Only where the plot has iron-nickel in its deposits."),
                    Step("Steel refinery", Cond.Site("refinery", "steel", 1), kit = KitCatalog.STANDARD, hint = "Needs iron-nickel from a mine here."),
                )),
            ),
        ),
        Phase(4, "Link and export", "Parked: linking plots into groups and shipping out. No steps yet.", emptyList()),
    )

    /**
     * Power. A fission plant level makes 10 MW (glossary). What the sites draw, per built level (checked against the game's own
     * Power card of two colonies, 2026-11-22): mine 2 MW, refinery 5 MW, factory 3 MW; people 0.01 MW each. Life support is
     * people only (0.01 MW each: the Power card's "Life support" line is the crew's own draw; the earlier 0.3 MW was about 30 people).
     * A mass driver keeps drawing power for its last shot (tonnes x 0.4 / 24 MW). A fusion level makes 50 MW (kit 40 structures, 20 power units, 4 avionics;
     * needs the fusion_torch_drive research; its fuel is NOT verified). All of this is the app's own sum, not a figure the game gives.
     */
    const val PLANT_MW = 10.0
    const val FUSION_MW = 50.0
    /** The crew a plan assumes before the player types one (a Colony start lands 6). */
    const val DEFAULT_CREW = 6

    /** The crew really at the place now, from the company's sustainment rows (0 when not read or none there). */
    fun realCrew(companyBody: String?, placeId: String): Int {
        val a = companyBody?.let { runCatching { JSONObject(it) }.getOrNull() }?.optJSONArray("sustainment") ?: return 0
        for (i in 0 until a.length()) {
            val m = a.optJSONObject(i) ?: continue
            if (m.optString("placeId") == placeId) return Math.round(m.optDouble("crew", 0.0)).toInt()
        }
        return 0
    }
    const val MW_MINE = PowerRules.MW_MINE
    const val MW_REFINERY = PowerRules.MW_REFINERY
    const val MW_FACTORY = PowerRules.MW_FACTORY

    /** Kept for the old flat estimate that the Kit planner text still names; the plan itself now sums per kind (see [phaseMw]). */
    const val DRAW_MW_PER_LEVEL = 3.3

    /** Fission levels that cover [mw] (at least one). */
    fun plantLevelsForMw(mw: Double): Int = maxOf(1, Math.ceil(mw / PLANT_MW - 1e-9).toInt())

    /** The draw in MW of the levels one phase builds, by kind (mines 2, refineries 5, factories 3). */
    fun phaseMw(p: Phase): Double = p.stages.flatMap { it.steps }.sumOf { st ->
        val c = st.cond as? Cond.Site
        when (c?.kind) { "mine" -> c.level * MW_MINE; "refinery" -> c.level * MW_REFINERY; "factory" -> c.level * MW_FACTORY; else -> 0.0 }
    }

    /** Fission levels that cover [mw] with a margin: one level more once the draw is a level or more (a smaller draw already has spare in its one level). */
    fun plantLevelsWithMargin(mw: Double): Int = plantLevelsForMw(mw) + if (mw >= PLANT_MW) 1 else 0

    /** Draw in MW once [p] is done: the crew's power, a mass driver's last shot, and every site level up to and including [p]. */
    fun drawMwUpTo(phases: List<Phase>, p: Phase, crew: Int = DEFAULT_CREW, driverMw: Double = 0.0): Double =
        crew * PowerRules.MW_PER_PERSON + driverMw + phases.filter { it.id <= p.id }.sumOf { phaseMw(it) }

    /** What the plan can read about mass drivers at a place: power now (from `lastLaunchT`, however old) and a note when it is not counted. */
    class DriverPower(val mw: Double, val note: String?)

    /** `/industry` `surface.drivers[]` at [placeId]. Null when there is no driver there. Asgard-style drivers that never fired read 0 tonnes. */
    fun driverPower(industryBody: String?, placeId: String): DriverPower? {
        val arr = industryBody?.let { runCatching { JSONObject(it).optJSONObject("surface")?.optJSONArray("drivers") }.getOrNull() } ?: return null
        var found = false
        var mw = 0.0
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            if (d.optString("placeId") != placeId) continue
            found = true
            mw += PowerRules.driverMw(d.optDouble("lastLaunchT", 0.0))
        }
        if (!found) return null
        val note = if (mw <= 0.0) "A mass driver here has not fired yet: driver power is not counted. It will add about ${String.format(Locale.ROOT, "%.1f", PowerRules.driverMw(1000.0))} MW for every 1,000 t a day it fires." else null
        return DriverPower(mw, note)
    }

    /** Every level this phase builds, mines included: they all draw power. */
    fun siteLevels(p: Phase): Int = p.stages.flatMap { it.steps }.sumOf { (it.cond as? Cond.Site)?.level ?: 0 }

    private fun plantStep(level: Int, why: String) = Step(
        "Fission plant, level $level", Cond.Plant("fission", level), kit = "fission",
        hint = "$why Level $level is $level x 2 nuclear reactors and makes ${(level * PLANT_MW).toInt()} MW; it burns ${String.format(Locale.ROOT, "%.2f", level * KitPlanner.FUEL_T_PER_LEVEL_GAME_DAY)} t of enriched uranium a game day. Plant levels add up across the plot." +
            if (level >= 6) " Above about 60 MW a fusion plant is an option: a fusion level makes ${FUSION_MW.toInt()} MW for 40 structures, 20 power units and 4 avionics, and needs the fusion_torch_drive research (its fuel is not verified)." else "",
    )

    /** The generic plan (no plot data), with the power plant levels each phase needs. */
    val DEFAULT: List<Phase> = withPower(BASE)

    private fun nice(id: String) = ChainPlanner.nice(id)

    private fun stepFor(n: ChainNode, extra: String = ""): Step {
        val noun = when (n.kind) { "mine" -> "mine"; "refinery" -> "refinery"; else -> "factory" }
        return Step("${nice(n.good)} $noun, level ${n.level}", Cond.Site(n.kind, n.good, n.level), kit = KitCatalog.STANDARD, hint = (n.why + extra).trim())
    }

    private fun stagesFor(prefix: String, nodes: List<ChainNode>, extra: (ChainNode) -> String = { "" }): List<Stage> =
        listOf("mine" to "$prefix: mines", "refinery" to "$prefix: refineries", "factory" to "$prefix: factories").mapNotNull { (kind, title) ->
            val steps = nodes.filter { it.kind == kind }.map { stepFor(it, extra(it)) }
            if (steps.isEmpty()) null else Stage(title, steps.take(MAX_STEPS))
        }

    /**
     * The plan for one plot, built from the game's recipes and the plot's deposits (see [ChainPlanner]). Falls back to
     * [DEFAULT] when the recipes were not read.
     *  - Phase 1 (sustain) gets the buildings that make its own upkeep goods: mechanical supplies (the volatiles refinery route,
     *    else the factory route) and organic supplies (the greenhouse). A plot that lacks the deposits for one of them cannot
     *    make it: that goes into the phase's notes, and the pillar can then only run on shipped stock.
     *  - Phase 2 (own kits) gets the structure, power unit and avionics factories with the refineries and mines behind them,
     *    each at the level that feeds a level-1 factory. A building already needed by Phase 1 stays in Phase 1.
     *  - Phase 3 (local industry) is what is left: the other deposits of the plot, as level-1 mines.
     */
    /** What the plan takes besides the game's recipes and places: the crew, a mass driver's power, a note about it, and the output factor read live at the place. */
    data class PlanInputs(val crew: Int = DEFAULT_CREW, val driverMw: Double = 0.0, val driverNote: String? = null, val mult: Double = ChainPlanner.MULT)

    /** Fission levels the fuel is sized for on the first pass; a second pass uses the plan's own number when it is higher. */
    private const val FUEL_SIZING_LEVELS = 8

    fun build(recipesBody: String?, placesBody: String?, placeId: String, inputs: PlanInputs = PlanInputs()): List<Phase> {
        val recipes = ChainPlanner.parse(recipesBody)
        if (recipes.isEmpty()) return DEFAULT
        val dep = ChainPlanner.deposits(placesBody, placeId)
        if (dep.isEmpty()) return DEFAULT
        val first = buildWith(recipes, dep, placesBody, placeId, inputs, FUEL_SIZING_LEVELS)
        val need = first.maxOf { plantLevelFor(first, it) }
        return if (need > FUEL_SIZING_LEVELS) buildWith(recipes, dep, placesBody, placeId, inputs, need) else first
    }

    /** "Name, Name have the deposit: ..." for refined goods this plot cannot make because a raw ore has no deposit here. */
    private fun receivedNote(shipped: List<ShippedInput>, placesBody: String?, placeId: String): String? {
        val refined = shipped.filter { it.missingRaw != null }
        if (refined.isEmpty()) return null
        return refined.joinToString(" ") { s ->
            val raw = s.missingRaw!!
            val who = ChainPlanner.neighboursWith(placesBody, placeId, raw)
            val tail = if (who.isEmpty()) "no other plot on this body has it, so ship ${nice(s.good).lowercase()} in."
            else "${who.joinToString(", ")} ${if (who.size == 1) "has" else "have"} it: ask for the refined ${nice(s.good).lowercase()} by rail."
            "${nice(s.good)}: this plot has no deposit of ${nice(raw).lowercase()}, so it gets it from elsewhere; $tail"
        }
    }

    private fun buildWith(recipes: List<ChainPlanner.Recipe>, dep: Map<String, Int>, placesBody: String?, placeId: String, inputs: PlanInputs, fuelLevels: Int): List<Phase> {
        val mult = inputs.mult

        // phase 1 goals: take the first route that needs nothing shipped
        val notes1 = ArrayList<String>()
        val goals1 = ArrayList<ChainGoal>()
        val mechRoutes = listOf(ChainGoal("supplies", "refinery", 1), ChainGoal("supplies", "factory", 1))
        val mechOk = mechRoutes.firstOrNull { ChainPlanner.chain(recipes, dep, listOf(it), mult = mult).shipped.isEmpty() }
        if (mechOk != null) goals1 += mechOk else {
            val best = mechRoutes.map { it to ChainPlanner.chain(recipes, dep, listOf(it), mult = mult).shipped }.minByOrNull { it.second.size }
            val lacks = best?.second?.joinToString(", ") { nice(it.missingRaw ?: it.good).lowercase() } ?: "inputs"
            val who = best?.second?.mapNotNull { it.missingRaw }?.flatMap { ChainPlanner.neighboursWith(placesBody, placeId, it) }?.distinct().orEmpty()
            notes1 += "Mechanical supplies cannot be made here: this plot has no deposit of $lacks, which every route needs. " +
                (if (who.isEmpty()) "They have to be shipped in for good." else "${who.joinToString(", ")} on this body can send what it makes by rail; otherwise ship them in.")
        }
        // the fuel need is what the fission plants burn (0.01 t a level a game day), not what a level-1 refinery makes flat out
        val fuelGoal = ChainGoal("nuclear_fuel", "refinery", 1, perDay = fuelLevels * KitPlanner.FUEL_T_PER_LEVEL_GAME_DAY)
        val fuelChain = ChainPlanner.chain(recipes, dep, listOf(fuelGoal), mult = mult)
        if (recipes.any { it.output == "nuclear_fuel" && it.where == "surface" } && fuelChain.shipped.isEmpty()) goals1 += fuelGoal else {
            val lacks = fuelChain.shipped.joinToString(" and ") { nice(it.missingRaw ?: it.good).lowercase() }.ifEmpty { "kreep" }
            val who = fuelChain.shipped.mapNotNull { it.missingRaw ?: it.good }.flatMap { ChainPlanner.neighboursWith(placesBody, placeId, it) }.distinct()
            notes1 += "Enriched uranium cannot be made here: this plot has no deposit of $lacks, which the fuel refinery needs. " +
                (if (who.isEmpty()) "Fuel has to be shipped in for good (the Kit planner counts it)." else "${who.joinToString(", ")} on this body can make it and send it by rail; otherwise ship it in (the Kit planner counts it).")
        }
        val orgGoal = ChainGoal("crew_supplies", "refinery", 1, "greenhouse")
        val orgChain = ChainPlanner.chain(recipes, dep, listOf(orgGoal), mult = mult)
        if (recipes.any { it.output == "crew_supplies" && it.variant == "greenhouse" && it.where == "surface" } && orgChain.shipped.isEmpty()) goals1 += orgGoal else {
            val lacks = orgChain.shipped.joinToString(" and ") { nice(it.missingRaw ?: it.good).lowercase() }.ifEmpty { "the greenhouse inputs" }
            val who = orgChain.shipped.mapNotNull { it.missingRaw ?: it.good }.flatMap { ChainPlanner.neighboursWith(placesBody, placeId, it) }.distinct()
            notes1 += "Organic supplies cannot be made here: the greenhouse needs volatiles and water ice and this plot has no deposit of $lacks. " +
                (if (who.isEmpty()) "Crew food has to be shipped in (as food or organic supplies); the Kit planner counts it. Another of our plots with a greenhouse, volatiles and water ice can send it over a rail."
                else "${who.joinToString(", ")} on this body can send it by rail; otherwise ship crew food in (the Kit planner counts it).")
        }
        val goals2 = listOf(ChainGoal("structure", "factory", 1), ChainGoal("power_unit", "factory", 1), ChainGoal("avionics", "factory", 1))
        // the factory route for mechanical supplies would pull a whole avionics chain into Phase 1: ship the little avionics it needs instead
        val shipAvionics = mechOk?.plant == "factory"
        val chain1 = ChainPlanner.chain(recipes, dep, goals1, if (shipAvionics) setOf("avionics") else emptySet(), mult)
        val all = ChainPlanner.chain(recipes, dep, goals1 + goals2, mult = mult)
        val levelOf = all.nodes.associateBy { it.kind + "|" + it.good }
        fun finalNode(n: ChainNode) = levelOf[n.kind + "|" + n.good] ?: n
        val keys1 = chain1.nodes.map { it.kind + "|" + it.good }.toSet()
        val nodes1 = chain1.nodes // the texts of Phase 1 steps say what they feed within Phase 1; the level is the largest any phase asks of it (see finalNode)
        val nodes2 = all.nodes.filter { (it.kind + "|" + it.good) !in keys1 }
        val notes2 = ArrayList<String>()
        receivedNote(all.shipped, placesBody, placeId)?.let { notes2 += it }
        val rawShipped = all.shipped.filter { it.missingRaw == null }
        if (rawShipped.isNotEmpty()) notes2 += "No deposit here for " + rawShipped.joinToString(", ") { nice(it.good).lowercase() } +
            ": what is made from it has to be shipped in, so the kit parts cannot all be made here."

        if (all.shipped.any { (it.missingRaw ?: it.good) == "lithium_salts" }) notes2 += "Lithium: the power unit factory takes 0.02 t of lithium per unit (about 116 kg a day at level 1). About 100 t lasts roughly 36 real days; a plot that makes lithium can send it over a rail."
        if (shipAvionics) notes1 += "The supplies factory eats avionics (0.12 a day at level 1) and stops when the stock runs out, so mechanical upkeep only sustains itself once the avionics chain (aluminium, copper, rare earths, platinum) is built: do not leave it for the kit phase."

        val usedGoods = (nodes1 + nodes2).filter { it.kind == "mine" }.map { it.good }.toSet()
        val extra = dep.filter { it.value > 0 && it.key !in usedGoods }.keys.map { good ->
            ChainNode("mine", good, 1, "Not needed for upkeep or kits: for export or later use.")
        }

        val p1 = BASE[1]
        val phase1 = p1.copy(
            stages = p1.stages + stagesFor("Upkeep goods", nodes1.map(::finalNode)) { n ->
                if (shipAvionics && n.kind == "factory" && n.good == "supplies") " Needs avionics (0.005 t for each t made): ship a small stock now; Phase 2 builds the avionics factory." else ""
            },
            notes = notes1 + listOfNotNull(inputs.driverNote),
        )
        val kitKeys = ChainPlanner.chain(recipes, dep, goals2, mult = mult).nodes.map { it.kind + "|" + it.good }.toSet()
        val reused = nodes1.filter { (it.kind + "|" + it.good) in kitKeys }.map(::finalNode)
        val reusedText = if (reused.isEmpty()) "" else " Already listed in Phase 1 for this plot and also feeding the kit parts: " +
            reused.joinToString(", ") { "${nice(it.good).lowercase()} ${it.kind} (level ${it.level})" } + "."
        val phase2 = Phase(
            2, "Make its own kits", "Parts made on the spot instead of shipped: the factories, and the refineries and mines behind them.$reusedText",
            stagesFor("Kit parts", nodes2.map(::finalNode)), notes2,
        )
        val phase3 = Phase(
            3, "Local industry", "What is left of the plot's deposits, for export or later use.",
            if (extra.isEmpty()) emptyList() else listOf(Stage("Other deposits", extra.map { stepFor(it) }.take(MAX_STEPS))),
        )
        return withPower(listOf(BASE[0], phase1, phase2, phase3, BASE[4]), inputs.crew, inputs.driverMw)
    }

    /**
     * Power in every phase: Phase 0 lands the first fission level (life support and the first builds), and each later phase
     * asks for the plant levels that cover every level built up to and including it. Phase 0 also holds the fuel for what
     * Phase 1 will run, since the fuel refinery is only built in Phase 1.
     */
    fun withPower(phases: List<Phase>, crew: Int = DEFAULT_CREW, driverMw: Double = 0.0): List<Phase> {
        var cumulative = crew * PowerRules.MW_PER_PERSON + driverMw
        var have = 0
        val levels = HashMap<Int, Int>()
        for (p in phases) {
            cumulative += phaseMw(p)
            levels[p.id] = maxOf(have, plantLevelsWithMargin(cumulative))
            have = levels[p.id]!!
        }
        fun fuelStep(s: Step) = if (s.cond is Cond.Supply && s.cond.goodId == "nuclear_fuel") s.copy(
            cond = Cond.Supply("nuclear_fuel", levels[1] ?: 1),
            hint = "Fission plants burn 0.01 t of enriched uranium a level a game day, and nothing off Earth runs without power. Bring enough for the ${levels[1] ?: 1} plant levels Phase 1 needs, until the fuel refinery is built. The Kit planner counts it when you add fission levels.",
        ) else s
        return phases.map { p ->
            when (p.id) {
                0 -> p.copy(stages = p.stages.map { st -> st.copy(steps = st.steps.map(::fuelStep)) } +
                    Stage("Power", listOf(plantStep(levels[0] ?: 1, "Without power nothing off Earth runs, so this is the first thing to build."))))
                1 -> p.copy(stages = p.stages.map { st ->
                    if (st.title == "Power") st.copy(steps = listOf(plantStep(levels[1] ?: 1, "Covers the life support and every level Phase 1 builds.")) + st.steps.filter { it.cond !is Cond.Plant }) else st
                })
                2, 3 -> if (p.stages.isEmpty() || (levels[p.id] ?: 0) <= (levels[p.id - 1] ?: 0)) p
                    else p.copy(stages = listOf(Stage("Power", listOf(plantStep(levels[p.id]!!, "Covers every level built up to this phase.")))) + p.stages)
                else -> p
            }
        }
    }

    /** Fission levels the plan needs once [p] is done, counting every earlier phase (skipped ones are the player's choice). */
    fun plantLevelFor(phases: List<Phase>, p: Phase): Int = phases.filter { it.id <= p.id }.maxOfOrNull { ph ->
        ph.stages.flatMap { it.steps }.mapNotNull { (it.cond as? Cond.Plant)?.level }.maxOrNull() ?: 0
    } ?: 0

    /**
     * Refinery and factory levels the steps of a phase ask for: roughly the crew they need at full speed (the game's "crew
     * needed" follows these levels at about 1 crew a level, up to about 1.3; mines and power plants do not count; checked on 15
     * of our places, not a stated rule). A shortfall slows refineries and factories and leaves mines running.
     */
    fun staffedLevels(p: Phase): Int = p.stages.flatMap { it.steps }.sumOf { st ->
        val c = st.cond
        if (c is Cond.Site && (c.kind == "refinery" || c.kind == "factory")) c.level else 0
    }

    /** The kits still to build for a phase: every step still To do (not Done, not already being built) that names a kit. */
    fun remainingKits(r: PhaseResult): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for (st in r.stages) for (sr in st.steps) {
            val k = sr.step.kit ?: continue
            if (sr.state == StepState.TODO) out[k] = (out[k] ?: 0) + sr.left
        }
        return out
    }

    /** The first phase, in order, that is not skipped and has steps left to do. */
    fun next(results: List<PhaseResult>, skipped: Set<Int>): PhaseResult? =
        results.firstOrNull { it.phase.id !in skipped && it.total > 0 && it.done < it.total }

    fun evaluate(facts: PlanFacts, phases: List<Phase> = DEFAULT): List<PhaseResult> =
        phases.map { ph -> PhaseResult(ph, ph.stages.map { st -> StageResult(st, st.steps.map { evaluate(facts, it) }) }) }

    fun evaluate(f: PlanFacts, step: Step): StepResult {
        fun res(done: Boolean, building: Boolean, now: String) =
            StepResult(step, if (done) StepState.DONE else if (building) StepState.BUILDING else StepState.TODO, now)
        return when (val c = step.cond) {
            is Cond.Claimed -> res(f.ours, false, if (f.ours) "Held by us." else "Not ours yet.")
            is Cond.Crew -> res(f.crew >= c.n, false, "Crew here: ${f.crew.toInt()}, need ${c.n}.")
            is Cond.Habitat -> res(f.habitatLevel >= c.level, false, "Habitat level ${f.habitatLevel}, need ${c.level}.")
            is Cond.Supply -> {
                val have = f.stock[c.goodId] ?: 0.0
                val target = when (c.goodId) {
                    PillarCheck.ORGANIC -> f.organicTargetT
                    "nuclear_fuel" -> f.fuelTargetT?.let { maxOf(it, c.levels * KitPlanner.FUEL_T_PER_LEVEL_GAME_DAY * f.bufferGameDays) }
                    else -> f.mechanicalTargetT
                }
                if (target == null) StepResult(step, StepState.TODO, "No figure yet: type the mechanical supplies in the Kit planner, or build a site so the upkeep is known.")
                else res(have >= target, false, "Held ${num(have)}, need about ${num(target)} to last the buffer.")
            }
            is Cond.Stock -> {
                val have = f.stock[c.goodId] ?: 0.0
                res(have >= c.qty, false, "Held ${num(have)}, need ${num(c.qty)}.")
            }
            is Cond.Site -> {
                val m = f.sites.filter { it.kind == c.kind && it.goodId == c.goodId }
                val lvl = m.maxOfOrNull { it.level } ?: 0
                val b = m.mapNotNull { it.building }.maxOrNull()
                val r = res(lvl >= c.level, b != null && b >= c.level, "Level $lvl, need ${c.level}." + if (b != null && lvl < c.level) " Level $b is being built." else "")
                r.copy(left = maxOf(1, c.level - lvl)) // every level off Earth costs one standard kit, so count the levels still to add
            }
            is Cond.Plant -> {
                val m = f.plants.filter { it.kind == c.kind }
                val lvl = m.sumOf { it.level }
                val b = m.mapNotNull { it.building }.maxOrNull()
                val r = res(lvl >= c.level, b != null && lvl < c.level, "Level $lvl, need ${c.level}." + if (b != null && lvl < c.level) " One is being built." else "")
                r.copy(left = maxOf(1, c.level - lvl))
            }
            is Cond.PillarOk -> {
                val p = f.pillars?.pillars?.firstOrNull { it.id == c.id }
                when {
                    p == null || p.state == PillarState.UNKNOWN -> StepResult(step, StepState.UNKNOWN, "Not read.")
                    p.state == PillarState.OK || p.state == PillarState.STOCKED -> StepResult(step, StepState.DONE, p.headline)
                    // nothing there yet (no plant, no sites, no crew) is not done: there is nothing to hold up
                    p.state == PillarState.NONE -> StepResult(step, StepState.TODO, "Nothing here yet. " + p.headline)
                    else -> StepResult(step, StepState.TODO, p.headline)
                }
            }
        }
    }

    private fun num(x: Double) = if (x >= 100) String.format(Locale.ROOT, "%,.0f", x) else String.format(Locale.ROOT, "%,.1f", x).removeSuffix(".0")
}
