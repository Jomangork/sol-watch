package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarRunnerTest {
    // the test game's clock: day 12000 = the start; landing rules (day 12590) are 590 hours (real) after the start
    private val hour = 3_600_000L
    private val set = IntervalSet(
        Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY || it == Check.CALENDAR },
    )

    @Test
    fun theFirstStepBuildsTheCalendarFromTheClockAndSendsNothing() {
        val s = Setup()
        val step = s.runner.step(set)
        assertTrue(step.alerts.isEmpty())
        assertTrue("landing date is in the calendar", s.runner.calendar.any { it.id == "landing_rules" })
        assertTrue("research done is in the calendar", s.runner.calendar.any { it.id == "research:a" })
    }

    @Test
    fun theCountdownWarnsAtSeventyTwoHoursOnceAndThroughARestart() {
        val st = MemoryStore()
        val s = Setup(store = st)
        s.runner.step(set) // 590 h away: silent first sighting
        s.advance(518 * hour) // 72 h left
        val kinds = { step: Runner.Step -> step.alerts.filter { it.kind == "calendar_countdown" } }
        val first = kinds(s.runner.step(set))
        assertEquals(1, first.size)
        assertTrue(first[0].text, first[0].text.contains("3 days"))
        s.advance(60_000)
        assertTrue("never twice", kinds(s.runner.step(set)).isEmpty())

        val back = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, st)
        s.advance(60_000)
        assertTrue("a restart does not repeat it", kinds(back.step(set)).isEmpty())
        s.advance(49 * hour) // about 23 h left: the next mark is 24 h since d32 (was 48 h)
        assertEquals("the next mark still comes", 1, kinds(back.step(set)).size)
    }

    @Test
    fun theWakeUpTimeIncludesTheNextCountdownMark() {
        val s = Setup()
        s.runner.step(set)
        s.advance(518 * hour + 59 * 60_000L + 30_000L) // 30 s before the 72 h mark... game-day is 589.9; mark in 30 s
        val step = s.runner.step(set)
        val wake = step.nextWakeMs!!
        assertTrue("wakes soon, not at the next hourly read: ${wake - s.rig.time.now}", wake - s.rig.time.now <= 60_000)
    }

    @Test
    fun withTheCalendarOffNothingIsBuiltAndNoClockReadIsMadeForIt() {
        val s = Setup()
        val off = IntervalSet(set.seconds - Check.CALENDAR - Check.RESEARCH - Check.COMPANY)
        s.runner.step(off)
        assertTrue(s.paths().isEmpty())
        assertTrue(s.runner.calendar.isEmpty())
        // research/company only: the clock is read for research, but the calendar stays unbuilt
        val s2 = Setup()
        s2.runner.step(IntervalSet(set.seconds - Check.CALENDAR))
        assertTrue(s2.runner.calendar.isEmpty())
    }

    @Test
    fun theCalendarCheckReadsOnlyTheTinyClock() {
        val s = Setup()
        val only = IntervalSet(mapOf(Check.CALENDAR to 3600))
        val step = s.runner.step(only)
        assertEquals(listOf("/clock"), s.paths())
        assertEquals(1, step.reads)
        assertFalse(s.runner.calendar.isEmpty())
        s.advance(1_000)
        assertEquals("not again before its interval", 0, s.runner.step(only).reads)
    }
}
