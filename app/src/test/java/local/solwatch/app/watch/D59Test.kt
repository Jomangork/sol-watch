package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** d37 item 1: faction standing "left today". */
class D59Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)

    @Test fun capsAreTheKnownOnes() {
        assertEquals(5.545177444479562, StandingPace.cap("wsa"), 0.0) // d48: the exact caps (API chat, 10 Dec)
        assertEquals(3.9233170120469048, StandingPace.cap("ueg"), 0.0)
    }

    @Test fun leftIsCapMinusUsedAndAMissingFactionHasUsedNothing() {
        val used = mapOf("wsa" to 4.25, "ueg" to 3.92)
        assertEquals(StandingPace.FACTION_CAP - 4.25, StandingPace.left("wsa", used)!!, 1e-9)
        assertEquals(StandingPace.FACTION_CAP, StandingPace.left("zvezda", used)!!, 1e-9)
        assertEquals(StandingPace.FACTION_CAP, StandingPace.left("wsa", emptyMap())!!, 1e-9)
        assertTrue(StandingPace.isMaxed(StandingPace.left("ueg", used)))
    }

    @Test fun useAboveTheCapHidesTheLine() {
        assertNull(StandingPace.left("wsa", mapOf("wsa" to 6.2)))
        assertNull(StandingPace.left("ueg", mapOf("ueg" to 5.0))) // UEG has the lower cap
        assertNull(StandingPace.left("wsa", null)) // not read
        assertEquals("WSA +64", StandingPace.line("WSA", 64.2, null))
    }

    @Test fun parseTellsEmptyFromMissing() {
        assertEquals(emptyMap<String, Double>(), StandingPace.parse("""{"standingPaceToday":{}}"""))
        assertNull(StandingPace.parse("""{"standing":{}}"""))
        assertEquals(1.5, StandingPace.parse("""{"standingPaceToday":{"wsa":1.5}}""")!!["wsa"]!!, 0.0)
    }

    @Test fun resetIsTheNextMultipleOf24GameDays() {
        // game day 12,000 is a multiple of 24 (500 x 24); from 12,010 the next boundary is 12,024
        val now = clock.realMsFor(12_010.0)
        assertEquals(clock.realMsFor(12_024.0), StandingPace.nextResetMs(clock, now))
        assertEquals(12_024.0, StandingPace.nextResetDay(clock, now), 0.0)
        // exactly on a boundary: the next one, a full real day (24 h) later
        assertEquals(clock.realMsFor(12_000.0) + 24 * 3_600_000L, StandingPace.nextResetMs(clock, clock.realMsFor(12_000.0)))
        // a different clock gives a different time of day: nothing is hard-coded
        val other = GameClock(epochRealMs = 1_800_001_234_567L, epochGameDay = 12_005.5, timeScale = 24.0)
        val t = StandingPace.nextResetMs(other, other.epochRealMs)
        assertEquals(other.realMsFor(12_024.0), t)
        assertEquals(0.0, other.gameDayAt(t) % 24.0, 1e-3)
    }

    @Test fun savedReadIsStaleAfterTheReset() {
        val used = mapOf("wsa" to 1.0)
        assertNotNull(StandingPace.usable(used, 2_000L, 1_000L))
        assertNull(StandingPace.usable(used, 2_000L, 2_000L))
        assertNull(StandingPace.usable(used, null, 1_000L))
        assertNull(StandingPace.usable(null, 2_000L, 1_000L))
    }

    @Test fun textsReadLikeThePlan() {
        assertEquals("WSA +64 · 1.3 left today", StandingPace.line("WSA", 64.0, 1.3))
        assertEquals("WSA +64 · maxed today", StandingPace.line("WSA", 64.0, 0.0))
        assertEquals("C-7 −32 · 3.0 left today", StandingPace.line("C-7", -32.0, 3.0))
        assertEquals("Standing resets today 4:03 AM (in 5 h)", StandingPace.footer(0, "4:03 AM", "in 5 h"))
        assertEquals("WSA standing is maxed until 4:03 AM", StandingPace.maxedUntil("WSA", "4:03 AM"))
    }

    @Test fun dashKeepsTheReadAndItsResetTime() {
        val now = clock.realMsFor(12_010.0)
        val body = """{"standing":{"wsa":64.0},"projects":[],"terraform":[],"standingPaceToday":{"wsa":4.25,"ueg":3.92}}"""
        val v = Dash.parse(Dash.json(body, now, 22L, clock))!!
        assertEquals(4.25, v.paceUsed!!["wsa"]!!, 1e-9)
        assertEquals(clock.realMsFor(12_024.0), v.paceResetMs)
        val none = Dash.parse(Dash.json("""{"standing":{"wsa":64.0},"projects":[],"terraform":[]}""", now, 22L, clock))!!
        assertNull(none.paceUsed)
    }

    @Test fun calendarGetsTheDailyEntryOnlyWhenAsked() {
        val now = clock.realMsFor(12_010.0)
        val names = TechNames()
        assertTrue(Calendar.build(clock, now, null, null, names).none { it.id == "standing_reset" })
        val e = Calendar.build(clock, now, null, null, names, standingReset = true).single { it.id == "standing_reset" }
        assertEquals(12_024.0, e.day, 0.0)
        assertEquals("New contracts and standing reset", e.title)
    }
}
