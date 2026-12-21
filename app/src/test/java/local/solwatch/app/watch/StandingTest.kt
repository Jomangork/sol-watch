package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandingTest {
    private val clock = GameClock(0L, 12000.0, 24.0)
    private fun st(vararg p: Pair<String, Double>, ueg: Double? = null) = StandingState(mapOf(*p), ueg)

    @Test
    fun parsesTheStandingMapAndTheUegColonyStanding() {
        val s = StandingParse.parse("""{"standing":{"concord":4.04,"wsa":54.0},"uegColonyStanding":11.6,"other":1}""")!!
        assertEquals(4.04, s.standing["concord"]!!, 1e-9)
        assertEquals(11.6, s.uegColony!!, 1e-9)
        assertNull(StandingParse.parse("""{"nothing":1}"""))
    }

    @Test
    fun theFirstLookOnlyRemembersAndARiseSaysNothing() {
        val w = StandingWatcher()
        assertTrue(w.update(st("concord" to 4.0), clock, 1_000L).isEmpty())
        assertTrue(w.update(st("concord" to 9.0), clock, 2_000L).isEmpty())
    }

    @Test
    fun aDropIsAlertedWithTheOldAndNewNumberAndNoCause() {
        val w = StandingWatcher()
        w.update(st("concord" to 4.0, "wsa" to 54.0), clock, 1_000L)
        val a = w.update(st("concord" to 2.5, "wsa" to 54.0), clock, 2_000L)
        assertEquals(1, a.size)
        assertEquals("standing_drop", a[0].kind)
        assertEquals("Politics", a[0].topic)
        assertEquals("Standing fell with Concord of Seven", a[0].title)
        assertEquals("Standing with Concord of Seven fell from 4.0 to 2.5 (-1.5).", a[0].text)
        assertEquals("f:concord", a[0].who) // d40: the badge is the faction icon
        assertTrue(!a[0].text.contains("because"))
        // the number it fell to is the new baseline: no repeat, and a further drop is a new alert
        assertTrue(w.update(st("concord" to 2.5, "wsa" to 54.0), clock, 3_000L).isEmpty())
        assertEquals(1, w.update(st("concord" to 2.0, "wsa" to 54.0), clock, 4_000L).size)
    }

    @Test
    fun severalDropsInOneLookAreOneAlertAndTheUegColonyStandingIsNamedAsSuch() {
        val w = StandingWatcher()
        w.update(st("concord" to 4.0, "zvezda" to 10.0, ueg = 11.0), clock, 1_000L)
        val a = w.update(st("concord" to 3.0, "zvezda" to 10.0, ueg = 9.5), clock, 2_000L)
        assertEquals(1, a.size)
        assertEquals("Faction standing fell", a[0].title)
        assertTrue(a[0].text, a[0].text.contains("Standing with Concord of Seven fell from 4.0 to 3.0") && a[0].text.contains("UEG colony standing fell from 11.0 to 9.5"))
        val onlyUeg = StandingWatcher().also { it.update(st(ueg = 5.0), clock, 1L) }.update(st(ueg = 4.0), clock, 2L)
        assertEquals("UEG colony standing fell", onlyUeg[0].title)
    }

    @Test
    fun roundingNoiseAndANewlySeenFactionAreNotDrops() {
        val w = StandingWatcher()
        w.update(st("concord" to 4.0), clock, 1_000L)
        assertTrue(w.update(st("concord" to 3.99), clock, 2_000L).isEmpty())
        assertTrue(w.update(st("concord" to 3.99, "mars_republic" to -52.5), clock, 3_000L).isEmpty())
        assertEquals(1, w.update(st("concord" to 3.99, "mars_republic" to -53.0), clock, 4_000L).size)
    }

    @Test
    fun theMemoryComesBackAfterARestartSoNothingIsMissedOrRepeated() {
        val w = StandingWatcher()
        w.update(st("concord" to 4.0), clock, 1_000L)
        val back = StandingWatcher.restore(w.snapshotJson())
        assertEquals(1, back.update(st("concord" to 3.0), clock, 2_000L).size)
        assertTrue(StandingWatcher.restore("garbage").update(st("concord" to 1.0), clock, 3_000L).isEmpty()) // unreadable memory: just starts again
    }

    @Test
    fun theAlertKindIsListedAmongThePoliticsAlerts() {
        val info = AlertKinds.info("standing_drop")!!
        assertEquals("Politics", info.category)
    }
}
