package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** d26: the seed ship watcher. The move shape is the one the API chat read live on 2026-12-17; the "lost" signals are guesses (NOT RUN in the game). */
class SeedShipTest {
    // game day 12840 at ms 0, 1 game day = 1 real hour
    private val clock = GameClock(0L, 12840.0, 24.0)
    private fun ms(day: Double) = clock.realMsFor(day)
    private val depart = 12846.886
    private val arrive = depart + 16.0
    private fun move(seeds: Int = 1, escorts: Int = 15, id: String = "3972") = SeedMove(id, "LEO", depart, arrive, seeds, escorts)

    private val body = """{"fleetMoves":[
        {"id":3972,"companyId":22,"fromId":"LEO","toId":"pt:sun:0.967","departDay":12846.885967,"arriveDay":12862.885967,"units":{"seed_ship":1,"cruiser":9,"escort":2,"corvette":2,"repair_ship":1}},
        {"id":5,"companyId":99,"fromId":"LEO","toId":"x","departDay":1,"arriveDay":2,"units":{"seed_ship":1}},
        {"id":6,"companyId":22,"fromId":"LEO","toId":"x","departDay":1,"arriveDay":2,"units":{"cruiser":3}}]}"""

    @Test fun onlyOurSeedShipMovesAreParsed() {
        val m = SeedParse.moves(body, 22L) { it }!!
        assertEquals(1, m.size)
        assertEquals("3972", m[0].id); assertEquals(1, m[0].seedShips); assertEquals(14, m[0].escorts)
        assertEquals(16.0, m[0].arriveDay - m[0].departDay, 0.001)
        assertTrue(SeedParse.moves(body, null) { it }!!.isEmpty())
    }

    @Test fun theFirstLookIsSilentAndAMoveAlreadyUnderwayGetsNoLostAlert() {
        val w = SeedShipWatcher()
        assertTrue(w.update(listOf(move()), clock, ms(depart + 1)).isEmpty())
    }

    @Test fun anEscortDropDuringTheClimbOutIsUrgentOnce() {
        val w = SeedShipWatcher()
        w.update(listOf(move()), clock, ms(depart + 1))
        val a = w.update(listOf(move(escorts = 12)), clock, ms(depart + 2))
        assertEquals(1, a.size); assertEquals("seed_lost", a[0].kind); assertEquals(Priority.URGENT, a[0].priority)
        assertTrue(w.update(listOf(move(escorts = 12)), clock, ms(depart + 3)).isEmpty())
    }

    @Test fun theSeedShipDroppingOutOfTheMoveIsUrgent() {
        val w = SeedShipWatcher()
        w.update(listOf(move()), clock, ms(depart + 1))
        val a = w.update(listOf(move(seeds = 0)), clock, ms(depart + 2))
        assertEquals("seed_lost", a.single().kind)
    }

    @Test fun theMoveVanishingEarlyIsUrgentButAtTheEndOfTheClimbOutIsNot() {
        val w = SeedShipWatcher()
        w.update(listOf(move()), clock, ms(depart + 1))
        // d55: one read without the move is not enough; the second one in a row is
        assertTrue(w.update(emptyList(), clock, ms(depart + 5)).isEmpty())
        val a = w.update(emptyList(), clock, ms(depart + 5.1))
        assertEquals("seed_lost", a.single().kind)
        assertEquals(Priority.URGENT, a.single().priority)

        val w2 = SeedShipWatcher()
        w2.update(listOf(move()), clock, ms(depart + 1))
        val b = w2.update(emptyList(), clock, ms(arrive + 0.02))
        assertEquals(listOf("seed_climb_end"), b.map { it.kind })
    }

    @Test fun oneOddReadWithoutTheMoveRaisesNoAlarmAndAReturnClearsIt() {
        val w = SeedShipWatcher()
        w.update(listOf(move()), clock, ms(depart + 1))
        assertTrue(w.update(emptyList(), clock, ms(depart + 2)).isEmpty())
        assertTrue(w.update(listOf(move()), clock, ms(depart + 3)).isEmpty())
        assertTrue(w.update(emptyList(), clock, ms(depart + 4)).isEmpty())
        assertNull(SeedParse.moves("{\"other\":1}", 7L) { it }) // d56: no fleetMoves list = no information
    }

    @Test fun aReplyWithNoMovesListGivesNoInformationAndNoAlarm() {
        // Runner skips the look when SeedParse returns null: the watcher is never called, so a vanished list cannot read as "ship gone"
        assertNull(SeedParse.moves("{}", 22L) { it })
        assertTrue(SeedParse.moves("""{"fleetMoves":[]}""", 22L) { it }!!.isEmpty())
    }

