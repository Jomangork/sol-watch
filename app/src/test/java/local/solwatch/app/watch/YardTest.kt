package local.solwatch.app.watch

import local.solwatch.app.data.ok
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class YardTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val hour = 3_600_000L
    private fun at(day: Double) = clock.realMsFor(day)
    private val units = mapOf("fast_auxiliary" to "Fast auxiliary", "corvette" to "Corvette", "repair_ship" to "Repair ship")
    private val places = mapOf("LEO" to "Low Earth orbit")

    private fun refit(id: Int, unit: String, ships: String, ready: Double) =
        """{"id":$id,"placeId":"LEO","unitId":"$unit","count":${ships.split(",").size},"ships":[${ships.split(",").joinToString(",") { "\"$it\"" }}],"readyDay":$ready,"loadout":{"drive":"combat","mods":[]},"template":"T"}"""

    private fun build(id: Int, unit: String, count: Int, start: Double, ready: Double) =
        """{"id":$id,"placeId":"LEO","unitId":"$unit","count":$count,"startDay":$start,"readyDay":$ready,"loadout":{"drive":"combat","mods":[]},"template":"Drone Corvette"}"""

    private fun fleets(refits: List<String> = emptyList(), builds: List<String> = emptyList(), navyBuilds: List<String> = emptyList()) =
        """{"fleets":[],"unitBuilds":[${builds.joinToString(",")}],"unitRefits":[${refits.joinToString(",")}],"navy":{"companyId":93,"unitBuilds":[${navyBuilds.joinToString(",")}],"refits":[]}}"""

    private fun items(body: String) = YardParse.parse(body)
    private fun YardWatcher.upd(body: String, nowMs: Long) = update(items(body), units, places, clock, nowMs)

    @Test
    fun parseReadsOurRefitsAndBuildsAndIgnoresTheNavysBuilds() {
        val list = items(fleets(listOf(refit(220, "fast_auxiliary", "Sunbird-3", 12_006.0)), listOf(build(228, "corvette", 1, 12_000.0, 12_008.0)), listOf(build(215, "battleship", 1, 11_990.0, 12_050.0))))
        assertEquals(listOf("refit:220", "build:228"), list.map { it.key })
        assertEquals(listOf("Sunbird-3"), list[0].ships)
        assertEquals(12_008.0, list[1].readyDay, 0.0)
        assertEquals("Drone Corvette", list[1].template)
        assertTrue(items("""{"unitRefits":[{"id":null},{"readyDay":3},null]}""").isEmpty())
    }

    @Test
    fun theFirstLookRecordsAndSaysNothingThenANewItemIsAnnouncedAsStartedWithItsReadyTime() {
        val w = YardWatcher()
        assertTrue(w.upd(fleets(listOf(refit(220, "fast_auxiliary", "Sunbird-3", 12_006.0))), at(12_000.5)).isEmpty())
        val a = w.upd(fleets(listOf(refit(220, "fast_auxiliary", "Sunbird-3", 12_006.0)), builds = listOf(build(228, "corvette", 1, 12_001.0, 12_009.0))), at(12_001.0))
        assertEquals(listOf("build_started"), a.map { it.kind })
        assertEquals("Ship build started: 1 Corvette at Low Earth orbit. Ready in about 8 hours.", a[0].text)
        assertEquals(Priority.LOW, a[0].priority)
        assertTrue(a.all { it.topic == "Fleets" && it.source == "/fleets" })
        assertTrue("never twice", w.upd(fleets(listOf(refit(220, "fast_auxiliary", "Sunbird-3", 12_006.0)), listOf(build(228, "corvette", 1, 12_001.0, 12_009.0))), at(12_002.0)).isEmpty())
    }

    @Test
    fun anItemThatLeavesAtItsReadyTimeIsFinishedAndOneThatLeavesEarlyIsCancelled() {
        val w = YardWatcher()
        val both = fleets(listOf(refit(220, "fast_auxiliary", "Sunbird-3", 12_006.0), refit(219, "repair_ship", "Mullein-2", 12_008.0)))
        w.upd(both, at(12_001.0))
        // 12006: Sunbird-3 is done and gone; Mullein-2 is removed 2 hours too early
        val a = w.upd(fleets(), at(12_006.0) + 10_000)
        val byKind = a.associateBy { it.kind }
        assertEquals(setOf("refit_finished", "refit_cancelled"), byKind.keys)
        assertEquals("Refit finished: Sunbird-3 (Fast auxiliary) at Low Earth orbit.", byKind.getValue("refit_finished").text)
        assertEquals(at(12_006.0), byKind.getValue("refit_finished").realMs)
        assertTrue(byKind.getValue("refit_cancelled").text, byKind.getValue("refit_cancelled").text.contains("Mullein-2") && byKind.getValue("refit_cancelled").text.contains("cancelled or removed"))
        assertTrue(w.upd(fleets(), at(12_007.0)).isEmpty())
    }

    @Test
    fun aBuildFinishedAlertNamesTheCountAndPlaceAndTheWordsHandleSeveralShips() {
        val w = YardWatcher()
        w.upd(fleets(listOf(refit(1, "fast_auxiliary", "A,B", 12_003.0)), listOf(build(2, "mystery_ship", 3, 12_000.0, 12_003.0))), at(12_001.0))
        val a = w.upd(fleets(), at(12_003.0) + 6_000).associateBy { it.kind }
        assertEquals("Ship build finished: 3 Mystery ship at Low Earth orbit.", a.getValue("build_finished").text)
        assertEquals("Refit finished: A, B (Fast auxiliary) at Low Earth orbit.", a.getValue("refit_finished").text)
    }

    @Test
    fun theStateSurvivesARestartSoAFinishWhileTheAppWasOffIsStillAnnouncedOnce() {
        val w = YardWatcher()
        w.upd(fleets(listOf(refit(220, "fast_auxiliary", "Sunbird-3", 12_006.0))), at(12_001.0))
        val back = YardWatcher.restore(w.snapshotJson())
        val a = back.upd(fleets(), at(12_010.0))
        assertEquals(listOf("refit_finished"), a.map { it.kind })
        assertTrue(YardWatcher.restore(back.snapshotJson()).upd(fleets(), at(12_011.0)).isEmpty())
        assertTrue("a damaged state starts quiet", YardWatcher.restore("{ broken").upd(fleets(listOf(refit(1, "corvette", "X", 12_005.0))), at(12_001.0)).isEmpty())
    }

    @Test
    fun theNextDueTimeIsJustAfterTheEarliestReadyTimeAndALateItemIsRetriedAFewTimes() {
        val w = YardWatcher()
        w.upd(fleets(listOf(refit(1, "corvette", "X", 12_006.0), refit(2, "corvette", "Y", 12_004.0))), at(12_001.0))
        assertEquals(at(12_004.0) + 5_000, w.nextDueMs(at(12_001.0), clock))
        var now = at(12_004.0) + 6_000
        w.upd(fleets(listOf(refit(1, "corvette", "X", 12_006.0), refit(2, "corvette", "Y", 12_004.0))), now)
        assertEquals("the early one is late: look again in a minute", now + 60_000, w.nextDueMs(now, clock))
        repeat(7) { now += 60_000; w.upd(fleets(listOf(refit(1, "corvette", "X", 12_006.0), refit(2, "corvette", "Y", 12_004.0))), now) }
        assertEquals("given up on the late one; the other is still ahead", at(12_006.0) + 5_000, w.nextDueMs(now, clock))
        assertNull(YardWatcher().nextDueMs(at(12_001.0), clock))
    }

    @Test
    fun yardItemsBecomeCalendarEntriesThatStayUntilDismissed() {
        val w = YardWatcher()
        w.upd(fleets(listOf(refit(220, "fast_auxiliary", "Sunbird-3", 12_006.0)), listOf(build(228, "corvette", 1, 12_000.0, 12_008.0))), at(12_001.0))
        val entries = Calendar.build(clock, at(12_001.0), null, null, TechNames(), w.items(), units, places).filter { it.kind == "ours" }
        assertEquals(listOf("Refit done: Sunbird-3 (Fast auxiliary)", "Ship build done: 1 Corvette"), entries.map { it.title })
        assertEquals(listOf("at Low Earth orbit", "at Low Earth orbit"), entries.map { it.sub })
        assertEquals(listOf("shiprefit:220", "shipbuild:228"), entries.map { it.id })
        val book = CalendarBook()
        val all = CalendarSource.values().toSet()
        book.merge(entries, at(12_001.0), all)
        book.merge(emptyList(), at(12_010.0), all) // both finished and gone from the game's list
        assertEquals("they stay, waiting to be dismissed", 2, book.visible().size)
        assertEquals(CalendarSource.FLEETS, CalendarBook.sourceOf(entries[0]))
        // a refit the game drops early (cancelled) is removed, but only if the fleets read happened
        val b2 = CalendarBook()
        b2.merge(entries, at(12_001.0), all)
        b2.merge(emptyList(), at(12_002.0), setOf(CalendarSource.COMPANY))
        assertEquals("fleets not read this time: kept", 2, b2.visible().size)
        b2.merge(emptyList(), at(12_002.5), all)
        assertEquals("fleets read and the items are gone before their time: removed", 0, b2.visible().size)
    }

    @Test
    fun theKindsAreInTheAlertsScreenWithTheRightDefaults() {
        for (id in listOf("refit_finished", "build_finished", "refit_cancelled", "build_cancelled", "refit_started", "build_started")) {
            assertTrue(id, AlertKinds.all.any { it.id == id })
        }
        assertEquals(NotifyLevel.NONE, AlertKinds.defaultLevel("refit_started")) // LOW priority: history only today
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("refit_finished"))
    }

    @Test
    fun theRealSavedReplyParses() {
        val f = File("../../prototype/samples/fleets.json")
        assumeTrue("saved sample not on this PC", f.exists())
        val list = YardParse.parse(f.readText())
        assertTrue(list.all { it.kind in setOf("refit", "build") && it.readyDay.isFinite() && it.unitId.isNotEmpty() })
        println("real yard items: ${list.map { "${it.kind} ${it.unitId} ${it.ships}" }}")
        assertTrue("baseline is silent", YardWatcher().update(list, units, places, clock, clock.realMsFor(12_176.0)).isEmpty())
    }

    // ---- through the runner: the ready-time timer ----

    @Test
    fun theTimerReadsJustAfterTheReadyTimeEvenWhenTheNormalFleetsReadIsOnceADay() {
        val s = Setup()
        var body = fleets(listOf(refit(220, "fast_auxiliary", "Sunbird-3", 12_002.0)))
        s.game.override = { path ->
            when (path) {
                "/me" -> ok("""{"id":22}""")
                "/fleets" -> ok(body)
                else -> null
            }
        }
        val daily = IntervalSet(mapOf(Check.FLEETS to 86_400))
        val first = s.runner.step(daily)
        assertTrue(first.alerts.isEmpty())
        val fleetsReads = { s.paths().count { it == "/fleets" } }
        val before = fleetsReads()
        assertEquals("wakes 2 h + 5 s after the start", s.rig.time.now + 2 * hour + 5_000, first.nextWakeMs)

        s.advance(hour)
        s.runner.step(daily)
        assertEquals("nothing is read an hour in", before, fleetsReads())

        body = fleets() // the refit is done and gone from the list
        s.advance(hour + 5_000)
        val at = s.runner.step(daily)
        assertEquals("one read at the ready time", before + 1, fleetsReads())
        assertEquals(listOf("refit_finished"), at.alerts.map { it.kind })
        assertTrue(at.alerts[0].text.contains("Sunbird-3"))
        assertFalse(s.runner.yard.items().isNotEmpty())
        assertTrue("nothing left: the next wake is the daily read", at.nextWakeMs!! >= s.rig.time.now + 86_000_000L)
    }
}
