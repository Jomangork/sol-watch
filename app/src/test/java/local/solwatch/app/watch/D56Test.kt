package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** d36 (items 3, 4, 8, 11, 12, 13 Coming up): notification wording and false-alarm fixes. */
class D56Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private fun at(day: Double) = clock.realMsFor(day)
    private val places = mapOf("moon/tycho" to "Tycho", "moon/aristarchus" to "Aristarchus", "lapland" to "Lapland")
    private val goods = mapOf("kreep_ore" to GoodInfo("KREEP ore", "raw", 1.0), "steel" to GoodInfo("Steel", "refined", 1.0))
    private fun use(place: String, good: String) = mapOf("$place|$good" to FlowLine(-1.0, 0.0))

    // ---- item 3: refilled stock gets only the quiet note
    @Test fun aStockRefilledTwiceGetsOnlyAQuietNoteOncePerDayUntilItHitsZero() {
        val w = StockWatcher()
        val u = use("moon/tycho", "kreep_ore")
        fun read(day: Double, qty: Double) = w.update(listOf(StockLine("moon/tycho", "kreep_ore", qty, -1.0)), u, goods, places, clock, at(day))
        assertTrue(read(12_000.0, 100.0).isEmpty())
        assertEquals("stock_running_out", read(12_000.1, 40.0).single().kind) // lap 1: normal 48 h warning
        read(12_000.2, 100.0) // refill 1
        assertEquals("stock_running_out", read(12_000.3, 40.0).single().kind) // lap 2 still warns
        read(12_000.4, 100.0) // refill 2
        val quiet = read(12_000.5, 40.0).single()
        assertEquals("stock_delivery_expected", quiet.kind)
        assertEquals(Priority.LOW, quiet.priority)
        assertTrue(quiet.text, quiet.text.contains("until it hits zero") && quiet.text.contains("a game day"))
        assertTrue("same day: nothing more", read(12_000.6, 20.0).isEmpty())
        // it really runs out: counted afresh, so the next lap warns normally again
        read(12_000.7, 0.0)
        read(12_000.8, 100.0)
        assertEquals("stock_running_out", read(12_000.9, 40.0).single().kind)
        // the counters survive a restart
        val r = StockWatcher.restore(w.snapshotJson())
        assertTrue(r.snapshotJson().contains("\"r\""))
    }

    // ---- item 4
    @Test fun aFastDrainingStockSkipsAMarkWhenTheNextIsUnderAnHourAway() {
        val w = StockWatcher()
        val u = mapOf("lapland|steel" to FlowLine(-30.0, 0.0))
        fun read(day: Double, qty: Double) = w.update(listOf(StockLine("lapland", "steel", qty, -30.0)), u, goods, places, clock, at(day))
        assertTrue(read(12_000.0, 1_500.0).isEmpty()) // 50 h
        assertTrue("12.5 h left: the 12 h mark is half an hour away, skip 24", read(12_000.1, 375.0).isEmpty())
        val a = read(12_000.2, 105.0).single() // 3.5 h: the 6 h mark, next is 2.5 h away
        assertTrue(a.text, a.text.contains("(6 h warning)"))
    }

    @Test fun aSlowStockStillWarnsAtEachMark() {
        val w = StockWatcher()
        val u = mapOf("lapland|steel" to FlowLine(-1.0, 0.0))
        fun read(day: Double, qty: Double) = w.update(listOf(StockLine("lapland", "steel", qty, -1.0)), u, goods, places, clock, at(day))
        read(12_000.0, 100.0)
        assertTrue(read(12_000.1, 20.0).single().text.contains("(24 h warning)"))
    }

    @Test fun countdownSkipsAMarkWhenTheNextIsUnderAnHourAway() {
        val hour = 3_600_000L
        val e = CalendarEntry("rules", 12_590.0, 100 * hour, "world", "Landing rules", "Ships hold orbit", true, "", "rules")
        val w = CountdownWatcher()
        assertTrue(w.check(listOf(e), 0).isEmpty())
        assertTrue(w.check(listOf(e), (87.5 * hour).toLong()).isEmpty()) // 12.5 h left: skip 24 h
        val a = w.check(listOf(e), 89 * hour).single() // 11 h left
        assertTrue(a.key, a.key.endsWith(":12"))
        // item 13: the body no longer repeats the event name
        assertEquals("Coming up: Landing rules", a.title)
        assertTrue(a.text, a.text.startsWith("Starts in ") && !a.text.contains("Landing rules"))
    }

    // ---- item 8
    private fun power(qty: Double, rate: Double) = PowerState(
        listOf(PowerPlant(1, "moon/aristarchus", "fusion", 1, null)), listOf(PowerPlace("moon/aristarchus", 1.0, 1.0)), 12_411.0,
        mapOf("moon/aristarchus|he3" to qty), mapOf("moon/aristarchus|he3" to rate),
    )
    private val pnames = mapOf("moon/aristarchus" to "Aristarchus")

    @Test fun fuelMadeAtThePlaceCoversWhatThePlantsBurn() {
        val w = PowerWatcher()
        assertTrue(w.update(power(1000.0, 0.3725), pnames, clock, at(12_000.0)).isEmpty())
        assertTrue("0.37 made against 0.05 burnt: nothing", w.update(power(0.1, 0.3725), pnames, clock, at(12_000.1)).none { it.kind.startsWith("power_fuel") })
    }

    @Test fun fuelMadeButLessThanBurntCountsTheDifference() {
        val w = PowerWatcher()
        w.update(power(1000.0, 0.03), pnames, clock, at(12_000.0))
        // burn 0.05 - made 0.03 = 0.02 a game day: 0.1 t lasts 5 h; and item 12: the names
        val a = w.update(power(0.1, 0.03), pnames, clock, at(12_000.1)).single()
        assertEquals("Helium-3 low for the fusion plants at Aristarchus", a.title)
        assertTrue(a.text, a.text.startsWith("Helium-3 for the fusion plants at Aristarchus runs out in about 4 hours") || a.text.contains("(4 h warning)") || a.text.contains("(6 h warning)") || a.text.contains("(12 h warning)"))
    }

    @Test fun fissionFuelIsCalledEnrichedUranium() {
        val w = PowerWatcher()
        val s = { q: Double -> PowerState(listOf(PowerPlant(2, "moon/aristarchus", "fission", 1, null)), listOf(PowerPlace("moon/aristarchus", 1.0, 1.0)), 12_411.0, mapOf("moon/aristarchus|nuclear_fuel" to q)) }
        w.update(s(1000.0), pnames, clock, at(12_000.0))
        val a = w.update(s(0.1), pnames, clock, at(12_000.1)).single()
        assertEquals("Enriched uranium low for the fission plants at Aristarchus", a.title)
    }

    // ---- item 11
    @Test fun storageTextShowsSmallTonnagesAndDropsZeroGoods() {
        val w = StorageWatcher()
        val names = mapOf("lapland" to "Lapland")
        fun room(now: Double, h: Double) = listOf(StorageRoom("lapland", "dry", 100.0, 90.0, 5.0, 0.4, now + h, listOf("he3" to 0.37, "ice" to 0.0)))
        w.update(room(12_000.0, 100.0), names, clock, at(12_000.0))
        w.update(room(12_000.1, 10.0), names, clock, at(12_000.1))
        val a = w.update(room(12_000.2, 10.0), names, clock, at(12_000.2)).single()
        assertTrue(a.text, a.text.contains("he3 +0.37 t/game day"))
        assertFalse(a.text, a.text.contains("ice"))
        assertTrue(a.text, a.text.contains("5.0 t free"))
    }

    @Test fun smallUseFiguresKeepTwoSignificantDigits() {
        val w = StockWatcher()
        val u = mapOf("lapland|steel" to FlowLine(-0.13, 0.0))
        fun read(day: Double, qty: Double) = w.update(listOf(StockLine("lapland", "steel", qty, -0.13)), u, goods, places, clock, at(day))
        read(12_000.0, 100.0)
        val a = read(12_000.1, 2.0).single()
        assertTrue(a.text, a.text.contains("using 0.13 a game day"))
    }

    // ---- item 3 (confirmed route)
    private fun loop(stops: String, dest: String = "moon/aristarchus", cargo: String = "") =
        """{"industry":{"vehicles":[{"id":5,"kind":"surface_train","destinationId":"$dest",$cargo "stops":[$stops]}]}}"""
    private fun load(place: String, good: String, upTo: Boolean = false) = """{"placeId":"$place","upTo":$upTo,"load":{"goodId":"$good","qty":500}}"""

    @Test fun aLoopThatLoadsAtAnotherStopServesThisPlace() {
        val inb = Inbound.parse(loop(load("moon/aristarchus", "kreep_ore") + "," + """{"placeId":"moon/tycho"}"""))
        assertTrue("moon/tycho|kreep_ore" in inb.served)
        assertTrue("an up-to stop here does not count", Inbound.parse(loop(load("moon/aristarchus", "kreep_ore") + "," + """{"placeId":"moon/tycho","upTo":true}""")).served.none { it.startsWith("moon/tycho|") })
        assertFalse("pick-up place itself is not served", "moon/aristarchus|kreep_ore" in inb.served)
        val w = StockWatcher()
        val u = use("moon/tycho", "kreep_ore")
        fun read(day: Double, qty: Double) = w.update(listOf(StockLine("moon/tycho", "kreep_ore", qty, -1.0)), u, goods, places, clock, at(day), inb)
        read(12_000.0, 100.0)
        val a = read(12_000.1, 40.0).single()
        assertEquals("stock_delivery_expected", a.kind)
        assertTrue("once a day", read(12_000.2, 20.0).isEmpty())
    }

    @Test fun aStopThatOnlyPicksTheGoodUpHereDoesNotCount() {
        val inb = Inbound.parse(loop(load("moon/tycho", "kreep_ore") + "," + """{"placeId":"moon/aristarchus"}"""))
        assertFalse("moon/tycho|kreep_ore" in inb.served)
        assertTrue(inb.served.none { it.startsWith("moon/tycho|") })
    }

    @Test fun aVehicleCarryingTheGoodToThisPlaceCounts() {
        val inb = Inbound.parse(loop("", dest = "moon/tycho", cargo = """"cargoGoodId":"kreep_ore","cargoQty":50.0,"extraCargo":[{"goodId":"steel","qty":5}],"""))
        assertTrue("moon/tycho|kreep_ore" in inb.served && "moon/tycho|steel" in inb.served)
    }
}