    @Test fun climbEndAndOutOfReachComeOnTimeEvenWhenTheMoveIsNoLongerListed() {
        val w = SeedShipWatcher()
        w.update(listOf(move()), clock, ms(depart + 1))
        assertEquals(listOf("seed_climb_end"), w.update(listOf(move()), clock, ms(arrive + 0.1)).map { it.kind })
        assertTrue(w.update(emptyList(), clock, ms(arrive + 1)).isEmpty())
        assertTrue(w.update(emptyList(), clock, ms(depart + 100)).isEmpty())
        val lock = w.update(emptyList(), clock, ms(depart + SeedShipWatcher.LOCK_DAYS + 0.1))
        assertEquals(listOf("seed_out_of_reach"), lock.map { it.kind })
        assertTrue(w.update(emptyList(), clock, ms(depart + 200)).isEmpty())
    }

    @Test fun timesThatAreAlreadyPastWhenFirstSeenAreNotAnnounced() {
        val w = SeedShipWatcher()
        assertTrue(w.update(listOf(move()), clock, ms(arrive + 5)).isEmpty())
    }

    @Test fun nextDueIsTheEndOfTheClimbOutThenTheLock() {
        val w = SeedShipWatcher()
        assertNull(w.nextDueMs(clock, 0L))
        w.update(listOf(move()), clock, ms(depart + 1))
        assertEquals(ms(arrive) + 15_000L, w.nextDueMs(clock, ms(depart + 1)))
        assertEquals(ms(depart + SeedShipWatcher.LOCK_DAYS) + 15_000L, w.nextDueMs(clock, ms(arrive + 1)))
    }

    @Test fun savedStateSurvivesARestart() {
        val w = SeedShipWatcher()
        w.update(listOf(move()), clock, ms(depart + 1))
        val r = SeedShipWatcher.restore(w.snapshotJson())
        assertEquals(listOf("seed_climb_end"), r.update(emptyList(), clock, ms(arrive + 0.2)).map { it.kind })
    }

    @Test fun theThreeKindsAreRegistered() {
        assertEquals(NotifyLevel.LOUD, AlertKinds.info("seed_lost")?.fixed)
        assertEquals(NotifyLevel.NONE, AlertKinds.info("seed_climb_end")?.fixed)
        assertEquals(NotifyLevel.NONE, AlertKinds.info("seed_out_of_reach")?.fixed)
    }

    /**
     * d26 follow-up: what the real API did (saved `/fleets` samples, company 22 only, trimmed to the moves). At 17 Dec 17:06 UTC move 3972 carries the
     * seed ship; at 18 Dec 00:06 it is still there; by 18 Dec 15:50 it is gone and a new move 4010 (the escort, no seed ship) heads back to LEO.
     */
    @Test fun theRealClimbOutGivesOneClimbEndAlertAndNoLostAlert() {
        val real = GameClock(java.time.Instant.parse("2026-12-11T10:02:50Z").toEpochMilli(), 12696.0, 24.0)
        fun at(iso: String) = java.time.Instant.parse(iso).toEpochMilli()
        val units = """"units":{"assault_carrier":1,"escort":2,"repair_ship":1,"cruiser":9,"corvette":2,"fast_auxiliary":1"""
        val m3972 = """{"id":3972,"companyId":22,"fromId":"LEO","toId":"pt:sun:0.967:158.86:0.065",$units,"seed_ship":1},"departDay":12846.885967777778,"arriveDay":12862.885967777778}"""
        val m4010 = """{"id":4010,"companyId":22,"fromId":"pt:sun:0.967:158.86:0.065","toId":"LEO",$units},"departDay":12862.9,"arriveDay":12878.9}"""
        fun moves(vararg ms: String) = SeedParse.moves("""{"fleetMoves":[${ms.joinToString(",")}]}""", 22L) { it }!!
        val w = SeedShipWatcher()
        assertTrue(w.update(moves(m3972), real, at("2026-12-17T17:06:08Z")).isEmpty())
        assertTrue(w.update(moves(m3972), real, at("2026-12-18T00:06:03Z")).isEmpty())
        val end = w.update(moves(m4010), real, at("2026-12-18T15:50:17Z"))
        assertEquals(listOf("seed_climb_end"), end.map { it.kind })
        assertTrue(w.update(moves(m4010), real, at("2026-12-18T16:50:00Z")).isEmpty())
        assertEquals(1, moves(m3972, m4010).size) // the escort-only move is not a seed ship move
    }
}
