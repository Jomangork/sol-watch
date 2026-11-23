package local.solwatch.app.watch

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogoScheduleTest {
    private val h = 3_600_000L
    private val day = 24 * h
    private val now = 1_000 * day

    @Test
    fun neverDoneMeansRightAway() {
        assertTrue(LogoSchedule.due(now, 0, 0, metered = false, hourOfDay = 14))
        assertTrue(LogoSchedule.due(now, 0, 0, metered = true, hourOfDay = 14))
    }

    @Test
    fun onWifiItIsDueOnceANightInTheSmallHours() {
        val last = now - 22 * h
        assertTrue(LogoSchedule.due(now, last, last, false, hourOfDay = 3))
        assertFalse(LogoSchedule.due(now, last, last, false, hourOfDay = 15)) // not at night
        assertFalse(LogoSchedule.due(now, now - 10 * h, now - 10 * h, false, hourOfDay = 3)) // done too recently
    }

    @Test
    fun aMissedNightIsMadeUpAtAnyTime() {
        val last = now - 41 * h
        assertTrue(LogoSchedule.due(now, last, last, false, hourOfDay = 15))
    }

    @Test
    fun onMobileDataItIsOnceAWeek() {
        assertFalse(LogoSchedule.due(now, now - 3 * day, now - 3 * day, true, hourOfDay = 3))
        assertFalse(LogoSchedule.due(now, now - 6 * day, now - 6 * day, true, hourOfDay = 3))
        assertTrue(LogoSchedule.due(now, now - 7 * day - h, now - 7 * day - h, true, hourOfDay = 15))
    }

    @Test
    fun afterAFailedTryItWaitsAnHour() {
        val lastOk = now - 5 * day
        assertFalse(LogoSchedule.due(now, lastOk, now - 20 * 60_000L, false, hourOfDay = 3)) // failed 20 min ago
        assertTrue(LogoSchedule.due(now, lastOk, now - 61 * 60_000L, false, hourOfDay = 12)) // over an hour: try again (Wi-Fi, 5 days overdue)
    }

    @Test
    fun aFirstFailureAlsoWaitsAnHourThenTriesAgain() {
        assertFalse(LogoSchedule.due(now, 0, now - 10 * 60_000L, false, hourOfDay = 12))
        assertTrue(LogoSchedule.due(now, 0, now - 2 * h, false, hourOfDay = 12))
    }

    @Test
    fun theScreenTextNamesTheNetwork() {
        assertTrue(LogoSchedule.nextText(false).contains("Wi-Fi"))
        assertTrue(LogoSchedule.nextText(true).contains("mobile data"))
    }
}
