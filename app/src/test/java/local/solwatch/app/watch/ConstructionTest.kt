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

class ConstructionTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private fun at(day: Double) = clock.realMsFor(day)

    private fun bill(ref: String, what: String = "a shipyard", where: String = "at Tros", ready: Double = 12_010.0, kind: String = "shipyard") =
        WorkBill(kind, ref, what, where, ready)

    @Test
    fun theFirstLookRecordsAndSaysNothing() {
        val w = ConstructionWatcher()
        assertTrue(w.update(listOf(bill("4"), bill("5")), clock, at(12_001.0)).isEmpty())
        assertTrue(w.update(listOf(bill("4"), bill("5")), clock, at(12_002.0)).isEmpty())
    }

    @Test
    fun aJobThatLeavesTheListAtItsReadyTimeIsAnnouncedOnceAsFinished() {
        val w = ConstructionWatcher()
        w.update(listOf(bill("4"), bill("5", where = "at Great Red Spot")), clock, at(12_001.0))
        val a = w.update(listOf(bill("5", where = "at Great Red Spot")), clock, at(12_010.01)).single()
        assertEquals("construction_finished", a.kind)
        assertEquals(Priority.NORMAL, a.priority)
        assertEquals("Construction finished", a.title)
        assertEquals("Finished: A shipyard at Tros.", a.text)
        assertEquals("Company", a.topic)
        assertTrue("not again", w.update(listOf(bill("5", where = "at Great Red Spot")), clock, at(12_010.02)).isEmpty())
    }

    @Test
    fun aJobGoneClearlyBeforeItsTimeWasCancelledAndIsNotAnnounced() {
        val w = ConstructionWatcher()
        w.update(listOf(bill("4")), clock, at(12_001.0))
        assertTrue(w.update(emptyList(), clock, at(12_002.0)).isEmpty())
    }

    @Test
    fun aJobGoneJustBeforeItsReadyTimeCountsAsFinishedWithinTheSlack() {
        val w = ConstructionWatcher()
        w.update(listOf(bill("4")), clock, at(12_009.0))
        assertEquals(1, w.update(emptyList(), clock, at(12_009.95)).size) // 0.05 game day (3 min) early
        val w2 = ConstructionWatcher()
        w2.update(listOf(bill("4")), clock, at(12_009.0))
        assertTrue("0.2 day early is too early", w2.update(emptyList(), clock, at(12_009.8)).isEmpty())
    }

    @Test
    fun refitsAndUnitBuildsAreLeftToTheYardWatcher() {
        val w = ConstructionWatcher()
        w.update(listOf(bill("219", "the refit of 1 repair ship to HT Repair", "at LEO station", kind = "refit"), bill("228", "1 corvette", "at LEO station", kind = "units")), clock, at(12_001.0))
        assertTrue(w.update(emptyList(), clock, at(12_010.5)).isEmpty())
        assertNull(w.nextDueMs(at(12_001.0), clock))
    }

    @Test
    fun severalFinishingInOneReadAreOneAlertWithOneLineEach() {
        val w = ConstructionWatcher()
        w.update(listOf(bill("4"), bill("5", where = "at Pallas south 18°E"), bill("6", where = "at Great Red Spot"), bill("9", "level 9 of the habitat", "at our outpost at Gilgamesh", 12_030.0, "habitat")), clock, at(12_001.0))
        val a = w.update(listOf(bill("9", "level 9 of the habitat", "at our outpost at Gilgamesh", 12_030.0, "habitat")), clock, at(12_010.02)).single()
        assertEquals("3 constructions finished", a.title)
        assertEquals(listOf("• A shipyard at Tros", "• A shipyard at Pallas south 18°E", "• A shipyard at Great Red Spot"), a.text.lines())
    }

    @Test
    fun theNextLevelOfAnUpgradeIsANewJobWithItsOwnKey() {
        val w = ConstructionWatcher()
        val l8 = bill("ganymede/b", "level 8 of the habitat", "at our outpost at Nicholson Regio", 12_005.0, "habitat")
        val l9 = bill("ganymede/b", "level 9 of the habitat", "at our outpost at Nicholson Regio", 12_020.0, "habitat")
        w.update(listOf(l8), clock, at(12_001.0))
        val first = w.update(listOf(l9), clock, at(12_005.01)).single()
        assertTrue(first.text, first.text.contains("Level 8 of the habitat"))
        val second = w.update(emptyList(), clock, at(12_020.01)).single()
        assertTrue(second.text, second.text.contains("Level 9 of the habitat"))
        assertTrue(first.key != second.key)
    }

    @Test
    fun theTimerReadsJustAfterTheReadyTimeAndRetriesALateJobAFewTimes() {
        val w = ConstructionWatcher()
        assertNull(w.nextDueMs(at(12_001.0), clock))
        w.update(listOf(bill("4", ready = 12_010.0), bill("5", ready = 12_012.0)), clock, at(12_001.0))
        assertEquals("5 s after the earliest ready time", at(12_010.0) + 5_000, w.nextDueMs(at(12_001.0), clock))
        // late: still listed after its time -> a read a minute later, up to 5 times, then it stops asking (the next job is next)
        var now = at(12_010.1)
        repeat(6) {
            w.update(listOf(bill("4", ready = 12_010.0), bill("5", ready = 12_012.0)), clock, now)
            now += 60_000
        }
        assertEquals("gave up on the late one, the other is next", at(12_012.0) + 5_000, w.nextDueMs(now, clock))
    }

    @Test
    fun savedStateSurvivesARestartAndADamagedStateStartsQuiet() {
        val w = ConstructionWatcher()
        w.update(listOf(bill("4")), clock, at(12_001.0))
        val back = ConstructionWatcher.restore(w.snapshotJson())
        assertEquals("finishes after a restart", 1, back.update(emptyList(), clock, at(12_010.01)).size)
        val fresh = ConstructionWatcher.restore("{ broken")
        assertTrue(fresh.update(emptyList(), clock, at(12_010.01)).isEmpty())
        assertTrue("a first look again", fresh.update(listOf(bill("4")), clock, at(12_010.02)).isEmpty())
    }

    @Test
    fun withoutAClockNothingFiresAndTheKindIsInTheAlertsScreenAsGentle() {
        assertTrue(ConstructionWatcher().update(listOf(bill("4")), null, 0L).isEmpty())
        assertTrue(AlertKinds.all.any { it.id == "construction_finished" })
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("construction_finished"))
        assertTrue("Company" in local.solwatch.app.ui.HISTORY_TOPICS)
    }

    // ---- through the runner ----

    private fun company(vararg bills: String) =
        """{"queues":[],"workBills":[${bills.joinToString(",")}]}"""

    private fun shipyard(ref: Int, where: String, ready: Double) =
        """{"kind":"shipyard","ref":"$ref","what":"a shipyard","where":"at $where","placeId":"x","readyDay":$ready,"upgrade":false,"refund":120,"goodsPaid":0,"queued":0}"""

    @Test
    fun throughTheRunnerTheTimerReadsAtTheReadyTimeAndTheFinishIsAnnouncedOnce() {
        val s = Setup()
        var body = company(shipyard(4, "Tros", 12_000.5), shipyard(5, "Great Red Spot", 12_000.5))
        s.game.override = { path -> if (path == "/company") ok(body) else null }
        val daily = IntervalSet(mapOf(Check.COMPANY to 86_400))
        val first = s.runner.step(daily)
        assertTrue("first look is silent", first.alerts.isEmpty())
        assertEquals("woken 30 min (0.5 game day) + 5 s after the start, though the normal read is daily", s.rig.time.now + 1_800_000 + 5_000, first.nextWakeMs)
        val reads = { s.paths().count { it == "/company" } }
        val before = reads()
        s.advance(1_805_000)
        body = company() // both done and gone from the list
        val at = s.runner.step(daily)
        assertEquals("one read at the ready time", before + 1, reads())
        val a = at.alerts.single()
        assertEquals("2 constructions finished", a.title)
        assertTrue(a.text, a.text.contains("A shipyard at Tros") && a.text.contains("A shipyard at Great Red Spot"))
        s.advance(60_000)
        assertFalse(s.runner.step(daily).alerts.isNotEmpty())
    }

    @Test
    fun theRealSavedReplyShowsTheThreeShipyardsAsConstructionButNotTheRefitsOrTheBuild() {
        val f = File("../../reference/live/company.json")
        assumeTrue("live company reply not on this PC", f.exists())
        val bills = CompanyDates.parse(f.readText()).workBills
        val w = ConstructionWatcher()
        assertTrue(w.update(bills, clock, at(12_100.0)).isEmpty())
        val tracked = bills.filter { it.kind !in setOf("refit", "units") }
        println("real workBills: ${bills.size}; construction: ${tracked.size} (${tracked.groupingBy { it.kind }.eachCount()})")
        assertTrue(tracked.any { it.kind == "shipyard" })
    }
}
