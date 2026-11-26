package local.solwatch.app.ui

import local.solwatch.app.watch.UrgentWhen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class Polish022eTest {
    // ---- back to top ----
    @Test fun theButtonShowsWhenScrollingUpAndHidesWhenReadingDown() {
        assertTrue(nextTopButtonVisible(false, -1, 5))
        assertFalse(nextTopButtonVisible(true, 1, 5))
        assertTrue("no movement keeps the state", nextTopButtonVisible(true, 0, 5))
        assertFalse("no movement keeps the state", nextTopButtonVisible(false, 0, 5))
    }

    @Test fun theButtonNeverShowsNearTheTop() {
        assertFalse(nextTopButtonVisible(true, -1, 0))
        assertFalse(nextTopButtonVisible(false, -1, TOP_BUTTON_AFTER_ITEMS - 1))
    }

    @Test fun scrollDirectionReadsRowsAndOffsets() {
        assertEquals(1, scrollDirection(3, 10, 4, 0))
        assertEquals(1, scrollDirection(3, 10, 3, 40))
        assertEquals(-1, scrollDirection(4, 0, 3, 200))
        assertEquals(-1, scrollDirection(3, 40, 3, 10))
        assertEquals(0, scrollDirection(3, 10, 3, 10))
    }

    @Test fun theListKeepsSpaceUnderItsLastRowForTheButton() {
        assertTrue(TOP_LIST_BOTTOM_SPACE.value >= 72f)
    }

    // ---- levels by category ----
    @Test fun aClosedCategorySaysHowManyAlertsAndHowManyHaveTheirOwnLevel() {
        assertEquals("1 alert", categorySummary(1, 0))
        assertEquals("5 alerts", categorySummary(5, 0))
        assertEquals("5 alerts, 2 with their own level", categorySummary(5, 2))
    }

    // ---- widget urgent time ----
    private fun at(h: Int, m: Int, day: Int = 25): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(2026, Calendar.NOVEMBER, day, h, m) }.timeInMillis

    @Test fun theUrgentTimeLineSaysHowLongAgoAndTheClockTimeAndTheDateOnlyWhenNotToday() {
        val zone = TimeZone.getTimeZone("UTC")
        assertTrue(UrgentWhen.sameDay(at(8, 0), at(3, 12), zone))
        assertFalse(UrgentWhen.sameDay(at(8, 0), at(23, 0, day = 24), zone))
        val lines = ArrayList<Pair<Long, Boolean>>()
        val today = UrgentWhen.text(at(8, 0), at(5, 50), zone) { ms, withDate -> lines += ms to withDate; "STAMP" }
        assertEquals("2 h 10 min ago \u00b7 STAMP", today)
        val older = UrgentWhen.text(at(8, 0), at(1, 0, day = 22), zone) { ms, withDate -> lines += ms to withDate; "STAMP" }
        assertTrue(older, older.startsWith("3 d ") && older.endsWith(" ago \u00b7 STAMP"))
        assertEquals("the date is asked for only when it is not today", listOf(false, true), lines.map { it.second })
        assertEquals("a clock that is a little behind never gives a negative time", "under a minute ago \u00b7 STAMP", UrgentWhen.text(at(8, 0), at(8, 5), zone) { _, _ -> "STAMP" })
    }
}
