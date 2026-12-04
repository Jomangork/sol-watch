package local.solwatch.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class D29Test {
    private val min = 60_000L
    private val hour = 60 * min

    @Test
    fun awayUsesTheWidgetsShortWording() {
        assertEquals("in 1h 39m", TimeText.away(99 * min))
        assertEquals("in 13h", TimeText.away(13 * hour))
        assertEquals("in 2d 6h", TimeText.away(54 * hour))
        assertEquals("2h 30m ago", TimeText.away(-(2 * hour + 30 * min)))
        assertEquals("13h ago", TimeText.away(-13 * hour))
        assertTrue(TimeText.away(-90 * min).endsWith(" ago"))
    }
}
