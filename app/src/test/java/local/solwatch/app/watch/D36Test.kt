package local.solwatch.app.watch

import local.solwatch.app.ui.TimeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** Dev 0.3.1d6: lists and status lines drop the date within 23 hours (+1 / -1 across midnight), and the offline widget header says how old the data is. */
class D36Test {
    private fun at(day: Int, h: Int, m: Int): Long = Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, day, h, m, 0) }.timeInMillis

    @Test fun smartDropsTheDateWithin23HoursAndMarksMidnight() {
        TimeText.phone24 = true
        val now = at(5, 20, 0)
        assertEquals("19:34", TimeText.smart(at(5, 19, 34), now))          // earlier today
        assertEquals("23:10 -1", TimeText.smart(at(4, 23, 10), now))       // yesterday evening, 21 h ago
        assertEquals("02:37 +1", TimeText.smart(at(6, 2, 37), now))        // tomorrow, 6.6 h ahead
        assertTrue(TimeText.smart(at(4, 19, 0), now).startsWith("4 Dec"))  // 25 h ago: the date comes back
        assertEquals("19:34:10", TimeText.smart(at(5, 19, 34) + 10_000, now, seconds = true))
    }

    @Test fun theOfflineHeaderSaysHowOldTheDataIs() {
        fun t(ms: Long) = "t$ms"
        assertEquals("Offline since t100 \u00b7 data from t90", ConnectionText.shortWithData(ConnectionProblem(100, true, 90), ::t))
        assertEquals("Game down since t100 · no data yet", ConnectionText.shortWithData(ConnectionProblem(100, false, null), ::t))
        assertEquals("Offline since t100 · no data yet", ConnectionText.shortWithData(ConnectionProblem(100, true, null), ::t))
    }
}
