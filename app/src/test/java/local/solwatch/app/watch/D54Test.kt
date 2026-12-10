package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** d35: mass drivers, replaying Asgard (callisto/b) on 7 Dec 2026: a booking left on, launching hourly to Europa orbit. */
class D54Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_600.0, timeScale = 24.0)
    private val names = mapOf("supplies" to "Mechanical supplies", "crew_supplies" to "Organic supplies", "structure" to "Structures")
    private val places = mapOf("callisto/b" to "Asgard", "orbit/europa" to "Europa orbit", "moon/tycho" to "Tycho", "LEO" to "LEO")
    private val crew = mapOf("callisto/b" to (33.0 to 40.0))

    private fun ship(id: Long, day: Double, sup: Double, org: Double) =
        """{"id":$id,"fromId":"callisto/b","toId":"orbit/europa","cargo":[{"goodId":"structure","qty":300},{"goodId":"supplies","qty":$sup},{"goodId":"crew_supplies","qty":$org}],"launchDay":$day,"arriveDay":${day + 5}}"""

    private fun body(last: Double?, ships: List<String>, tycho: String = "") = """{"surface":{"drivers":[
        {"id":99,"placeId":"callisto/b","orders":[],"lastLaunchDay":${last ?: "null"},"readyDay":null}$tycho],
        "shipments":[${ships.joinToString(",")}]},
        "industry":{"keepStocked":[{"placeId":"callisto/b","targets":[{"goodId":"supplies","qty":4200},{"goodId":"crew_supplies","qty":400}],
          "use":[{"goodId":"supplies","qty":21},{"goodId":"crew_supplies","qty":2}]}]}}"""

    private fun DriverWatcher.read(day: Double, b: String, sup: Double, org: Double) =
        update(DriverData.parse(b), mapOf("callisto/b|supplies" to sup, "callisto/b|crew_supplies" to org), crew, names, places, clock, clock.realMsFor(day))

    @Test fun asgardDay() {
        val w = DriverWatcher()
        // first look: nothing launched yet, nothing to say
        assertTrue(w.read(12_600.0, body(null, emptyList()), 3_000.0, 2_142.8).isEmpty())
        // launch 1: 2,000 mechanical supplies left (over 95 hours of use): a one-off could be meant, nothing to say
        assertTrue(w.read(12_600.1, body(12_600.05, listOf(ship(1, 12_600.05, 1_000.0, 1_000.0))), 2_000.0, 1_142.8).isEmpty())
        // launch 2: the same load again, no standing orders: "still launching?", and the next launch would take the rest of both
        val a2 = w.read(12_601.1, body(12_601.05, listOf(ship(1, 12_600.05, 1_000.0, 1_000.0), ship(2, 12_601.05, 1_000.0, 1_000.0))), 1_000.0, 142.8)
        val repeat = a2.single { it.kind == "driver_repeat" }
        assertEquals("Mass driver at Asgard still launching?", repeat.title)
        assertTrue(repeat.text, repeat.text.contains("launched 2 times to Europa orbit") && repeat.text.contains("no standing orders showing"))
        val drain = a2.single { it.kind == "driver_will_drain" }
        assertEquals("Mass driver may drain Mechanical supplies, Organic supplies at Asgard", drain.title)
        assertTrue(drain.text, drain.text.startsWith("If its booking is still on, Asgard's mass driver launches again in 57 min to Europa orbit"))
        assertTrue(drain.text, drain.text.contains("• Organic supplies: would take about 143 of 143, nothing left.") && drain.text.contains("The 33 crew there ration"))
        assertTrue(drain.text, drain.text.contains("Nothing is kept back"))
        // launch 3 empties both: one alert; no second "still launching?"
        val a3 = w.read(12_602.1, body(12_602.05, listOf(ship(2, 12_601.05, 1_000.0, 1_000.0), ship(3, 12_602.05, 1_000.0, 142.8))), 0.0, 0.0)
        assertFalse(a3.any { it.kind == "driver_repeat" })
        assertEquals("Mass driver emptied Mechanical supplies, Organic supplies at Asgard", a3.single { it.kind == "driver_emptied" }.title)
        // after a restart nothing is told twice
        val r = DriverWatcher.restore(w.snapshotJson())
        assertTrue(r.read(12_602.2, body(12_602.05, listOf(ship(2, 12_601.05, 1_000.0, 1_000.0), ship(3, 12_602.05, 1_000.0, 142.8))), 0.0, 0.0).isEmpty())
    }

    @Test fun firstStartSummaryAndKeep() {
        val tycho = """,{"id":2,"placeId":"moon/tycho","orders":[{"toId":"LEO","goodId":"supplies","perDay":26},{"keep":400,"toId":"LEO","goodId":"nuclear_fuel","perDay":2},{"toId":"LEO","goodId":"pd_round","perDay":null}],"lastLaunchDay":12590.0,"readyDay":null}"""
        val w = DriverWatcher()
        val b = body(12_601.05, listOf(ship(1, 12_600.05, 1_000.0, 1_000.0), ship(2, 12_601.05, 1_000.0, 1_000.0)), tycho)
        val first = w.update(DriverData.parse(b), mapOf("callisto/b|supplies" to 5_000.0, "callisto/b|crew_supplies" to 5_000.0, "moon/tycho|supplies" to 24_664.0), crew, names, places, clock, clock.realMsFor(12_601.1))
        val s = first.single { it.kind == "driver_setup" }
        // Tycho's supplies order has Keep 0 (its nuclear fuel keeps 400; PD rounds are not an upkeep good); Asgard repeats with no orders
        assertTrue(s.text, s.text.contains("Tycho's mass driver: Mechanical supplies to LEO has Keep 0"))
        assertFalse(s.text, s.text.contains("nuclear", ignoreCase = true) || s.text.contains("pd_round") || s.text.contains("Pd round"))
        assertTrue(s.text, s.text.contains("Asgard's mass driver has launched at least 2 times to Europa orbit"))
        // nothing more about them on the next look
        assertTrue(w.update(DriverData.parse(b), mapOf("callisto/b|supplies" to 5_000.0, "callisto/b|crew_supplies" to 5_000.0, "moon/tycho|supplies" to 24_664.0), crew, names, places, clock, clock.realMsFor(12_601.2)).isEmpty())
    }

    @Test fun keepHoldsBack() {
        val withKeep = """{"surface":{"drivers":[{"id":5,"placeId":"callisto/b","orders":[{"keep":4200,"toId":"orbit/europa","goodId":"supplies","perDay":null}],"lastLaunchDay":12600.05,"readyDay":null}],
            "shipments":[{"id":9,"fromId":"callisto/b","toId":"orbit/europa","cargo":[{"goodId":"supplies","qty":500}],"launchDay":12600.05,"arriveDay":12605}]},
            "industry":{"keepStocked":[{"placeId":"callisto/b","targets":[{"goodId":"supplies","qty":4200}]}]}}"""
        val w = DriverWatcher()
        w.update(DriverData.parse("""{"surface":{"drivers":[],"shipments":[]}}"""), emptyMap(), null, names, places, clock, clock.realMsFor(12_600.0))
        val a = w.update(DriverData.parse(withKeep), mapOf("callisto/b|supplies" to 4_700.0), null, names, places, clock, clock.realMsFor(12_600.1))
        assertTrue(a.map { it.title }.toString(), a.isEmpty()) // Keep 4,200 = the target: nothing can drain it
    }

    private fun site(id: Long, good: String, held: String, limiting: String = "") = SiteLine(id, "callisto/b", "refinery", good, 10.0, 0.0, held, limiting)

    @Test fun noCrewNotRepeatedAfterUpdatingFromOldState() {
        // state saved by d33 (no "noCrew" list): a site already stalled without crew is not told again
        val old = """{"seeded":true,"stalls":{"1":{"r":"staffing/stopped","n":5}},"announced":{},"slow":{}}"""
        val w = SiteWatcher.restore(old)
        val c = mapOf("callisto/b" to (0.0 to 3.0))
        val t = clock.realMsFor(12_600.0)
        assertTrue(w.update(listOf(site(1, "steel", "staffing")), emptyMap(), emptyMap(), c, names, places, clock, t).isEmpty())
        assertTrue(w.update(listOf(site(1, "steel", "staffing")), emptyMap(), emptyMap(), c, names, places, clock, t + 600_000L).isEmpty())
    }

    @Test fun outOfMechanicalSuppliesSaysItCannotRestart() {
        val w = SiteWatcher()
        val t = clock.realMsFor(12_600.0)
        val sites = listOf(site(1, "supplies", "upkeep", "supplies"), site(2, "steel", "upkeep", "supplies"))
        w.update(emptyList(), emptyMap(), emptyMap(), null, names, places, clock, t)
        w.update(sites, emptyMap(), emptyMap(), null, names, places, clock, t + 300_000L)
        val a = w.update(sites, emptyMap(), emptyMap(), null, names, places, clock, t + 600_000L).single()
        assertTrue(a.text, a.text.contains("so Asgard can't restart by itself"))
    }

    @Test fun aBookingThatIsDueSaysIgnoreIfStopped() {
        val w = DriverWatcher()
        w.read(12_600.0, body(null, emptyList()), 3_000.0, 2_000.0)
        // read 10 min after the launch was due (2 launches an hour apart, the last at 12,601.05): only 20 supplies left
        val a = w.read(12_602.05 + 10.0 / 60, body(12_601.05, listOf(ship(1, 12_600.05, 1_000.0, 1_000.0), ship(2, 12_601.05, 1_000.0, 1_000.0))), 20.0, 2_000.0)
        val d = a.single { it.kind == "driver_will_drain" }
        assertTrue(d.text, d.text.startsWith("Asgard's mass driver was due to launch again 10 min ago to Europa orbit") && d.text.contains("If you stopped the booking, ignore this."))
    }
}
