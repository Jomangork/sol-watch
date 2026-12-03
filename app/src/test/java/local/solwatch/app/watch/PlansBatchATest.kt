package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Plans fixes of dev 0.2.3d2 (from the Industry advisor's review, 2026-12-01). */
class PlansBatchATest {
    @Test
    fun foodIsOnePointZeroFiveKgAPersonAndLowerAtTros() {
        assertEquals(1.05, PowerRules.kgPerPerson("callisto/a"), 0.0)
        assertEquals(1.05, PowerRules.kgPerPerson(null), 0.0)
        assertEquals(0.67, PowerRules.kgPerPerson("ganymede/tros"), 0.0)
        // 6 crew, 2 real days (48 game days) at 1.05 kg: 0.3024 t; at Tros 0.67 kg: 0.19296 t
        val s = KitSettings(crew = 6, bufferDays = 2)
        assertEquals(0.3024, KitPlanner.compute(s, emptyMap(), null).organicT, 1e-9)
        assertEquals(0.19296, KitPlanner.compute(s, emptyMap(), null, kgPerPerson = PowerRules.kgPerPerson("ganymede/tros")).organicT, 1e-9)
    }

    @Test
    fun lifeSupportIsTheCrewsOwnPowerNotAFlatThreeTenthsOfAMegawatt() {
        val phases = PlanModel.DEFAULT
        val six = PlanModel.drawMwUpTo(phases, phases[0])
        assertEquals(6 * 0.01, six, 1e-9)
        assertEquals(82 * 0.01, PlanModel.drawMwUpTo(phases, phases[0], crew = 82), 1e-9) // Heimdall: 82 crew, about 1 MW
        assertEquals(0.06 + 16.7, PlanModel.drawMwUpTo(phases, phases[0], driverMw = 16.7), 1e-9)
    }

    @Test
    fun aMassDriverKeepsDrawingForItsLastShotHoweverOld() {
        assertEquals(16.6667, PowerRules.driverMw(1000.0), 1e-3)
        val ind = """{"surface":{"drivers":[
            {"id":66,"placeId":"callisto/a","level":1,"lastLaunchT":1000,"lastLaunchDay":12427.7},
            {"id":99,"placeId":"callisto/b","level":1,"lastLaunchT":0,"lastLaunchDay":null}]}}"""
        val a = PlanModel.driverPower(ind, "callisto/a")!!
        assertEquals(16.6667, a.mw, 1e-3)
        assertNull(a.note)
        val b = PlanModel.driverPower(ind, "callisto/b")!!
        assertEquals(0.0, b.mw, 0.0)
        assertNotNull(b.note)
        assertTrue(b.note!!, b.note!!.contains("16.7 MW"))
        assertNull(PlanModel.driverPower(ind, "callisto/c")) // no driver there: nothing to say
        assertNull(PlanModel.driverPower(null, "callisto/a"))
    }

    @Test
    fun theKitCatalogHasTheMassDriverAndTheGreenhouseExtra() {
        val driver = KitCatalog.ALL.first { it.id == "mass_driver" }
        assertEquals(listOf("structure" to 60.0, "power_unit" to 30.0, "avionics" to 8.0), driver.items)
        assertEquals(listOf("food" to 10.0), KitCatalog.ALL.first { it.id == "greenhouse" }.items)
    }

    @Test
    fun aStepCountsTheLevelsStillToAddNotOneKit() {
        val ind = """{"industry":{"sites":[{"id":1,"regionId":"x/a","kind":"mine","goodId":"iron_nickel","level":1}]}}"""
        val f = PlanFacts.parse("x/a", true, ind, """{"sustainment":[]}""", null, null)
        val r = PlanModel.evaluate(f, Step("Iron nickel mine, level 3", Cond.Site("mine", "iron_nickel", 3), kit = KitCatalog.STANDARD))
        assertEquals(StepState.TODO, r.state)
        assertEquals(2, r.left) // level 2 and level 3: one standard kit each
        val none = PlanModel.evaluate(f, Step("Copper mine, level 1", Cond.Site("mine", "copper_ore", 1), kit = KitCatalog.STANDARD))
        assertEquals(1, none.left)
    }

    @Test
    fun aStockLastingTwoAndAHalfRealDaysWarnsNowThatTheLineIsThree() {
        val ind = """{"industry":{"stock":[{"regionId":"x/a","goodId":"supplies","qty":60,"rate":-1}],"sites":[{"id":1,"regionId":"x/a","kind":"refinery","goodId":"steel","level":1}]}}"""
        val flows = """{"sites":[{"siteId":1,"placeId":"x/a","goodId":"steel","nominalPerDay":0,"outputPerDay":0,"upkeepPerDay":{"supplies":1.0},"heldBy":"input"}]}"""
        val mech = PillarCheck.check("x/a", ind, flows, null).pillars.first { it.id == "mechanical" }
        assertEquals(mech.headline, PillarState.WARN, mech.state) // 60 t at 1 t a game day is 2.5 real days
        val bad = PillarCheck.check("x/a", ind.replace("\"qty\":60", "\"qty\":20"), flows, null).pillars.first { it.id == "mechanical" }
        assertEquals(bad.headline, PillarState.BAD, bad.state) // 20 t is under a real day
    }
}
