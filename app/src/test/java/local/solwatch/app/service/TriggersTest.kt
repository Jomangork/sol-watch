package local.solwatch.app.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggersTest {
    @Test
    fun theFirstNetworkNeverWakesAnythingButASwitchToMobileDataDoes() {
        val d = WakeDecider()
        assertFalse("first network seen", d.onAvailable(metered = false))
        assertFalse("same again", d.onAvailable(metered = false))
        assertTrue("Wi-Fi to mobile data", d.onAvailable(metered = true))
        assertFalse("still mobile data", d.onMeteredMaybeChanged(true))
        assertTrue("mobile data to Wi-Fi", d.onMeteredMaybeChanged(false))
    }

    @Test
    fun aConnectionComingBackAfterALossWakesTheWatcherSoRetriesDoNotWaitOutTheirSleep() {
        val d = WakeDecider()
        d.onAvailable(false)
        d.onLost()
        assertTrue(d.onAvailable(false))
        assertFalse("only once", d.onAvailable(false))
    }

    @Test
    fun theReportFileIsDueAtTheFirstTurnThenEveryThirtyMinutesAndAfterAClockJumpBack() {
        val t0 = 1_800_000_000_000L
        assertTrue(ReportSchedule.due(null, t0))
        assertFalse(ReportSchedule.due(t0, t0 + 29 * 60_000L))
        assertTrue(ReportSchedule.due(t0, t0 + 30 * 60_000L))
        assertTrue("the phone clock went back", ReportSchedule.due(t0, t0 - 5_000L))
    }

    @Test
    fun theWatcherStartsAfterABootOrAnUpdateOnlyIfTheUserHadItOnAndAKeyIsSaved() {
        assertTrue(BootPolicy.shouldStart(BootPolicy.BOOT, wanted = true, keyPresent = true))
        assertTrue(BootPolicy.shouldStart(BootPolicy.UPDATED, wanted = true, keyPresent = true))
        assertFalse("the user had stopped it", BootPolicy.shouldStart(BootPolicy.BOOT, wanted = false, keyPresent = true))
        assertFalse("no key", BootPolicy.shouldStart(BootPolicy.BOOT, wanted = true, keyPresent = false))
        assertFalse("some other broadcast", BootPolicy.shouldStart("android.intent.action.USER_PRESENT", wanted = true, keyPresent = true))
        assertFalse(BootPolicy.shouldStart(null, wanted = true, keyPresent = true))
    }
}
