package local.solwatch.app.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PlanModelTest {
    private val industry = """{
      "industry":{"sites":[
        {"regionId":"x/a","kind":"factory","goodId":"structure","level":2,"buildingLevel":null},
        {"regionId":"x/a","kind":"mine","goodId":"iron_nickel","level":0,"buildingLevel":1},
        {"regionId":"y/b","kind":"refinery","goodId":"steel","level":9,"buildingLevel":null}],
        "stock":[{"regionId":"x/a","goodId":"structure","qty":12,"rate":0},{"regionId":"x/a","goodId":"avionics","qty":1,"rate":0},{"regionId":"x/a","goodId":"nuclear_fuel","qty":100,"rate":0}]},
      "power":{"plants":[{"id":1,"placeId":"x/a","kind":"fission","level":3,"buildingLevel":null}],"places":[{"placeId":"x/a","share":1,"lifeShare":1}]}}"""
    private val company = """{"sustainment":[{"placeId":"x/a","crew":6,"needed":6,"habitatLevel":2,"supplies":{"held":10,"drawPerDay":0.1,"madePerDay":0,"netDaysLeft":2400}}]}"""
    private val flows = """{"sites":[{"siteId":1,"placeId":"x/a","upkeepPerDay":{"supplies":1.0}}]}"""

    private fun facts(ours: Boolean = true, withPillars: Boolean = true): PlanFacts {
        val pillars = if (withPillars) PillarCheck.check("x/a", industry, flows, company) else null
        return PlanFacts.parse("x/a", ours, industry, company, pillars)
    }

    private fun step(r: List<PhaseResult>, title: String) = r.flatMap { it.stages }.flatMap { it.steps }.first { it.step.title == title }

    @Test
    fun everyStageHasAtMostTenSteps() {
        assertTrue(PlanModel.DEFAULT.flatMap { it.stages }.all { it.steps.size <= PlanModel.MAX_STEPS })
        assertEquals(listOf(0, 1, 2, 3, 4), PlanModel.DEFAULT.map { it.id })
    }

    @Test
    fun stepsReadTheGamesNumbers() {
        val r = PlanModel.evaluate(facts())
        assertEquals(StepState.DONE, step(r, "Plot is ours").state)
        assertEquals(StepState.DONE, step(r, "Habitat level 1").state)
        assertEquals(StepState.DONE, step(r, "Six crew landed").state)
        assertEquals(StepState.DONE, step(r, "8 structures held").state)
        assertEquals(StepState.TODO, step(r, "4 power units held").state)
        assertEquals(StepState.TODO, step(r, "2 avionics held").state) // 1 held, 2 needed
        assertEquals(StepState.DONE, step(r, "Fission plant, level 1").state)
        assertEquals(StepState.DONE, step(r, "Structure factory").state)
        assertEquals(StepState.TODO, step(r, "Power unit factory").state)
    }

    @Test
    fun aSiteBeingBuiltShowsAsBuildingNotDone() {
        val s = step(PlanModel.evaluate(facts()), "Iron-nickel mine")
        assertEquals(StepState.BUILDING, s.state)
        assertTrue(s.now, s.now.contains("being built"))
    }

    @Test
    fun aSiteAtAnotherPlaceDoesNotCount() {
        assertEquals(StepState.TODO, step(PlanModel.evaluate(facts()), "Steel refinery").state)
    }

    @Test
    fun notOursMeansClaimIsOpen() {
        assertEquals(StepState.TODO, step(PlanModel.evaluate(facts(ours = false)), "Plot is ours").state)
    }

    @Test
    fun pillarStepsAreUnknownWithoutData() {
        assertEquals(StepState.UNKNOWN, step(PlanModel.evaluate(facts(withPillars = false)), "Power covers the place").state)
        assertEquals(StepState.DONE, step(PlanModel.evaluate(facts()), "Power covers the place").state)
    }

    @Test
    fun anEmptyPlotIsNotCompleteInAnyPhaseAndNeverSaysNothingThereIsDone() {
        // like a Ganymede plot on 21 Nov: claimed by an ally, 2 structures in stock, no sites, no plant, no crew
        val ind = """{"industry":{"sites":[],"stock":[{"regionId":"y/a","goodId":"structure","qty":2,"rate":0}]},"power":{"plants":[],"places":[]}}"""
        val com = """{"sustainment":[]}"""
        val fl = """{"sites":[]}"""
        val pillars = PillarCheck.check("y/a", ind, fl, com)
        val r = PlanModel.evaluate(PlanFacts.parse("y/a", false, ind, com, pillars, fl))
        assertTrue(r.filter { it.total > 0 }.none { it.done == it.total })
        assertEquals(0, r[1].done) // Phase 1: no plant, and "nothing here yet" is not a pass
        assertEquals(StepState.TODO, step(r, "Power covers the place").state)
        assertEquals(StepState.TODO, step(r, "Mechanical supplies holding up").state)
        assertEquals(StepState.TODO, step(r, "Organic supplies holding up").state)
        assertTrue(step(r, "Power covers the place").now, step(r, "Power covers the place").now.startsWith("Nothing here yet"))
        assertEquals(0, PlanModel.next(r, emptySet())!!.phase.id) // start at Phase 0
        assertEquals(1, PlanModel.next(r, setOf(0))!!.phase.id)
    }

    @Test
    fun supplyStepsNeedEnoughOrganicAndMechanicalGoodsToLastTheBuffer() {
        // 6 crew x 0.926 kg x 48 game days (2 real days) = 0.3 t organic; mechanical: upkeep 10 a game day x 48 = 480 t
        val flowsUp = """{"sites":[{"siteId":1,"placeId":"y/a","upkeepPerDay":{"supplies":10.0}}]}"""
        fun ind(org: Double, mech: Double) = """{"industry":{"sites":[{"id":1,"regionId":"y/a","kind":"mine","goodId":"iron","level":1}],"stock":[{"regionId":"y/a","goodId":"crew_supplies","qty":$org,"rate":0},{"regionId":"y/a","goodId":"supplies","qty":$mech,"rate":0}]},"power":{"plants":[],"places":[]}}"""
        val com = """{"sustainment":[{"placeId":"y/a","crew":6,"needed":6,"habitatLevel":1,"supplies":{"held":1,"drawPerDay":0.1,"madePerDay":0,"netDaysLeft":100}}]}"""
        fun run(org: Double, mech: Double) = PlanModel.evaluate(PlanFacts.parse("y/a", true, ind(org, mech), com, null, flowsUp, KitSettings(bufferDays = 2)))
        val ok = run(1.0, 500.0)
        assertEquals(StepState.DONE, step(ok, "Organic supplies for the crew").state)
        assertEquals(StepState.DONE, step(ok, "Mechanical supplies for upkeep and builds").state)
        val low = run(0.1, 100.0)
        assertEquals(StepState.TODO, step(low, "Organic supplies for the crew").state)
        assertEquals(StepState.TODO, step(low, "Mechanical supplies for upkeep and builds").state)
        assertTrue(step(low, "Mechanical supplies for upkeep and builds").now, step(low, "Mechanical supplies for upkeep and builds").now.contains("480"))
    }

    @Test
    fun theFuelStepNeedsFuelForTheFissionLevelsOverTheBuffer() {
        fun ind(fuel: Double) = """{"industry":{"sites":[],"stock":[{"regionId":"y/a","goodId":"nuclear_fuel","qty":$fuel,"rate":0}]},"power":{"plants":[{"id":1,"placeId":"y/a","kind":"fission","level":10,"buildingLevel":null}],"places":[]}}"""
        // 10 levels x 0.01 t x 48 game days = 4.8 t
        fun run(f: Double) = PlanModel.evaluate(PlanFacts.parse("y/a", true, ind(f), """{"sustainment":[]}""", null, null, KitSettings(bufferDays = 2)))
        assertEquals(StepState.DONE, step(run(5.0), "Enriched uranium for the first plant").state)
        val low = step(run(1.0), "Enriched uranium for the first plant")
        assertEquals(StepState.TODO, low.state)
        assertTrue(low.now, low.now.contains("4.8"))
    }

    @Test
    fun withNoSitesAndNoFigureTheMechanicalStepAsksForOne() {
        val ind = """{"industry":{"sites":[],"stock":[]},"power":{"plants":[],"places":[]}}"""
        val r = PlanModel.evaluate(PlanFacts.parse("y/a", true, ind, """{"sustainment":[]}""", null, null))
        val s = step(r, "Mechanical supplies for upkeep and builds")
        assertEquals(StepState.TODO, s.state)
        assertTrue(s.now, s.now.contains("Kit planner"))
        // a typed figure becomes the target
        val typed = PlanModel.evaluate(PlanFacts.parse("y/a", true, ind, """{"sustainment":[]}""", null, null, KitSettings(mechanicalT = 50.0)))
        assertTrue(step(typed, "Mechanical supplies for upkeep and builds").now.contains("50"))
    }

    @Test
    fun remainingKitsListWhatStillHasToBeBuiltForAPhase() {
        val ind = """{"industry":{"sites":[{"id":1,"regionId":"y/a","kind":"factory","goodId":"structure","level":1,"buildingLevel":null}],"stock":[]},"power":{"plants":[],"places":[]}}"""
        val r = PlanModel.evaluate(PlanFacts.parse("y/a", true, ind, """{"sustainment":[]}""", null, null))
        assertEquals(mapOf("fission" to 1), PlanModel.remainingKits(r[1]))
        // structure factory done, two left; with the per-kind draw (mine 2, refinery 5, factory 3 MW) the first level still covers Phase 2
        assertEquals(mapOf(KitCatalog.STANDARD to 2), PlanModel.remainingKits(r[2]))
    }

    @Test
    fun everyKitNamedByAStepExistsInTheCatalog() {
        val ids = PlanModel.DEFAULT.flatMap { it.stages }.flatMap { it.steps }.mapNotNull { it.kit }.toSet()
        assertTrue(ids.all { id -> KitCatalog.ALL.any { it.id == id } })
    }

    @Test
    fun phaseFourIsParkedWithNoSteps() {
        val p4 = PlanModel.evaluate(facts()).last()
        assertEquals(0, p4.total)
    }

    @Test
    fun startupPackNumbers() {
        val lines = StartupPack.lines(PackSettings(buildings = 4, crew = 6, bufferDays = 2), upkeepPerGameDay = 10.0)
        assertEquals("32 t", lines[0].amount)
        assertEquals("16 t", lines[1].amount)
        assertEquals("8 t", lines[2].amount)
        // 6 crew * 1.4 kg * 48 game days = 403 kg
        assertEquals("0.3 t", lines[3].amount)
        // 10 t * 48 game days
        assertEquals("480 t", lines[4].amount)
        assertEquals("after the first sites", StartupPack.lines(PackSettings(), null)[4].amount)
    }

    @Test
    fun packSettingsStayInRangeAndRoundTrip() {
        assertEquals(PackSettings(4, 6, 5), PackSettings(4, 6, 99).clamped())
        assertEquals(PackSettings(4, 6, 1), PackSettings(4, 6, 0).clamped())
        assertEquals(PackSettings(7, 12, 3), PackSettings.decode(PackSettings(7, 12, 3).encode()))
        assertEquals(PackSettings(), PackSettings.decode("junk"))
    }

    @Test
    fun realSavedRepliesForTrosHaveNoUnknownStep() {
        val dir = File("../../../api-samples")
        fun latest(d: String): String? = File(dir, d).listFiles { f -> f.name.endsWith(".json") }?.maxByOrNull { it.name }
            ?.let { JSONObject(it.readText()).get("body").toString() }
        val i = latest("industry"); val f = latest("industry__flows"); val c = latest("company")
        assumeTrue(i != null && f != null && c != null)
        val pillars = PillarCheck.check("ganymede/tros", i, f, c)
        val r = PlanModel.evaluate(PlanFacts.parse("ganymede/tros", true, i, c, pillars))
        assertTrue(r.flatMap { it.stages }.flatMap { it.steps }.none { it.state == StepState.UNKNOWN })
        assertEquals(StepState.DONE, step(r, "Plot is ours").state)
        assertEquals(StepState.DONE, step(r, "Six crew landed").state)
        assertEquals(StepState.DONE, step(r, "Structure factory").state)
        assertEquals(StepState.DONE, step(r, "Mechanical supplies refinery").state)
    }
}
