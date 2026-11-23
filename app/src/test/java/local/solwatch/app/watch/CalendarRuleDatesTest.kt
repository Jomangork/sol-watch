package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class CalendarRuleDatesTest {
    private val now = 1_800_000_000_000L
    private val clock = GameClock(now, 12_000.0, 24.0)

    @Test
    fun the_supplies_and_earth_fight_dates_are_read_from_the_company_reply() {
        val c = CompanyDates.parse("{\"suppliesDay\":12930.9,\"earthFightDay\":13500.5,\"workBills\":[]}")
        assertEquals(12930.9, c.suppliesDay!!, 0.001)
        assertEquals(13500.5, c.earthFightDay!!, 0.001)
    }

    @Test
    fun a_date_that_is_not_set_gives_no_entry() {
        val c = CompanyDates.parse("{\"suppliesDay\":12930.9,\"earthFightDay\":null,\"workBills\":[]}")
        assertNull(c.earthFightDay)
        val ids = Calendar.build(clock, now, c, null, TechNames()).map { it.id }
        assertTrue(ids.contains("supplies_walkthrough"))
        assertTrue(!ids.contains("earth_fight"))
    }

    @Test
    fun both_are_major_world_entries_so_they_get_countdown_warnings() {
        val c = CompanyDates.parse("{\"suppliesDay\":12930.9,\"earthFightDay\":13500.5,\"workBills\":[]}")
        val list = Calendar.build(clock, now, c, null, TechNames())
        val s = list.first { it.id == "supplies_walkthrough" }
        val f = list.first { it.id == "earth_fight" }
        assertEquals("world", s.kind); assertTrue(s.major)
        assertEquals("world", f.kind); assertTrue(f.major)
        assertEquals(CalendarTopics.of(s), "World")
        assertTrue(s.about.contains("mechanical supplies"))
        assertTrue(f.about.contains("fleets may fight"))
        // the countdown watcher warns 72 h before such an entry
        val w = CountdownWatcher()
        assertTrue(w.check(list, s.atMs - 100 * 3_600_000L).isEmpty())
        val warn = w.check(list, s.atMs - 71 * 3_600_000L)
        assertEquals(listOf("calendar_countdown"), warn.map { it.kind })
    }

    @Test
    fun the_real_saved_company_reply_has_the_supplies_date() {
        val dir = File("../../../api-samples/company")
        assumeTrue("saved samples not on this PC", dir.exists())
        val newest = dir.listFiles()?.filter { it.name.endsWith(".json") }?.maxByOrNull { it.name } ?: return
        val body = org.json.JSONObject(newest.readText()).opt("body")
        val text = if (body is org.json.JSONObject) body.toString() else newest.readText()
        val c = CompanyDates.parse(text)
        assertTrue(c.suppliesDay != null)
    }
}
