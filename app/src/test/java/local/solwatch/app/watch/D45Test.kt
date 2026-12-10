package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** d22 (after-plan list): chip text, far-off dates, forecast window. */
class D45Test {
    @Test fun chipTextHasASpaceAfterTheSign() {
        assertEquals("+ 13", HomeText.chipText(12.71))
        assertEquals("\u2212 32", HomeText.chipText(-32.4))
        assertEquals("\u2212 76", HomeText.chipText(-75.8))
        assertEquals("+ 0", HomeText.chipText(0.0))
        assertEquals("+ 0", HomeText.chipText(-0.3)) // rounds to 0: no minus on a zero
        assertEquals("+ 90", HomeText.chipText(89.96))
    }

    @Test fun starChipsKeepTheirSpace() {
        assertEquals("\u2726\u200297", HomeText.chipText(96.6, "\u2726"))
        assertEquals("\u2727\u200280", HomeText.chipText(80.0, "\u2727"))
    }

    @Test fun farMeansMoreThanAYear() {
        val now = 1_000_000L
        assertFalse(HomeText.isFar(now + HomeText.YEAR_MS, now))
        assertTrue(HomeText.isFar(now + HomeText.YEAR_MS + 1, now))
        assertFalse(HomeText.isFar(now + 30 * HomeText.DAY_MS, now))
    }

    @Test fun forecastWindows() {
        val now = 0L
        val h = 3_600_000L
        val times = listOf(-h, 2 * h, 23 * h, 25 * h, 6 * 24 * h, 8 * 24 * h)
        val (soon, week) = HomeText.forecastSplit(times, { it }, now)
        assertEquals(listOf(2 * h, 23 * h), soon)
        assertEquals(listOf(25 * h, 6 * 24 * h), week)
    }
}
