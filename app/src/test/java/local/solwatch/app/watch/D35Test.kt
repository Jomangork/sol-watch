package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.3.1d5: a time within 23 hours of now (ahead or behind) is written without a day or date. */
class D35Test {
    private val h = 3_600_000L

    @Test fun theMarkerShowsOnlyAcrossMidnight() {
        val zone = java.util.TimeZone.getTimeZone("UTC")
        val noon = java.util.Calendar.getInstance(zone).apply { clear(); set(2026, 11, 5, 12, 0, 0) }.timeInMillis
        assertEquals("", local.solwatch.app.ui.TimeText.dayMarker(noon + 3 * h, noon, zone))
        assertEquals(" +1", local.solwatch.app.ui.TimeText.dayMarker(noon + 13 * h, noon, zone))
        assertEquals(" -1", local.solwatch.app.ui.TimeText.dayMarker(noon - 13 * h, noon, zone))
    }

    @Test fun within23HoursNeedsNoDate() {
        val now = 1_000_000_000_000L
        assertTrue(UrgentWhen.recent(now + 22 * h, now))
        assertTrue(UrgentWhen.recent(now - 22 * h, now))
        assertFalse(UrgentWhen.recent(now + 23 * h, now))
        assertFalse(UrgentWhen.recent(now - 30 * h, now))
    }
}
