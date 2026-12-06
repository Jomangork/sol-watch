package local.solwatch.app.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ChainPlannerTest {
    private val tiny = """{"recipes":[
      {"output":"gadget","plant":"factory","where":"surface","inputs":{"metal":2.0},"rate":10},
      {"output":"metal","plant":"refinery","where":"surface","inputs":{"ore":4.0},"rate":1000},
      {"output":"gadget","plant":"factory","inputs":{"metal":1.0},"rate":50}]}"""

    @Test
    fun levelsFollowTheRecipesAndTheOutputMultiplier() {
        val r = ChainPlanner.chain(ChainPlanner.parse(tiny), mapOf("ore" to 5), listOf(ChainGoal("gadget", "factory", 1)))
        // a level-1 gadget factory makes 10 x 1.9885 = 19.9 a day, eats 39.8 metal, which needs 159 ore; an unlisted ore makes at least 74.5 a point: level 1 at grade 5
        assertEquals(listOf("mine|ore", "refinery|metal", "factory|gadget"), r.nodes.map { it.kind + "|" + it.good })
        assertTrue(r.nodes.all { it.level == 1 })
        assertTrue(r.shipped.isEmpty())
        val big = ChainPlanner.chain(ChainPlanner.parse(tiny), mapOf("ore" to 5), listOf(ChainGoal("gadget", "factory", 40)))
        // 40 levels: 795 gadgets, 1,591 metal a day = level 1 refinery (1,988 a day); 6,365 ore would need mine level 18, but a deposit sustains about 4
        assertEquals(1, big.nodes.first { it.good == "metal" }.level)
        assertEquals(ChainPlanner.MAX_MINE_LEVEL, big.nodes.first { it.good == "ore" }.level)
    }

    @Test
    fun mineLevelsUseThePerGoodRateAndStopAtFour() {
        assertEquals(186.0, ChainPlanner.mineRate("kreep"), 0.0)
        assertEquals(74.5, ChainPlanner.mineRate("water_ice"), 0.0)
        assertEquals(74.5, ChainPlanner.mineRate("something_new"), 0.0)
        val rec = """{"recipes":[{"output":"fuel","plant":"refinery","where":"surface","inputs":{"kreep":1000.0},"rate":0.5}]}"""
        // a goal asked for 0.2 t a day eats 200 t of kreep: at grade 1 and 186 t a level that is level 2
        val two = ChainPlanner.chain(ChainPlanner.parse(rec), mapOf("kreep" to 1), listOf(ChainGoal("fuel", "refinery", 1, perDay = 0.2)))
        assertEquals(2, two.nodes.first { it.good == "kreep" }.level)
        // the same refinery running flat out (about 1 t a day, 1,000 t of kreep) would be capped at 4, never 6
        val flat = ChainPlanner.chain(ChainPlanner.parse(rec), mapOf("kreep" to 1), listOf(ChainGoal("fuel", "refinery", 1)))
        assertEquals(4, flat.nodes.first { it.good == "kreep" }.level)
    }

    @Test
    fun theRecipeWithoutAWhereIsNeverUsedForASurfacePlot() {
        val onlyEarth = """{"recipes":[{"output":"gadget","plant":"factory","inputs":{"ore":1.0},"rate":100}]}"""
        val r = ChainPlanner.chain(ChainPlanner.parse(onlyEarth), mapOf("ore" to 3), listOf(ChainGoal("gadget", "factory", 1)))
        assertTrue(r.nodes.isEmpty()) // the Earth rate is twice the surface rate: it must not stand in for a missing surface recipe
    }

    @Test
    fun aRefinedGoodWhoseOreHasNoDepositIsReceivedNotRefinedHere() {
        val chain = """{"recipes":[
          {"output":"gadget","plant":"factory","where":"surface","inputs":{"metal":2.0,"ore2":1.0},"rate":10},
          {"output":"metal","plant":"refinery","where":"surface","inputs":{"ore":4.0},"rate":1000}]}"""
        val r = ChainPlanner.chain(ChainPlanner.parse(chain), mapOf("ore2" to 3), listOf(ChainGoal("gadget", "factory", 1)))
        assertFalse(r.nodes.any { it.good == "metal" }) // no refinery for ore this plot does not have
        assertEquals("ore", r.shipped.single { it.good == "metal" }.missingRaw)
        assertTrue(r.nodes.any { it.kind == "mine" && it.good == "ore2" }) // what it can make it still makes
    }

    @Test
    fun neighboursWithADepositAreFoundOnTheSameBody() {
        val places = """{"places":[
          {"id":"m/a","name":"Aa","kind":"surface","bodyId":"m","deposits":{"iron_nickel":1}},
          {"id":"m/b","name":"Bb","kind":"surface","bodyId":"m","deposits":{"kreep":2}},
          {"id":"m/c","name":"Cc","kind":"surface","bodyId":"m","deposits":{"kreep":1}},
          {"id":"n/d","name":"Dd","kind":"surface","bodyId":"n","deposits":{"kreep":1}}]}"""
        assertEquals(listOf("Bb", "Cc"), ChainPlanner.neighboursWith(places, "m/a", "kreep"))
        assertEquals(emptyList<String>(), ChainPlanner.neighboursWith(places, "m/a", "he3"))
    }

    @Test
    fun theOutputFactorIsReadFromARunningSiteAtThePlace() {
        val recipes = ChainPlanner.parse("""{"recipes":[{"output":"steel","plant":"refinery","where":"surface","inputs":{"iron_nickel":1.25},"rate":8}]}""")
        val ind = """{"industry":{"sites":[{"id":1,"regionId":"x/a","kind":"refinery","goodId":"steel","level":2,"rateCap":1.0,"buildingLevel":null},
            {"id":2,"regionId":"x/a","kind":"refinery","goodId":"steel","level":3,"rateCap":1.0,"buildingLevel":4}]}}"""
        val flows = """{"sites":[{"siteId":1,"placeId":"x/a","goodId":"steel","nominalPerDay":31.8},{"siteId":2,"placeId":"x/a","goodId":"steel","nominalPerDay":9.0}]}"""
        // 31.8 / (8 x 2) = 1.9875; the site being upgraded (id 2) is left out
        assertEquals(1.9875, ChainPlanner.liveMult(recipes, flows, ind, "x/a")!!, 1e-9)
        assertEquals(null, ChainPlanner.liveMult(recipes, flows, ind, "x/other"))
        assertEquals(null, ChainPlanner.liveMult(recipes, null, ind, "x/a"))
    }

    @Test
    fun realSavedRepliesGiveALiveOutputFactorNearTwo() {
        val recipes = sample("reference__recipes"); val flows = sample("industry__flows"); val ind = sample("industry")
        assumeTrue(recipes != null && flows != null && ind != null)
        val m = ChainPlanner.liveMult(ChainPlanner.parse(recipes), flows, ind, "callisto/a")
        assumeTrue(m != null)
        assertTrue(m.toString(), m!! in 1.9..2.05)
    }

    @Test
    fun aMissingDepositIsShippedNotAStep() {
        val r = ChainPlanner.chain(ChainPlanner.parse(tiny), emptyMap(), listOf(ChainGoal("gadget", "factory", 1)))
        assertEquals(listOf("metal"), r.shipped.map { it.good }) // the refined good is received; its ore has no deposit here
        assertEquals(listOf("ore"), r.shipped.map { it.missingRaw })
        assertFalse(r.nodes.any { it.kind == "mine" })
    }

    @Test
    fun sharedRefineriesAreSizedOnceFromTheSumOfTheDemand() {
        val two = """{"recipes":[
          {"output":"a","plant":"factory","where":"surface","inputs":{"metal":1.0},"rate":1000},
          {"output":"b","plant":"factory","where":"surface","inputs":{"metal":1.0},"rate":1000},
          {"output":"metal","plant":"refinery","where":"surface","inputs":{"ore":1.0},"rate":1000}]}"""
        val r = ChainPlanner.chain(ChainPlanner.parse(two), mapOf("ore" to 5), listOf(ChainGoal("a", "factory", 1), ChainGoal("b", "factory", 1)))
        assertEquals(1, r.nodes.count { it.good == "metal" })
        // 2 x 1,964 metal a day needs a level-2 refinery
        assertEquals(2, r.nodes.first { it.good == "metal" }.level)
    }

    private fun sample(d: String): String? = File("../../../api-samples/$d").listFiles { f -> f.name.endsWith(".json") }
        ?.maxByOrNull { it.name }?.let { JSONObject(it.readText()).get("body").toString() }

    @Test
    fun osirisCannotMakeOrganicSuppliesButCanMakeMechanicalAndMostKitParts() {
        val recipes = sample("reference__recipes"); val places = sample("reference__places")
        assumeTrue(recipes != null && places != null)
        val phases = PlanModel.build(recipes, places, "ganymede/a")
        val notes = phases.flatMap { it.notes }
        assertTrue(notes.toString(), notes.any { it.startsWith("Organic supplies cannot be made here") && it.contains("volatiles") })
        assertFalse(notes.toString(), notes.any { it.startsWith("Mechanical supplies cannot") })
        // lithium salts are not a deposit at a Ganymede plot, so the power unit factory cannot be fed from here
        assertTrue(notes.toString(), notes.any { it.contains("lithium salts") })
        // Phase 1 now has buildings to make; Phase 2 lists the mines, refineries and factories behind the kits
        val p1 = phases[1].stages.flatMap { it.steps }.map { it.title }
        assertTrue(p1.toString(), p1.any { it.startsWith("Supplies factory") })
        val p2 = phases[2].stages.flatMap { it.steps }.map { it.title }
        assertTrue(p2.toString(), p2.any { it.startsWith("Structure factory, level 1") })
        assertTrue(p2.toString(), p2.any { it.contains("refinery") })
        assertTrue(p2.toString(), p2.any { it.contains("mine") } || phases[1].stages.flatMap { it.steps }.any { it.title.contains("mine") })
        assertTrue(phases.flatMap { it.stages }.all { it.steps.size <= PlanModel.MAX_STEPS })
    }

    @Test
    fun phaseOneFitsSixCrewAndTheAvionicsChainWaitsForPhaseTwo() {
        val recipes = sample("reference__recipes"); val places = sample("reference__places")
        assumeTrue(recipes != null && places != null)
        for (plot in listOf("ganymede/a", "ganymede/tros")) {
            val phases = PlanModel.build(recipes, places, plot)
            // refinery and factory levels asked up to and including Phase 1 stay within what 6 crew run
            assertTrue("$plot ${PlanModel.staffedLevels(phases[1])}", PlanModel.staffedLevels(phases[1]) <= 6)
            val p1 = phases[1].stages.flatMap { it.steps }.map { it.title }
            assertTrue(p1.toString(), p1.any { it.startsWith("Nuclear fuel refinery") })
            assertTrue(p1.toString(), p1.any { it.startsWith("Kreep mine") })
        }
        val osiris = PlanModel.build(recipes, places, "ganymede/a")
        val p1 = osiris[1].stages.flatMap { it.steps }
        assertFalse(p1.map { it.title }.toString(), p1.any { it.title.startsWith("Avionics factory") })
        assertTrue(p1.first { it.title.startsWith("Supplies factory") }.hint.contains("avionics"))
        val p2 = osiris[2].stages.flatMap { it.steps }.map { it.title }
        assertTrue(p2.toString(), p2.any { it.startsWith("Avionics factory") })
    }

    @Test
    fun everyPhaseNamesThePowerPlantLevelItNeedsAndPhaseZeroBuildsTheFirstOne() {
        // a level of fission makes 10 MW; the draw is summed per kind (mine 2, refinery 5, factory 3) plus the crew's 0.01 MW each
        assertEquals(16, PlanModel.plantLevelsForMw(155.0))
        assertEquals(1, PlanModel.plantLevelsForMw(0.0))
        assertEquals(2, PlanModel.plantLevelsForMw(10.1))
        // one level of margin once the draw is a level or more; a smaller draw already has spare in its one level
        assertEquals(1, PlanModel.plantLevelsWithMargin(0.06))
        assertEquals(1, PlanModel.plantLevelsWithMargin(9.9))
        assertEquals(2, PlanModel.plantLevelsWithMargin(10.0))
        assertEquals(16, PlanModel.plantLevelsWithMargin(144.0)) // 15 levels cover 144 MW, one more for margin
        val recipes = sample("reference__recipes"); val places = sample("reference__places")
        assumeTrue(recipes != null && places != null)
        val phases = PlanModel.build(recipes, places, "ganymede/a")
        val p0 = phases[0].stages.flatMap { it.steps }
        assertTrue(p0.map { it.title }.toString(), p0.any { it.title == "Fission plant, level 1" })
        val fuel = p0.first { it.title.startsWith("Enriched uranium") }.cond as Cond.Supply
        assertEquals(PlanModel.plantLevelFor(phases, phases[1]), fuel.levels)
        val levels = (0..3).map { PlanModel.plantLevelFor(phases, phases[it]) }
        assertTrue(levels.toString(), levels == levels.sorted() && levels[1] >= 2)
        assertEquals(PlanModel.plantLevelsWithMargin(PlanModel.drawMwUpTo(phases, phases[1])), levels[1])
    }

    @Test
    fun callistoBurrAsksForOneKreepMineAndNoRefineryFedByImportedOre() {
        val recipes = sample("reference__recipes"); val places = sample("reference__places")
        assumeTrue(recipes != null && places != null)
        val phases = PlanModel.build(recipes, places, "callisto/b") // Asgard: no lithium-salts deposit, kreep grade 1
        val steps = phases.flatMap { it.stages }.flatMap { it.steps }
        val kreep = steps.firstOrNull { (it.cond as? Cond.Site)?.let { c -> c.kind == "mine" && c.goodId == "kreep" } == true }
        assertTrue(steps.map { it.title }.toString(), kreep != null)
        // the fuel need is what the fission plants burn (about 80 t of kreep a day), which one level-1 mine covers
        assertEquals(1, (kreep!!.cond as Cond.Site).level)
        assertFalse(steps.map { it.title }.toString(), steps.any { (it.cond as? Cond.Site)?.let { c -> c.kind == "refinery" && c.goodId == "lithium" } == true })
        val notes = phases.flatMap { it.notes }.joinToString(" ")
        assertTrue(notes, notes.contains("Lithium") && notes.contains("by rail"))
        assertTrue(phases.flatMap { it.stages }.flatMap { it.steps }.all { s -> (s.cond as? Cond.Site)?.let { it.kind != "mine" || it.level <= ChainPlanner.MAX_MINE_LEVEL } ?: true })
    }

    @Test
    fun trosCanMakeEverythingItNeeds() {
        val recipes = sample("reference__recipes"); val places = sample("reference__places")
        assumeTrue(recipes != null && places != null)
        val phases = PlanModel.build(recipes, places, "ganymede/tros")
        assertEquals(emptyList<String>(), phases.flatMap { it.notes })
        val p1 = phases[1].stages.flatMap { it.steps }.map { it.title }
        assertTrue(p1.toString(), p1.any { it.startsWith("Supplies refinery") })
        assertTrue(p1.toString(), p1.any { it.startsWith("Crew supplies refinery") })
    }

    @Test
    fun withoutRecipesThePlanFallsBackToTheGenericOne() {
        assertEquals(PlanModel.DEFAULT, PlanModel.build(null, null, "x/a"))
    }
}
