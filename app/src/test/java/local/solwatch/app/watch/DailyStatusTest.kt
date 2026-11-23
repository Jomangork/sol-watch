package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DailyStatusTest {
    private val zone = TimeZone.getTimeZone("Europe/London")
    private fun at(day: Int, h: Int, m: Int = 0): Long = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.MARCH, day, h, m, 0) }.timeInMillis
    private val on = DailyStatusSettings(enabled = true, minute = 8 * 60)

    @Test
    fun off_by_default_and_never_due_when_off() {
        assertFalse(DailyStatusSettings().enabled)
        assertFalse(DailyStatus.isDue(DailyStatusSettings(), at(10, 9), 0L, zone))
    }

    @Test
    fun due_once_after_the_chosen_time_each_day() {
        assertFalse("before 08:00", DailyStatus.isDue(on, at(10, 7, 59), 0L, zone))
        assertTrue("at 08:00", DailyStatus.isDue(on, at(10, 8, 0), 0L, zone))
        assertFalse("already sent today", DailyStatus.isDue(on, at(10, 12), at(10, 8, 1), zone))
        assertTrue("next day", DailyStatus.isDue(on, at(11, 8, 5), at(10, 8, 1), zone))
    }

    @Test
    fun a_phone_that_was_off_at_the_time_sends_at_the_next_check() {
        assertTrue(DailyStatus.isDue(on, at(10, 15, 30), at(9, 8, 2), zone))
    }

    @Test
    fun the_text_says_how_it_is_going_in_plain_words() {
        val now = at(10, 8)
        assertEquals("Watching normally. No alerts in the last 24 hours. Last check 2 min ago.", DailyStatus.text(0, now - 2 * 60_000L, null, now))
        assertEquals("Watching normally. 1 alert in the last 24 hours. No check yet.", DailyStatus.text(1, null, null, now))
        assertTrue(DailyStatus.text(12, now - 60_000L, null, now).contains("12 alerts"))
        assertEquals("Held back: The game rejected our key.", DailyStatus.text(3, now, "The game rejected our key.", now))
    }

    @Test
    fun the_alert_is_a_quiet_server_line_with_no_emoji() {
        val a = DailyStatus.alert("text", 5L)
        assertEquals("daily_status", a.kind)
        assertEquals("Server", a.topic)
        assertEquals(NotifyLevel.SILENT, AlertKinds.defaultLevel("daily_status"))
        assertTrue(a.title.all { it.code < 128 })
    }

    @Test
    fun settings_are_saved_and_a_missing_value_gives_the_defaults() {
        val s = DailyStatusSettings(true, 9 * 60 + 30)
        assertEquals(s, DailyStatusSettings.fromJson(s.toJson()))
        assertEquals(DailyStatusSettings(), DailyStatusSettings.fromJson(null))
    }
}
