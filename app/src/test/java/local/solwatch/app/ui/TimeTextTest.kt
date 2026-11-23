package local.solwatch.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TimeTextTest {
    private val min = 60_000L
    private val hour = 60 * min

    @Test
    fun aheadAndBehindReadNaturally() {
        assertEquals("in under a minute", TimeText.relative(30_000))
        assertEquals("in 45 min", TimeText.relative(45 * min))
        assertEquals("in 5 h 10 min", TimeText.relative(5 * hour + 10 * min))
        assertEquals("in 30 h", TimeText.relative(30 * hour))
        assertEquals("in 17 d 11 h", TimeText.relative(419 * hour))
        assertEquals("passed 2 h 5 min ago", TimeText.relative(-(2 * hour + 5 * min)))
        assertEquals("passed 3 d 0 h ago", TimeText.relative(-72 * hour))
    }
}
