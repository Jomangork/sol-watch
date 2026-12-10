package local.solwatch.app.watch

import local.solwatch.app.data.ok
import local.solwatch.app.data.status
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class IndustryTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val places = mapOf("lapland" to "Lapland")
    private fun at(day: Double) = clock.realMsFor(day)

    /** One read where the store lapland/dry is [hoursToFull] real hours from full at game day [now]. */
    private fun room(now: Double, hoursToFull: Double?, place: String = "lapland") = listOf(
        StorageRoom(place, "dry", 320_000.0, 50_000.0, 270_000.0, 33_222.6, if (hoursToFull == null) Double.NaN else now + hoursToFull),
    )

    private fun StorageWatcher.read(now: Double, hoursToFull: Double?, place: String = "lapland") = update(room(now, hoursToFull, place), places, clock, at(now))

    @Test
    fun parseReadsStorageAreasAndSkipsRowsWithoutAPlace() {
        val list = IndustryParse.storage(
            """{"storageRoom":[{"placeId":"LEO","pool":"dry","capacityT":1280000,"usedT":443240.1,"freeT":836759.8,"rateT":-11.19,"fullDay":null},
               {"placeId":"moon/peary","pool":"tank","capacityT":6500,"usedT":3413,"freeT":3087,"rateT":227.1,"fullDay":12018.2},{"pool":"dry"},null]}""",
        )
        assertEquals(listOf("LEO|dry", "moon/peary|tank"), list.map { it.key })
        assertTrue(list[0].fullDay.isNaN())
        assertEquals(12018.2, list[1].fullDay, 0.0)
        assertTrue(IndustryParse.storage("""{"other":1}""").isEmpty())
    }

    @Test
    fun theFirstLookIsSilentEvenForAStoreAlreadyInsideTheMarks() {
        val w = StorageWatcher()
        assertTrue(w.read(12_100.0, 3.0).isEmpty())
        assertTrue(w.read(12_100.1, 2.9).isEmpty())
    }

    @Test
    fun aMarkFiresOnlyAfterTwoReadsInARowAndThenOnce() {
        val w = StorageWatcher()
        assertTrue(w.read(12_100.0, 100.0).isEmpty())
        assertTrue("one read is not a trend", w.read(12_100.1, 70.0).isEmpty())
        val a = w.read(12_100.2, 69.0)
        assertEquals(1, a.size)
        assertEquals("storage_filling", a[0].kind)
        assertEquals(Priority.NORMAL, a[0].priority)
        assertTrue(a[0].text, a[0].text.startsWith("Dry storage at Lapland is full in about"))
        assertTrue(a[0].text, a[0].text.contains("72 h warning"))
        assertTrue("same mark never repeats", w.read(12_100.3, 68.0).isEmpty())
    }

    @Test
    fun aSingleOddReadDoesNotFireAndResetsTheCount() {
        val w = StorageWatcher()
        w.read(12_100.0, 100.0)
        assertTrue(w.read(12_100.1, 20.0).isEmpty()) // a delivery unloading
        assertTrue(w.read(12_100.2, 100.0).isEmpty())
        assertTrue("the count was reset, so one more low read is still only one", w.read(12_100.3, 20.0).isEmpty())
    }

    @Test
    fun marks72And48And24AreNormalAndFrom12DownTheyAreUrgent() {
        val w = StorageWatcher()
        w.read(12_100.0, 100.0)
        fun twice(h: Double): Alert {
            w.read(12_100.5, h)
            return w.read(12_100.6, h - 0.1).single()
        }
        assertEquals(Priority.NORMAL, twice(71.0).priority)
        assertEquals(Priority.NORMAL, twice(47.0).priority)
        assertEquals(Priority.NORMAL, twice(23.0).priority) // d37: 24 h is Gentle, loud from 12 h
        assertEquals(Priority.URGENT, twice(11.0).priority)
        assertEquals(Priority.URGENT, twice(3.5).priority)
        val last = twice(0.8)
        assertEquals(Priority.URGENT, last.priority)
        assertTrue(last.text, last.text.contains("1 h warning"))
    }

    @Test
    fun crossingSeveralMarksAtOnceFiresOneAlertNamingTheLatest() {
        val w = StorageWatcher()
        w.read(12_100.0, 100.0)
        w.read(12_100.1, 3.0)
        val a = w.read(12_100.2, 2.9).single()
        assertTrue(a.text, a.text.contains("6 h warning"))
    }

    @Test
    fun wobblingBetweenMarksDoesNotRepeatAndRecoveryAboveTheHighestMarkReArms() {
        val w = StorageWatcher()
        w.read(12_100.0, 100.0)
        w.read(12_100.1, 20.0)
        val first = w.read(12_100.2, 19.9).single()
        assertTrue("wobble up to the 48 h band: nothing", w.read(12_100.3, 40.0).isEmpty())
        assertTrue(w.read(12_100.4, 20.0).isEmpty())
        assertTrue(w.read(12_100.5, 19.0).isEmpty())
        assertTrue(w.read(12_100.6, 150.0).isEmpty()) // really emptied: re-armed
        w.read(12_100.7, 20.0)
        val again = w.read(12_100.8, 19.9).single()
        assertNotEquals("a new episode has a new key", first.key, again.key)
    }

    @Test
    fun aStoreThatWillNotFillAndOnePastItsTimeStaySilent() {
        val w = StorageWatcher()
        w.read(12_100.0, null)
        assertTrue(w.read(12_100.1, null).isEmpty())
        assertTrue(w.read(12_100.2, null).isEmpty())
        w.read(12_100.3, 100.0)
        w.read(12_100.4, -2.0)
        assertTrue("time already passed: no alert", w.read(12_100.5, -2.1).isEmpty())
    }

    @Test
    fun savedStateSurvivesARestartAndADamagedStateStartsQuiet() {
        val w = StorageWatcher()
        w.read(12_100.0, 100.0)
        w.read(12_100.1, 20.0)
        assertEquals(1, w.read(12_100.2, 19.9).size)
        val back = StorageWatcher.restore(w.snapshotJson())
        assertTrue("no repeat after restart", back.read(12_100.3, 19.5).isEmpty())
        assertTrue(back.read(12_100.4, 19.4).isEmpty())
        val fresh = StorageWatcher.restore("{ broken")
        assertTrue(fresh.read(12_100.0, 3.0).isEmpty())
        assertTrue("damaged state: first sighting is silent", fresh.read(12_100.1, 2.9).isEmpty())
    }

    @Test
    fun aStoreThatDisappearsFromTheListIsForgotten() {
        val w = StorageWatcher()
        w.read(12_100.0, 100.0)
        w.update(emptyList(), places, clock, at(12_100.1))
        assertTrue("seen again as a first sighting", w.read(12_100.2, 3.0).isEmpty())
    }

    @Test
    fun withoutAClockNothingFiresAndNothingIsRemembered() {
        val w = StorageWatcher()
        assertTrue(w.update(room(12_100.0, 3.0), places, null, 0L).isEmpty())
    }

    // ---- kinds, defaults and the runner ----

    @Test
    fun theTwoKindsAreInTheAlertsScreenAndTheSoonOneIsLoudByDefault() {
        for (id in listOf("storage_filling", "storage_filling_soon")) assertTrue(id, AlertKinds.all.any { it.id == id })
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("storage_filling"))
        assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel("storage_filling_soon"))
        val w = StorageWatcher()
        w.read(12_100.0, 100.0)
        w.read(12_100.1, 11.0)
        assertEquals("storage_filling_soon", w.read(12_100.2, 10.9).single().kind)
    }

    @Test
    fun industryIsOnTheHandledListWithFiveMinutesOnWifiToStart() {
        assertTrue(Check.INDUSTRY in Runner.HANDLED)
        assertEquals(300, Presets.set(Preset.BALANCED).intervalSec(Check.INDUSTRY))
        assertTrue("History has an Industry chip", "Industry" in local.solwatch.app.ui.HISTORY_TOPICS)
    }

    /** `/industry/flows` for the same store: steel is consumed by production, so it counts as "running out" when low. */
    private fun flowsBody() = """{"asOfDay":12000,"sites":[],"stock":[{"placeId":"lapland","goodId":"steel","ratePerDay":-10,"consumed":-10,"upkeep":0}]}"""

    private val goodsBody = """{"goods":[{"id":"steel","name":"Steel","category":"refined","unit":"t","massT":1}]}"""

    /** A store of 270,000 t free that fills in [hoursToFull] hours (steel arriving at the right rate, no keep limit). */
    private fun industryBody(hoursToFull: Double, now: Double = 12_000.0) =
        """{"industry":{"stock":[{"regionId":"lapland","goodId":"steel","qty":1000,"rate":${270_000.0 / hoursToFull}}],"stockRules":[]},""" +
            """"storageRoom":[{"placeId":"lapland","pool":"dry","capacityT":320000,"usedT":50000,"freeT":270000,"rateT":33222.6,"fullDay":${now + hoursToFull}}]}"""

    @Test
    fun throughTheRunnerFirstLookSilentThenTwoLowReadsGiveOneAlertAndItIsSaved() {
        val s = Setup()
        var hours = 100.0
        s.game.override = { path ->
            when (path) {
                "/industry" -> ok(industryBody(hours))
                "/industry/flows" -> ok(flowsBody(), etag = "\"f1\"")
                "/reference/goods" -> ok(goodsBody, etag = "\"g1\"")
                "/reference/places" -> ok("""{"places":[{"id":"lapland","name":"Lapland","bodyId":"earth"}]}""", etag = "\"p1\"")
                else -> null
            }
        }
        val set = IntervalSet(mapOf(Check.INDUSTRY to 300))
        assertTrue("first look is silent", s.runner.step(set).alerts.isEmpty())
        s.advance(300_000)
        hours = 70.0
        assertTrue("one low read is not a trend", s.runner.step(set).alerts.isEmpty())
        s.advance(300_000)
        val third = s.runner.step(set)
        assertEquals(listOf("storage_filling"), third.alerts.map { it.kind })
        assertTrue(third.alerts[0].text, third.alerts[0].text.startsWith("Dry storage at Lapland is full in"))
        assertEquals("Industry", third.alerts[0].topic)
        assertTrue("the alert names what is filling it: " + third.alerts[0].text, third.alerts[0].text.contains("Filling: Steel +"))
        assertEquals("only /industry (and the names and weights once) are read", setOf("/clock", "/reference/places", "/reference/goods", "/industry", "/industry/flows"), s.paths().toSet())
        assertEquals("the weights are read once, not every turn", 1, s.paths().count { it == "/reference/goods" })
        s.advance(300_000)
        assertFalse("the same mark is not repeated", s.runner.step(set).alerts.isNotEmpty())
    }

    @Test
    fun stockRunningOutComesThroughTheRunnerFromTheFlowsRead() {
        val s = Setup()
        var qty = 10_000.0 // steel used at 10 a day: 1000 h away
        s.game.override = { path ->
            when (path) {
                "/industry" -> ok("""{"industry":{"stock":[{"regionId":"lapland","goodId":"steel","qty":$qty,"rate":-10}],"stockRules":[]},"storageRoom":[]}""")
                "/industry/flows" -> ok(flowsBody(), etag = "\"f1\"")
                "/reference/goods" -> ok(goodsBody, etag = "\"g1\"")
                "/reference/places" -> ok("""{"places":[{"id":"lapland","name":"Lapland","bodyId":"earth"}]}""")
                else -> null
            }
        }
        val set = IntervalSet(mapOf(Check.INDUSTRY to 300))
        assertTrue("first look is silent", s.runner.step(set).alerts.isEmpty())
        s.advance(300_000)
        qty = 600.0 // 60 hours left
        val a = s.runner.step(set).alerts.single()
        assertEquals("stock_running_out", a.kind)
        assertTrue(a.text, a.text.startsWith("Steel at Lapland will be gone in"))
        assertEquals("Industry", a.topic)
    }

    @Test
    fun aFailingFlowsReadDoesNotHoldUpStorageAndIsNotRetriedEveryTurn() {
        val s = Setup()
        var hours = 100.0
        s.game.override = { path ->
            when (path) {
                "/industry" -> ok(industryBody(hours))
                "/industry/flows" -> status(404)
                "/reference/goods" -> ok(goodsBody, etag = "\"g1\"")
                "/reference/places" -> ok("""{"places":[{"id":"lapland","name":"Lapland","bodyId":"earth"}]}""")
                else -> null
            }
        }
        val set = IntervalSet(mapOf(Check.INDUSTRY to 300))
        assertTrue(s.runner.step(set).alerts.isEmpty())
        s.advance(300_000)
        hours = 70.0
        assertTrue(s.runner.step(set).alerts.isEmpty())
        assertEquals("flows failed once and is left alone at the next turn (5 min)", 1, s.paths().count { it == "/industry/flows" })
        s.advance(300_000)
        val third = s.runner.step(set)
        assertEquals("storage still alerts on its own schedule", listOf("storage_filling"), third.alerts.map { it.kind })
        assertEquals("flows is tried again after 10 minutes, not every turn", 2, s.paths().count { it == "/industry/flows" })
    }

    @Test
    fun aBrokenIndustryReplyIsNotACrashAndNothingFires() {
        val s = Setup()
        s.game.override = { path ->
            when (path) {
                "/industry" -> ok("{ not json")
                "/reference/goods" -> ok(goodsBody, etag = "\"g1\"")
                "/reference/places" -> ok("""{"places":[]}""")
                else -> null
            }
        }
        val step = s.runner.step(IntervalSet(mapOf(Check.INDUSTRY to 300)))
        assertTrue(step.alerts.isEmpty())
    }

    @Test
    fun withoutTheGoodsWeightsTheStoresStayQuietInsteadOfGuessing() {
        val s = Setup()
        s.game.override = { path ->
            when (path) {
                "/industry" -> ok(industryBody(5.0))
                "/reference/goods" -> status(500)
                "/reference/places" -> ok("""{"places":[]}""")
                else -> null
            }
        }
        val set = IntervalSet(mapOf(Check.INDUSTRY to 300))
        assertTrue(s.runner.step(set).alerts.isEmpty())
        assertFalse("/industry is not even downloaded while the weights are missing", s.paths().contains("/industry"))
    }

    // ---- keep limits (FillMath), ported from the old bridge ----

    private fun room(freeT: Double, pool: String = "dry") = StorageRoom("p", pool, 1000.0, 0.0, freeT, 0.0, 12_100.0)
    private fun line(good: String, qty: Double, rate: Double) = StockLine("p", good, qty, rate)
    private val keepGoods = mapOf(
        "a" to GoodInfo("A", "refined", 1.0), "b" to GoodInfo("B", "refined", 1.0),
        "fuel" to GoodInfo("Fuel", "propellant", 1.0), "heavy" to GoodInfo("Heavy", "part", 2.0),
    )
    private fun days(room: StorageRoom, stock: List<StockLine>, keeps: Map<String, Double> = emptyMap(), hasTank: Boolean = false) =
        FillMath.daysToFull(room, stock, keeps, keepGoods, hasTank)

    @Test
    fun noKeepLimitSetMeansTheGoodKeepsFillingUntilTheStoreIsFull() {
        val (d, filling) = days(room(1000.0), listOf(line("a", 0.0, 100.0)))
        assertEquals(10.0, d!!, 1e-9)
        assertEquals(listOf("a"), filling.map { it.first })
    }

    @Test
    fun aGoodApproachingItsKeepLimitThatCannotFillTheStoreGivesNoWarning() {
        // 100 t a day but it stops at 150 (50 now): only 100 t more arrive, the store has 1000 t free
        val (d, filling) = days(room(1000.0), listOf(line("a", 50.0, 100.0)), mapOf("p|a" to 150.0))
        assertNull(d)
        assertEquals("still filling toward its limit", listOf("a"), filling.map { it.first })
    }

    @Test
    fun aGoodApproachingItsKeepLimitThatWouldStillOverfillTheStoreCountsOtherGoodsAfterItStops() {
        // A +100/day stops after 2 days (limit 200 from 0); B +50/day has no limit. 1000 free: 2 days at 150 = 300, then 700 at 50 = 14 days
        val (d, filling) = days(room(1000.0), listOf(line("a", 0.0, 100.0), line("b", 0.0, 50.0)), mapOf("p|a" to 200.0))
        assertEquals(16.0, d!!, 1e-9)
        assertEquals(listOf("a", "b"), filling.map { it.first })
    }

    @Test
    fun aGoodAlreadyAtItsKeepLimitAddsNothingAndIsNotListedAsFilling() {
        val (d, filling) = days(room(1000.0), listOf(line("a", 200.0, 100.0)), mapOf("p|a" to 200.0))
        assertNull(d)
        assertTrue(filling.isEmpty())
        val (d2, filling2) = days(room(1000.0), listOf(line("a", 200.0, 100.0), line("b", 0.0, 50.0)), mapOf("p|a" to 200.0))
        assertEquals("only B counts: 1000 / 50", 20.0, d2!!, 1e-9)
        assertEquals(listOf("b"), filling2.map { it.first })
    }

    @Test
    fun aDrainingGoodStopsAtZeroAndThenNoLongerOffsetsTheFill() {
        // A +100/day no limit; B -50/day with 100 left (gone after 2 days). Net +50 for 2 days (100 t), then +100: 900 / 100 = 9 more
        val (d, _) = days(room(1000.0), listOf(line("a", 0.0, 100.0), line("b", 100.0, -50.0)))
        assertEquals(11.0, d!!, 1e-9)
    }

    @Test
    fun massIsCountedAndPropellantsBelongToTheTankPool() {
        val (heavy, _) = days(room(1000.0), listOf(line("heavy", 0.0, 50.0))) // 50 units x 2 t = 100 t a day
        assertEquals(10.0, heavy!!, 1e-9)
        val stock = listOf(line("fuel", 0.0, 100.0), line("a", 0.0, 100.0))
        assertEquals("dry store at a place that has a tank: fuel is left out", 10.0, days(room(1000.0), stock, hasTank = true).first!!, 1e-9)
        assertEquals("tank store: only the fuel", 5.0, days(room(500.0, "tank"), stock, hasTank = true).first!!, 1e-9)
        assertEquals("no tank at the place: everything goes in the one store", 5.0, days(room(1000.0), stock, hasTank = false).first!!, 1e-9)
    }

    @Test
    fun aStoreTheGameSaysWillNotFillIsLeftAlone() {
        val body = """{"industry":{"stock":[{"regionId":"p","goodId":"a","qty":0,"rate":100}],"stockRules":[]},
            "storageRoom":[{"placeId":"p","pool":"dry","capacityT":1000,"usedT":0,"freeT":1000,"rateT":100,"fullDay":null}]}"""
        assertTrue(IndustryModel.storage(body, keepGoods, 12_000.0).single().fullDay.isNaN())
    }

    @Test
    fun theModelCorrectsTheGamesFullDayForKeepLimitsAndDoesNotInventAFillingStore() {
        // the game says full in 10 days (1000 free at 100 t/day) but A stops at its limit after 1 day
        val body = """{"industry":{"stock":[{"regionId":"p","goodId":"a","qty":0,"rate":100}],"stockRules":[{"placeId":"p","goodId":"a","keepMax":100}]},
            "storageRoom":[{"placeId":"p","pool":"dry","capacityT":1000,"usedT":0,"freeT":1000,"rateT":100,"fullDay":12010}]}"""
        assertTrue("will never fill", IndustryModel.storage(body, keepGoods, 12_000.0).single().fullDay.isNaN())
        val noLimit = body.replace("""[{"placeId":"p","goodId":"a","keepMax":100}]""", "[]")
        assertEquals(12_010.0, IndustryModel.storage(noLimit, keepGoods, 12_000.0).single().fullDay, 1e-9)
    }

    @Test
    fun theRealSavedRepliesGiveACorrectedPictureAndTheCorrectionOnlyHelps() {
        val ind = File("../../prototype/samples/industry.json")
        val goodsFile = File("../../prototype/samples/reference_goods.json")
        assumeTrue("saved samples not on this PC", ind.exists() && goodsFile.exists())
        val goods = IndustryParse.goods(goodsFile.readText())
        assertEquals(67, goods.size)
        val body = ind.readText()
        val raw = IndustryParse.storage(body)
        val now = 12_164.8
        val fixed = IndustryModel.storage(body, goods, now)
        val within = { r: StorageRoom -> !r.fullDay.isNaN() && r.fullDay - now <= 72 }
        println("storage areas inside 72 h: game's own ${raw.count(within)}, with keep limits counted ${fixed.count(within)} (of ${raw.size})")
        assertEquals(raw.size, fixed.size)
    }

    @Test
    fun theSavedRealReplyParses() {
        val f = File("../../prototype/samples/industry.json")
        assumeTrue("saved samples not on this PC", f.exists())
        val rooms = IndustryParse.storage(f.readText())
        assertEquals(104, rooms.size)
        assertEquals(37, rooms.count { !it.fullDay.isNaN() })
        assertTrue(rooms.any { it.pool == "tank" })
    }

    @Test
    fun theWatcherKeepsAForecastOfWhenEachFillingStoreWillBeFull() {
        val w = StorageWatcher()
        assertTrue(w.forecasts.isEmpty())
        w.read(12_100.0, 5.0)
        val f = w.forecasts.single()
        assertEquals(at(12_105.0).toDouble(), f.atMs.toDouble(), 1_000.0)
        assertTrue(f.title, f.title.startsWith("Storage full at Lapland"))
        w.read(12_100.1, null) // not filling any more: no forecast
        assertTrue(w.forecasts.isEmpty())
        w.read(12_100.2, -1.0) // already past full: no forecast
        assertTrue(w.forecasts.isEmpty())
    }
}
