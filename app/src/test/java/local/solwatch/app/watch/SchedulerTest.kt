package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SchedulerTest {
    private val balanced = Presets.set(Preset.BALANCED)

    @Test
    fun everyCheckIsDueAtFirstFastTierFirst() {
        val due = Scheduler().due(1_000, balanced)
        assertEquals(Check.values().toSet(), due.toSet())
        assertTrue("combat and chat before the rest", due.take(3).all { it.tier == 0 })
        assertEquals(Check.INDUSTRY, due.last())
    }

    @Test
    fun aCheckComesBackAfterItsIntervalAndNotBefore() {
        val s = Scheduler()
        Check.values().forEach { s.done(it, 0) }
        assertTrue(s.due(29_999, balanced).isEmpty())
        assertEquals(listOf(Check.FLEETS_MAP, Check.CHAT), s.due(30_000, balanced).sortedBy { it.ordinal }.filter { it.tier == 0 })
        assertEquals(setOf(Check.FLEETS_MAP, Check.CHAT), s.due(30_000, balanced).toSet())
        assertEquals(30_000L, s.nextWakeMs(balanced))
    }

    @Test
    fun anOffCheckNeverRunsEvenWithATimer() {
        val s = Scheduler()
        val set = balanced.with(Check.CRAFT, null)
        s.setTimer(Check.CRAFT, 5)
        assertTrue(Check.CRAFT !in s.due(10_000_000, set))
    }

    @Test
    fun aTimerPullsASlowCheckForwardInEveryPreset() {
        for (p in Preset.values()) {
            val set = Presets.set(p)
            val s = Scheduler()
            s.done(Check.CRAFT, 0)
            s.setTimer(Check.CRAFT, 120_000)
            assertTrue(Check.CRAFT !in s.due(119_999, set))
            assertTrue(p.name, Check.CRAFT in s.due(120_000, set))
            s.done(Check.CRAFT, 121_000)
            assertTrue("timer used up", Check.CRAFT !in s.due(122_000, set))
        }
    }

    @Test
    fun anEarlierTimerWinsAndALaterOneDoesNot() {
        val s = Scheduler()
        s.done(Check.CRAFT, 0)
        s.setTimer(Check.CRAFT, 50_000)
        s.setTimer(Check.CRAFT, 90_000)
        assertTrue(Check.CRAFT in s.due(50_000, balanced))
    }

    @Test
    fun aTimerStillInTheFutureSurvivesAnIntervalRead() {
        val s = Scheduler()
        s.setTimer(Check.CRAFT, 500_000)
        s.done(Check.CRAFT, 100_000)
        assertEquals(Check.CRAFT, s.due(500_000, balanced).single { it == Check.CRAFT })
    }

    @Test
    fun postponeHoldsACheckBackThenReleasesIt() {
        val s = Scheduler()
        s.postpone(Check.RESEARCH, 300_000)
        assertTrue(Check.RESEARCH !in s.due(299_999, balanced))
        assertTrue(Check.RESEARCH in s.due(300_000, balanced))
        s.done(Check.RESEARCH, 300_000)
        assertTrue(Check.RESEARCH !in s.due(300_001, balanced))
    }

    @Test
    fun nothingToDoWhenEverythingIsOff() {
        assertNull(Scheduler().nextWakeMs(IntervalSet(emptyMap())))
    }

    @Test
    fun onlyTheOldStepsAreOfferedNothingFasterThan15sAndBigReadsWarn() {
        assertEquals(listOf(15, 30, 45, 60, 120, 300, 600, 900, 1800, 3600, 21_600, 86_400), Presets.STEPS)
        val set = balanced.with(Check.INDUSTRY, 10).with(Check.CHAT, 5).with(Check.ME, 50).with(Check.DEFENSE, 100_000)
        assertEquals(15, set.intervalSec(Check.INDUSTRY))
        assertEquals(15, set.intervalSec(Check.CHAT))
        assertEquals(45, set.intervalSec(Check.ME))
        assertEquals(86_400, set.intervalSec(Check.DEFENSE))
        assertTrue(Presets.warningFor(Check.INDUSTRY, 300) != null)
        assertNull(Presets.warningFor(Check.INDUSTRY, 900))
        assertNull(Presets.warningFor(Check.CHAT, 15))
    }

    @Test
    fun everyPresetValueIsAnOfferedStep() {
        for (p in Preset.values()) for ((c, sec) in Presets.set(p).seconds) assertTrue("$p $c $sec", sec in Presets.STEPS)
    }

    @Test
    fun aSetThatMatchesAPresetIsNamedAndOtherwiseCustom() {
        assertEquals(Preset.SAVER, Presets.match(Presets.set(Preset.SAVER)))
        assertNull(Presets.match(balanced.with(Check.CHAT, 45)))
        assertNull(Presets.match(balanced.with(Check.CHAT, null)))
    }

    @Test
    fun presetsSlowDownFromFastToBalancedToSaverForEveryCheck() {
        for (c in Check.values()) {
            val f = Presets.set(Preset.FAST).intervalSec(c)!!
            val b = Presets.set(Preset.BALANCED).intervalSec(c)!!
            val sv = Presets.set(Preset.SAVER).intervalSec(c)!!
            assertTrue("$c $f<=$b<=$sv", f <= b && b <= sv)
            assertTrue("$c floor", f >= 15)
        }
    }

    @Test
    fun theEstimateIsOrderedAndShowsReadsPerMinute() {
        val f = Presets.estimate(Presets.set(Preset.FAST))
        val b = Presets.estimate(Presets.set(Preset.BALANCED))
        val sv = Presets.estimate(Presets.set(Preset.SAVER))
        assertEquals(7.5, b.readsPerMinute, 0.1) // Industry joined at 5 min on Wi-Fi; contracts and factions at 10 min; records 30 min and news 10 min
        assertEquals(1.87, sv.readsPerMinute, 0.05) // with contracts and factions every 30 min; records every hour and news every 30 min
        assertEquals(15.2, f.readsPerMinute, 0.2) // with contracts and factions every 5 min; records every 15 min and news every 5 min
        assertTrue(sv.quietMibPerDay < b.quietMibPerDay && b.quietMibPerDay < f.quietMibPerDay)
        for (e in listOf(f, b, sv)) assertTrue(e.quietMibPerDay <= e.busyMibPerDay)
        println("estimate MiB/day quiet/busy: saver ${sv.quietMibPerDay}/${sv.busyMibPerDay} balanced ${b.quietMibPerDay}/${b.busyMibPerDay} fast ${f.quietMibPerDay}/${f.busyMibPerDay}")
    }

    @Test
    fun turningAChatSwitchOffPicksTheRightRead() {
        assertEquals("/chat", ChatSwitches.path(true, true))
        assertEquals("/chat", ChatSwitches.path(true, false))
        assertEquals("/chat/alliance", ChatSwitches.path(false, true))
        assertNull(ChatSwitches.path(false, false))
    }

    @Test
    fun offIsRemembered() {
        assertNull(balanced.with(Check.DEFENSE, null).intervalSec(Check.DEFENSE))
    }
}
