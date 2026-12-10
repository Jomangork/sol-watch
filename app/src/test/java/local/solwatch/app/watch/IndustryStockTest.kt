package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class IndustryStockTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val places = mapOf("lapland" to "Lapland", "carajas" to "Carajas")
    private val goods = mapOf(
        "steel" to GoodInfo("Steel", "refined", 1.0), "water" to GoodInfo("Water", "raw", 1.0), "fuel" to GoodInfo("Fuel", "propellant", 1.0),
    )
    private fun at(day: Double) = clock.realMsFor(day)

    /** A stock of [good] at [place] that lasts [hours] real hours at 10 units a game day, used up by production. */
    private fun line(hours: Double, good: String = "steel", place: String = "lapland", rate: Double = -10.0) = StockLine(place, good, hours * -rate, rate)
    private val production = FlowLine(consumed = -10.0, upkeep = 0.0)
    private fun flow(vararg keys: String, f: FlowLine = production) = keys.associateWith { f }

    private fun StockWatcher.read(day: Double, stock: List<StockLine>, flows: Map<String, FlowLine> = flow("lapland|steel", "lapland|water", "carajas|steel", "carajas|water", "lapland|fuel")) =
        update(stock, flows, goods, places, clock, at(day))

    @Test
    fun parseReadsConsumedAndUpkeepAndSkipsRowsWithoutAPlaceOrGood() {
        val m = FlowsParse.stock(
            """{"asOfDay":1,"stock":[{"placeId":"lapland","goodId":"steel","consumed":-3.5,"upkeep":0,"bought":2},
               {"placeId":"moon","goodId":"water","consumed":null},{"goodId":"x"},null]}""",
        )
        assertEquals(setOf("lapland|steel", "moon|water"), m.keys)
        assertEquals(-3.5, m.getValue("lapland|steel").consumed, 0.0)
        assertEquals(0.0, m.getValue("moon|water").consumed, 0.0)
        assertTrue(FlowsParse.stock("""{"x":1}""").isEmpty())
    }

    @Test
    fun theFirstLookIsSilentEvenForAStockAlreadyInsideTheMarks() {
        val w = StockWatcher()
        assertTrue(w.read(12_100.0, listOf(line(3.0))).isEmpty())
        assertTrue(w.read(12_100.1, listOf(line(2.9))).isEmpty())
    }

    @Test
    fun eachMarkFiresOnceWith72And48NormalAnd24AndBelowUrgent() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(100.0)))
        val a72 = w.read(12_100.1, listOf(line(70.0))).single()
        assertEquals("stock_running_out", a72.kind)
        assertEquals(Priority.NORMAL, a72.priority)
        assertTrue(a72.text, a72.text.startsWith("Steel at Lapland will be gone in"))
        assertTrue(a72.text, a72.text.contains("72 h warning") && a72.text.contains("Production input"))
        assertTrue("same mark never repeats", w.read(12_100.2, listOf(line(69.0))).isEmpty())
        assertEquals(Priority.NORMAL, w.read(12_100.3, listOf(line(47.0))).single().priority)
        val a24 = w.read(12_100.4, listOf(line(23.0))).single()
        assertEquals("stock_running_out", a24.kind) // d37: 24 h is still Gentle
        assertEquals(Priority.NORMAL, a24.priority)
        assertEquals(Priority.URGENT, w.read(12_100.5, listOf(line(11.0))).single().priority)
        assertEquals(Priority.URGENT, w.read(12_100.6, listOf(line(3.5))).single().priority)
        val last = w.read(12_100.7, listOf(line(0.8))).single()
        assertTrue(last.text, last.text.contains("1 h warning"))
    }

    @Test
    fun crossingSeveralMarksAtOnceFiresOneAlertNamingTheLatest() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(100.0)))
        val a = w.read(12_100.1, listOf(line(3.0))).single()
        assertTrue(a.text, a.text.contains("6 h warning"))
    }

    @Test
    fun aStockNotFallingBecauseOfUseIsLeftAlone() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(100.0)))
        // falling, but the flows show no production use or upkeep (it is being sold or shipped): no warning
        assertTrue(w.read(12_100.1, listOf(line(3.0)), flow("lapland|steel", f = FlowLine(0.0, 0.0))).isEmpty())
        // not falling at all
        assertTrue(w.read(12_100.2, listOf(StockLine("lapland", "steel", 30.0, 5.0))).isEmpty())
        // nothing left
        assertTrue(w.read(12_100.3, listOf(StockLine("lapland", "steel", 0.0, -5.0))).isEmpty())
    }

    @Test
    fun upkeepIsCalledMaintenance() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(100.0, "water")))
        val a = w.read(12_100.1, listOf(line(10.0, "water")), flow("lapland|water", f = FlowLine(0.0, -10.0))).single()
        assertTrue(a.text, a.text.contains("Maintenance:"))
    }

    @Test
    fun aStockThatWobblesIsNotWarnedAgainButARealRefillRearmsIt() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(100.0)))
        val first = w.read(12_100.1, listOf(line(3.5))).single() // 4 h mark with 35 units
        // the use rate dips (the stock looks 10 hours away) but nothing was added: no new warning, and no repeat when it falls again
        assertTrue(w.read(12_100.2, listOf(StockLine("lapland", "steel", 35.0, -3.5))).isEmpty())
        assertTrue(w.read(12_100.3, listOf(line(3.4))).isEmpty())
        // a real refill (well over 1.25 times what it had) rearms the warnings
        assertTrue(w.read(12_100.4, listOf(line(100.0))).isEmpty())
        val again = w.read(12_100.5, listOf(line(70.0))).single()
        assertTrue(again.text, again.text.contains("72 h warning"))
        assertNotEquals("a new episode has a new key", first.key, again.key)
    }

    @Test
    fun aStockAlreadyEmptyForPracticalPurposesIsNotAnnounced() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(100.0), line(100.0, "water")))
        val out = w.read(12_100.1, listOf(line(0.1), StockLine("lapland", "water", 0.01, -0.001))) // 6 minutes left; 0.01 left
        assertTrue(out.isEmpty())
    }

    @Test
    fun everythingFoundInOneReadIsGroupedPerPlaceAndUrgency() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(100.0), line(100.0, "water"), line(100.0, place = "carajas"), line(100.0, "fuel")))
        val out = w.read(
            12_100.1,
            listOf(line(3.0), line(10.0, "water"), line(30.0, place = "carajas"), line(60.0, "fuel")),
        )
        // lapland: steel 4 h and water 12 h are both urgent -> one alert; fuel 72 h is normal -> another; carajas steel 48 h -> another
        assertEquals(3, out.size)
        val urgent = out.single { it.priority == Priority.URGENT }
        assertEquals("Stock running out at Lapland", urgent.title)
        assertTrue(urgent.text, urgent.text.startsWith("2 goods are running low at Lapland:"))
        assertTrue(urgent.text, urgent.text.indexOf("Steel") in 0 until urgent.text.indexOf("Water")) // soonest first
        assertEquals(setOf("Lapland", "Carajas"), out.map { it.title.substringAfterLast(" at ") }.toSet())
        assertEquals(3, out.map { it.key }.toSet().size)
    }

    @Test
    fun aStockFirstSeenLaterAndAlreadyLowIsAnnouncedButOnlyAfterTheFirstLook() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(100.0)))
        val a = w.read(12_100.1, listOf(line(100.0), line(3.0, "water"))).single()
        assertTrue(a.text, a.text.startsWith("Water at Lapland will be gone in"))
    }

    @Test
    fun aRowThatDisappearsIsForgottenAndOneNotFallingKeepsItsWarnings() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(100.0)))
        assertEquals(1, w.read(12_100.1, listOf(line(3.0))).size)
        // flows stop showing use for a moment (made and used at about the same rate): warnings are kept
        assertTrue(w.read(12_100.2, listOf(line(3.0)), flow("lapland|steel", f = FlowLine(0.0, 0.0))).isEmpty())
        assertTrue("same mark, no repeat", w.read(12_100.3, listOf(line(3.0))).isEmpty())
        // gone from the list, then back already low: a first sighting after the first look is announced
        w.read(12_100.4, emptyList())
        assertEquals(1, w.read(12_100.5, listOf(line(3.0))).size)
    }

    @Test
    fun savedStateSurvivesARestartAndADamagedStateStartsQuiet() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(100.0)))
        assertEquals(1, w.read(12_100.1, listOf(line(3.0))).size)
        val back = StockWatcher.restore(w.snapshotJson())
        assertTrue("no repeat after restart", back.read(12_100.2, listOf(line(2.9))).isEmpty())
        val fresh = StockWatcher.restore("{ broken")
        assertTrue("damaged state: the first look is silent", fresh.read(12_100.0, listOf(line(3.0))).isEmpty())
        assertTrue(fresh.read(12_100.1, listOf(line(2.9))).isEmpty())
    }

    @Test
    fun withoutAClockNothingFires() {
        assertTrue(StockWatcher().update(listOf(line(3.0)), flow("lapland|steel"), goods, places, null, 0L).isEmpty())
    }

    @Test
    fun theKindsAreInTheAlertsScreenWithTheAgreedDefaults() {
        for (id in listOf("stock_running_out", "stock_running_out_soon")) assertTrue(id, AlertKinds.all.any { it.id == id })
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("stock_running_out"))
        assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel("stock_running_out_soon"))
    }

    @Test
    fun theRealSavedRepliesGiveAPictureAndTheFirstLookIsSilent() {
        val ind = File("../../prototype/samples/industry.json")
        val fl = File("../../prototype/samples/industry_flows.json")
        val gd = File("../../prototype/samples/reference_goods.json")
        assumeTrue("saved samples not on this PC", ind.exists() && fl.exists() && gd.exists())
        val stock = IndustryParse.stock(ind.readText())
        val flows = FlowsParse.stock(fl.readText())
        assertEquals(778, stock.size)
        assertTrue(flows.size > 500)
        val w = StockWatcher()
        assertTrue("first look is silent", w.update(stock, flows, IndustryParse.goods(gd.readText()), places, clock, at(12_164.8)).isEmpty())
        val falling = stock.count { s -> s.rate < 0 && s.qty > 0 && flows["${s.placeId}|${s.goodId}"]?.let { it.consumed < 0 || it.upkeep < 0 } == true }
        println("real stock rows: ${stock.size}; falling because of production or upkeep: $falling")
        assertTrue(falling in 1 until stock.size)
    }

    @Test
    fun theWatcherKeepsAForecastOfWhenEachUsedUpGoodRunsOut() {
        val w = StockWatcher()
        w.read(12_100.0, listOf(line(10.0)))
        val f = w.forecasts.single()
        assertEquals(clock.realMsFor(12_110.0).toDouble(), f.atMs.toDouble(), 1_000.0)
        assertTrue(f.title, f.title.startsWith("Steel out at Lapland"))
        // not being used up (no production use or upkeep): no forecast
        w.read(12_100.1, listOf(line(10.0)), flow("lapland|steel", f = FlowLine(0.0, 0.0)))
        assertTrue(w.forecasts.isEmpty())
    }
}
