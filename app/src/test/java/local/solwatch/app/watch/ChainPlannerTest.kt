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
        val r = ChainPlanner.chain(ChainPlanner.parse(tiny), mapOf("ore" to 2), listOf(ChainGoal("gadget", "factory", 1)))
        // a level-1 gadget factory makes 10 x 1.9643 = 19.64 a day, eats 39.3 metal, which needs 157 ore: level 1 everywhere
        assertEquals(listOf("mine|ore", "refinery|metal", "factory|gadget"), r.nodes.map { it.kind + "|" + it.good })
        assertTrue(r.nodes.all { it.level == 1 })
        assertTrue(r.shipped.isEmpty())
        val big = ChainPlanner.chain(ChainPlanner.parse(tiny), mapOf("ore" to 2), listOf(ChainGoal("gadget", "factory", 40)))
        // 40 levels: 786 gadgets, 1,571 metal a day = level 1 refinery (1,964 a day); 6,285 ore: mine level ceil(6285 / 776) = 9
        assertEquals(1, big.nodes.first { it.good == "metal" }.level)
        assertEquals(9, big.nodes.first { it.good == "ore" }.level)
    }

    @Test
    fun aMissingDepositIsShippedNotAStep() {
        val r = ChainPlanner.chain(ChainPlanner.parse(tiny), emptyMap(), listOf(ChainGoal("gadget", "factory", 1)))
        assertEquals(listOf("ore"), r.shipped.map { it.good })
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
        // a level of fission makes 10 MW; the draw is summed per kind (mine 2, refinery 5, factory 3) plus 0.3 MW life support
        assertEquals(16, PlanModel.plantLevelsForMw(155.0))
        assertEquals(1, PlanModel.plantLevelsForMw(0.0))
        assertEquals(2, PlanModel.plantLevelsForMw(10.1))
        val recipes = sample("reference__recipes"); val places = sample("reference__places")
        assumeTrue(recipes != null && places != null)
        val phases = PlanModel.build(recipes, places, "ganymede/a")
        val p0 = phases[0].stages.flatMap { it.steps }
        assertTrue(p0.map { it.title }.toString(), p0.any { it.title == "Fission plant, level 1" })
        val fuel = p0.first { it.title.startsWith("Nuclear fuel") }.cond as Cond.Supply
        assertEquals(PlanModel.plantLevelFor(phases, phases[1]), fuel.levels)
        val levels = (0..3).map { PlanModel.plantLevelFor(phases, phases[it]) }
        assertTrue(levels.toString(), levels == levels.sorted() && levels[1] >= 2)
        assertEquals(PlanModel.plantLevelsForMw(PlanModel.drawMwUpTo(phases, phases[1])), levels[1])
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
