package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.3.1d7: the first failed read says so at once (no alert yet), and the Refresh button rests for 30 s. */
class D37Test {
    private val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY })

    @Test fun theFirstFailedReadIsShownAtOnceButNoAlertYet() {
        val s = Setup()
        s.game.fail = true
        val r = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, null, phoneOffline = { false })
        val alerts = r.step(set).alerts
        assertTrue("no alert before the verdict: ${alerts.map { it.kind }}", alerts.none { it.kind.startsWith("server_") })
        val shown = r.glance().offline
        assertNotNull("shown at once", shown)
        assertTrue(shown!!.provisional)
        assertFalse(shown.phone)
        assertNull(shown.lastGoodMs)
        assertEquals("Can't reach the game yet \u00b7 no data yet", ConnectionText.shortWithData(shown) { "t$it" })
    }

    @Test fun aPhoneWithNoNetworkIsShownAsOfflineAtOnce() {
        val s = Setup()
        s.game.fail = true
        val r = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, null, phoneOffline = { true })
        r.step(set)
        val shown = r.glance().offline!!
        assertTrue(shown.phone)
        assertTrue(ConnectionText.shortWithData(shown) { "t$it" }.startsWith("Offline since"))
    }

    @Test fun afterAGoodReadTheProvisionalStateIsGone() {
        val s = Setup()
        val r = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, null, phoneOffline = { false })
        r.step(set)
        assertNull(r.glance().offline)
    }

    @Test fun theRefreshButtonRestsFor30Seconds() {
        assertTrue(RefreshGate.accepts(100_000, 0))
        assertTrue(RefreshGate.accepts(100_000, 70_000))
        assertFalse(RefreshGate.accepts(100_000, 80_000))
        assertTrue(RefreshGate.cooling(100_000, 80_000))
        assertFalse(RefreshGate.cooling(100_000, 70_000))
        assertFalse("never tapped", RefreshGate.cooling(100_000, 0))
    }
}
