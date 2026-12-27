package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StandingLaunchTest {
    private fun body(skips: Int, paused: Boolean, region: String = "arkhangelsk") =
        """{"standingLaunches":[{"id":104,"label":"Goods to Low Earth orbit","request":{"launchRegionId":"$region","holdForGo":true},"everyDays":1,"left":null,"nextDay":12946.9,"queued":false,"skips":$skips,"paused":$paused}]}"""

    private val names = { id: String -> id.replaceFirstChar { it.uppercase() } }
    private fun step(w: StandingLaunchWatcher, skips: Int, paused: Boolean) = w.update(StandingLaunchParse.parse(body(skips, paused)), names, null, 1_000L)

    @Test fun parsesTheRealShapeAndIgnoresAMissingList() {
        val l = StandingLaunchParse.parse(body(2, false)).single()
        assertEquals(104L, l.id); assertEquals("arkhangelsk", l.regionId); assertEquals(2, l.skips); assertEquals(1.0, l.everyDays!!, 0.0)
        assertTrue(StandingLaunchParse.parse("{}").isEmpty())
        assertTrue(StandingLaunchParse.parse("not json").isEmpty())
    }

    @Test fun twoSkipsWarnOnceThenThePauseIsLoudAndNothingRepeats() {
        val w = StandingLaunchWatcher()
        assertTrue("first look at 0 skips: nothing", step(w, 0, false).isEmpty())
        assertTrue("1 skip: nothing", step(w, 1, false).isEmpty())
        val two = step(w, 2, false).single()
        assertEquals("standing_skips", two.kind); assertEquals(Priority.NORMAL, two.priority)
        assertTrue(two.title, two.title.contains("Arkhangelsk"))
        assertTrue("the same count again says nothing", step(w, 2, false).isEmpty())
        val paused = step(w, 3, true).single()
        assertEquals("standing_paused", paused.kind); assertEquals(Priority.URGENT, paused.priority)
        assertTrue(step(w, 3, true).isEmpty())
    }

    @Test fun afterARestartByTheGameItCanWarnAndPauseAgain() {
        val w = StandingLaunchWatcher()
        step(w, 0, false); step(w, 3, true)
        assertTrue("player pressed Start", step(w, 0, false).isEmpty())
        assertEquals("standing_skips", step(w, 2, false).single().kind)
        assertEquals("standing_paused", step(w, 3, true).single().kind)
    }

    @Test fun aLaunchAlreadyPausedAtTheFirstLookIsAnnouncedOnceButASkipCountIsNot() {
        val a = StandingLaunchWatcher()
        assertEquals("standing_paused", step(a, 3, true).single().kind)
        val b = StandingLaunchWatcher()
        assertTrue(step(b, 2, false).isEmpty())
    }

    @Test fun savedStateSurvivesARestartSoNothingIsAnnouncedTwice() {
        val w = StandingLaunchWatcher()
        step(w, 0, false); step(w, 3, true)
        val back = StandingLaunchWatcher.restore(w.snapshotJson())
        assertTrue(step(back, 3, true).isEmpty())
        assertEquals("standing_paused", AlertKinds.info("standing_paused")!!.id)
        assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel("standing_paused"))
        assertEquals(NotifyLevel.LOUD, NotifyPolicy().levelFor(step(StandingLaunchWatcher(), 3, true).single()))
        assertEquals(NotifyLevel.GENTLE, NotifyPolicy().levelFor(step(StandingLaunchWatcher().also { step(it, 0, false) }, 2, false).single()))
    }
}
