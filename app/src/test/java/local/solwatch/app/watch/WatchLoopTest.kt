package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Game
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchLoopTest {
    private val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY })
    private val statuses = ArrayList<LoopStatus>()
    private val shown = ArrayList<PlannedNotification>()

    private fun loop(s: Setup, sink: NotificationSink = NotificationSink { shown += it; true }, intervals: () -> IntervalSet = { set }) =
        WatchLoop(s.runner, Notifier(NotifyPolicy(), sink), intervals, s.rig.time, { s.rig.time.now }) { statuses += it }

    @Test
    fun aTurnReadsReportsAndSaysHowLongToSleep() {
        val s = Setup()
        val sleep = loop(s).runOnce()
        assertEquals("next research read is 60 s away", 60_000L, sleep)
        assertEquals(4, statuses.single().lastReads)
        assertEquals(4L, statuses.single().totalReads)
        assertEquals(0, statuses.single().lastAlerts)
        assertNull(statuses.single().loopError)
    }

    @Test
    fun anAlertBecomesOneNotification() {
        val s = Setup()
        val l = loop(s)
        l.runOnce()
        s.game.research = Game.research(listOf("x", "a"), null, 0.0, 0.0)
        s.game.etag = 2
        s.advance(61_000)
        l.runOnce()
        assertEquals(1, shown.size)
        assertEquals(1, statuses.last().lastAlerts)
        assertTrue(shown[0].text.contains("Alpha"))
    }

    @Test
    fun aFailingNotifierIsReportedAndTheLoopCarriesOn() {
        val s = Setup()
        val l = loop(s, sink = NotificationSink { throw IllegalStateException("no channel") })
        l.runOnce()
        s.game.research = Game.research(listOf("x", "a"), null, 0.0, 0.0)
        s.game.etag = 2
        s.advance(61_000)
        val sleep = l.runOnce()
        assertEquals("IllegalStateException", statuses.last().loopError)
        assertTrue(sleep > 0)
        s.advance(61_000)
        l.runOnce() // still running
        assertEquals(3, statuses.size)
    }

    @Test
    fun aSurpriseInsideTheRunnerIsReportedNotThrown() {
        val s = Setup()
        val l = loop(s, intervals = { throw IllegalArgumentException("bad settings") })
        assertEquals(WatchLoop.ERROR_SLEEP_MS, l.runOnce())
        assertEquals("IllegalArgumentException", statuses.single().loopError)
    }

    @Test
    fun sleepNeverSpinsAndNeverExceedsFiveMinutes() {
        val s = Setup()
        val l = loop(s, intervals = { IntervalSet(mapOf(Check.RESEARCH to 15)) })
        assertEquals(15_000L, l.runOnce())
        s.advance(14_500)
        assertTrue("at least one second", l.runOnce() >= WatchLoop.MIN_SLEEP_MS)
        val slow = loop(Setup(), intervals = { IntervalSet(mapOf(Check.RESEARCH to 86_400)) })
        assertEquals("capped at 5 minutes so setting changes apply soon", WatchLoop.MAX_SLEEP_MS, slow.runOnce())
    }

    @Test
    fun withEverythingOffItSleepsAMinuteAndReadsNothing() {
        val s = Setup()
        val sleep = loop(s, intervals = { IntervalSet(emptyMap()) }).runOnce()
        assertEquals(WatchLoop.IDLE_SLEEP_MS, sleep)
        assertEquals(0, statuses.single().lastReads)
    }
}
