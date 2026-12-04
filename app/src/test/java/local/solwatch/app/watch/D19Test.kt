package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Dev 0.2.3d19: separate Refresh and Mute switches, how long Mute lasts. */
class D19Test {
    private val zone = TimeZone.getTimeZone("Europe/London")
    private fun at(h: Int, m: Int = 0): Long = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.MARCH, 10, h, m, 0) }.timeInMillis

    @Test
    fun theOneButtonsSwitchOfD17SplitsIntoTwoKeepingItsValue() {
        val off = WidgetSettings.fromJson("""{"showButtons":false}""")
        assertFalse(off.showRefresh)
        assertFalse(off.showMute)
        val on = WidgetSettings.fromJson("""{"showButtons":true,"showMute":false}""")
        assertTrue(on.showRefresh)
        assertFalse(on.showMute)
        assertEquals(MuteSpan.ONE_HOUR, WidgetSettings.fromJson("""{"muteMode":"nonsense"}""").muteMode)
    }

    @Test
    fun muteLastsAnHourFourHoursOrUntilSevenInTheMorning() {
        val now = at(14, 30)
        assertEquals(now + 3_600_000L, MuteSpan.untilMs(MuteSpan.ONE_HOUR, now, zone))
        assertEquals(now + 4 * 3_600_000L, MuteSpan.untilMs(MuteSpan.FOUR_HOURS, now, zone))
        assertEquals(at(7) + 24 * 3_600_000L, MuteSpan.untilMs(MuteSpan.MORNING, now, zone)) // the next 07:00 is tomorrow's
        assertEquals(at(7), MuteSpan.untilMs(MuteSpan.MORNING, at(2, 15), zone)) // at 02:15 it is this morning's
        assertEquals(at(7) + 24 * 3_600_000L, MuteSpan.untilMs(MuteSpan.MORNING, at(7), zone)) // exactly 07:00: not already over
    }
}
