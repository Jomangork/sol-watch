package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PowerWatcherTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val names = mapOf("callisto/a" to "Callisto A")
    private var step = 0
    private fun nowMs() = clock.realMsFor(12_000.0 + (step++))

    private fun state(
        share: Double = 1.0, life: Double = 1.0, fissionLevel: Int = 10, fuelT: Double = 1000.0,
        extraPlant: Boolean = false, fusion: Boolean = false, fusionFuel: Double = 1000.0,
    ): PowerState {
        val plants = arrayListOf(PowerPlant(1, "callisto/a", "fission", fissionLevel, null))
        if (extraPlant) plants += PowerPlant(2, "callisto/a", "solar", 1, null)
        val fuel = hashMapOf("callisto/a|nuclear_fuel" to fuelT)
        if (fusion) { plants += PowerPlant(3, "callisto/a", "fusion", 2, null); fuel["callisto/a|he3"] = fusionFuel }
        return PowerState(plants, listOf(PowerPlace("callisto/a", share, life)), 12_411.0, fuel)
    }

    private fun run(w: PowerWatcher, s: PowerState) = w.update(s, names, clock, nowMs())

    @Test
    fun theFirstLookAnnouncesAShortPlaceOnceButStaysSilentOnFuel() {
        val w = PowerWatcher()
        val first = run(w, state(share = 0.5, life = 0.5, fuelT = 1.0))
        assertEquals(setOf("power_short", "power_life_short"), first.map { it.kind }.toSet())
        assertTrue(run(w, state(share = 0.5, life = 0.5, fuelT = 1.0)).none { it.kind == "power_short" || it.kind == "power_life_short" })
        run(w, state()) // recovered
        assertEquals(1, run(w, state(share = 0.95)).count { it.kind == "power_short" })
    }

    @Test
    fun aSavedStateFromBeforeTheUpdateAnnouncesPlacesAlreadyShortOnce() {
        val json = """{"seeded":true,"short":{"callisto/a":4},"life":{"callisto/a":false},"fuel":{}}"""
        val w = PowerWatcher.restore(json)
        assertEquals(1, run(w, state(share = 0.2)).count { it.kind == "power_short" })
        assertTrue(run(w, state(share = 0.2)).isEmpty())
    }

    @Test
    fun aShortfallAlertsAtEachWorseStepOnly() {
        val w = PowerWatcher()
        run(w, state())
        val a = run(w, state(share = 0.95)).single()
        assertEquals("power_short", a.kind)
        assertEquals("Power", a.topic)
        assertTrue(a.text, a.text.startsWith("Callisto A gets only 95%"))
        assertTrue(run(w, state(share = 0.93)).isEmpty())
        assertEquals(1, run(w, state(share = 0.6)).size) // below 75 (and 90): one alert
        assertTrue(run(w, state(share = 0.7)).isEmpty())
        run(w, state(share = 1.0)) // recovered
        assertEquals(1, run(w, state(share = 0.8)).size) // short again: alerts again
    }

    @Test
    fun lifeSupportShortIsUrgentAndFiresOnTheTransition() {
        val w = PowerWatcher()
        run(w, state())
        val a = run(w, state(life = 0.8)).single { it.kind == "power_life_short" }
        assertEquals(Priority.URGENT, a.priority)
        assertTrue(run(w, state(life = 0.7)).none { it.kind == "power_life_short" })
        assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel("power_life_short"))
    }

    @Test
    fun fuelWarnsAtTheMarksUsingTheBurnRateAndRefillRestartsIt() {
        // 10 levels burn 0.1 t a game day = 0.1 t an hour: 1000 t lasts 10,000 h, 6 t lasts 60 h
        val w2 = PowerWatcher()
        run(w2, state(fuelT = 1000.0))
        val a = run(w2, state(fuelT = 7.0)).single() // 70 h: crossed 72
        assertEquals("power_fuel", a.kind)
        assertEquals(Priority.NORMAL, a.priority)
        assertTrue(a.text, a.text.contains("runs out in about 70 hours at full burn (72 h warning)"))
        assertTrue(run(w2, state(fuelT = 6.9)).isEmpty())
        assertEquals("power_fuel", run(w2, state(fuelT = 2.0)).single().kind) // 20 h: crossed 24, still Gentle (d37)
        val soon = run(w2, state(fuelT = 1.0)).single() // 10 h: crossed 12
        assertEquals("power_fuel_soon", soon.kind)
        assertEquals(Priority.URGENT, soon.priority)
        run(w2, state(fuelT = 1000.0)) // refuelled
        assertEquals("power_fuel", run(w2, state(fuelT = 7.0)).single().kind)
    }

    @Test
    fun fusionFuelUsesItsOwnBurnRate() {
        val w = PowerWatcher()
        run(w, state(fusion = true))
        // 2 levels burn 0.1 t an hour; 7 t = 70 h
        val a = run(w, state(fusion = true, fusionFuel = 7.0)).single()
        assertEquals("power_fuel", a.kind)
        assertTrue(a.title, a.title.startsWith("Helium-3 low for the fusion"))
    }

    @Test
    fun fusionFuelThatOtherSitesAlsoUseIsLeftToTheStockAlertsButFissionAddsTheOtherUse() {
        val w = PowerWatcher()
        val plants = listOf(PowerPlant(3, "callisto/a", "fusion", 1, null), PowerPlant(1, "callisto/a", "fission", 1, null))
        fun st(he3: Double, rate: Double, u: Double, urate: Double) = PowerState(
            plants, listOf(PowerPlace("callisto/a", 1.0, 1.0)), 12_411.0,
            mapOf("callisto/a|he3" to he3, "callisto/a|nuclear_fuel" to u),
            mapOf("callisto/a|he3" to rate, "callisto/a|nuclear_fuel" to urate),
        )
        run(w, st(1000.0, -1.0, 1000.0, -0.04))
        // he3 is used by a refinery (rate -1): no fusion alert even when low; uranium drain is 0.01 + 0.04 = 0.05 an hour: 3.5 t = 70 h
        val a = run(w, st(0.5, -1.0, 3.5, -0.04)).single()
        assertEquals("power_fuel", a.kind)
        assertTrue(a.title, a.title.startsWith("Enriched uranium low for the fission"))
        assertTrue(a.text, a.text.contains("about 70 hours"))
    }

    @Test
    fun aFinishedPlantLevelIsLeftToTheConstructionAlert() {
        val w = PowerWatcher()
        run(w, state())
        assertTrue(run(w, state(fissionLevel = 11)).isEmpty())
        assertTrue(run(w, state(fissionLevel = 11, extraPlant = true)).isEmpty())
    }

    @Test
    fun stateSurvivesARestartAndGarbageStartsFresh() {
        val w = PowerWatcher()
        run(w, state())
        val back = PowerWatcher.restore(w.snapshotJson())
        assertEquals("power_short", run(back, state(share = 0.5)).single().kind)
        val told = PowerWatcher.restore(back.snapshotJson())
        assertTrue(run(told, state(share = 0.5)).isEmpty()) // already told: quiet after a restart
        assertEquals(1, run(PowerWatcher.restore("garbage"), state(share = 0.5)).size) // fresh start: a short place is announced
        assertTrue(PowerWatcher().update(state(), names, null, 0L).isEmpty())
    }

    @Test
    fun kindsAreRegisteredAndTheCalendarGetsTheRulesDay() {
        for (id in listOf("power_short", "power_life_short", "power_fuel", "power_fuel_soon")) {
            assertTrue(id, AlertKinds.all.any { it.id == id && it.category == "Power" })
        }
        assertTrue("Power" in AlertKinds.categories)
        assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel("power_fuel_soon"))
        val e = Calendar.build(clock, clock.realMsFor(12_000.0), null, null, TechNames(), powerRulesDay = 12_411.0).single { it.id == "power_rules" }
        assertTrue(e.major)
        assertEquals("world", e.kind)
        assertEquals(CalendarSource.POWER, CalendarBook.sourceOf(e))
        assertTrue(Calendar.build(clock, clock.realMsFor(12_000.0), null, null, TechNames()).none { it.id == "power_rules" })
    }

    @Test
    fun theSavedRealReplyParsesAndStartsQuiet() {
        val f = File("../../prototype/samples/industry.json")
        assumeTrue("saved samples not on this PC", f.exists())
        val s = PowerState.parse(f.readText())
        assertNotNull(s)
        s!!
        assertEquals(41, s.plants.size)
        assertEquals(33, s.places.size)
        assertEquals(12_411.38, s.rulesDay!!, 0.01)
        assertTrue("some fission fuel stock seen", s.fuel.keys.any { it.endsWith("|nuclear_fuel") })
        val c = GameClock(1_800_000_000_000L, 12_175.0, 24.0)
        val w = PowerWatcher()
        assertTrue(w.update(s, emptyMap(), c, c.realMsFor(12_175.7)).isEmpty())
        assertTrue("a second look of the same data is quiet too", w.update(s, emptyMap(), c, c.realMsFor(12_175.8)).isEmpty())
    }
}
