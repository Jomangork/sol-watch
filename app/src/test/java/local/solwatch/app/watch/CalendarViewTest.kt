package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.TimeZone

class CalendarViewTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val hour = 3_600_000L
    private val day0 = 1_800_000_000_000L - (1_800_000_000_000L % (24 * hour)) // a UTC midnight

    private fun e(id: String, at: Long, major: Boolean = false) =
        CalendarEntry(id, 0.0, at, "ours", "title $id", "", major, "", "")

    @Test
    fun topics_follow_the_entry_id() {
        assertEquals("Research", CalendarTopics.of(e("research:x", 1)))
        assertEquals("Fleets", CalendarTopics.of(e("shipbuild:1", 1)))
        assertEquals("Construction", CalendarTopics.of(e("build:a:b:1", 1)))
        assertEquals("Hazards", CalendarTopics.of(e("repair:7", 1)))
        assertEquals("World", CalendarTopics.of(e("landing_rules", 1)))
    }

    @Test
    fun filter_all_matches_everything_and_a_topic_only_its_own() {
        val r = e("research:x", 1)
        assertEquals(true, CalendarTopics.matches(r, CalendarTopics.ALL))
        assertEquals(true, CalendarTopics.matches(r, "Research"))
        assertEquals(false, CalendarTopics.matches(r, "Fleets"))
    }

    @Test
    fun next_major_is_the_nearest_one_still_ahead() {
        val list = listOf(e("a", 100, major = true), e("b", 500), e("c", 300, major = true), e("d", 900, major = true))
        assertEquals("c", CalendarTopics.nextMajor(list, 200)?.id)
        assertNull(CalendarTopics.nextMajor(list, 1000))
        assertNull(CalendarTopics.nextMajor(listOf(e("x", 500)), 0))
    }

    @Test
    fun same_day_constructions_become_one_row() {
        val list = listOf(
            e("build:a:1:1", day0 + 2 * hour), e("research:z", day0 + 3 * hour), e("build:b:2:1", day0 + 5 * hour),
            e("build:c:3:1", day0 + 30 * hour), // the next day, alone
        )
        val rows = CalendarTopics.rows(list, utc)
        assertEquals(listOf(listOf("build:a:1:1", "build:b:2:1"), listOf("research:z"), listOf("build:c:3:1")), rows.map { r -> r.map { it.id } })
    }

    @Test
    fun a_single_construction_stays_a_plain_row() {
        val rows = CalendarTopics.rows(listOf(e("build:a:1:1", day0 + hour)), utc)
        assertEquals(1, rows.size)
        assertEquals(1, rows[0].size)
    }
}
