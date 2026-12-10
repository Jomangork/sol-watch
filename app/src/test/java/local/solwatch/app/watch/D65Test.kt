package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** d43 (items 4, 5): the passed daily reset is not kept; ServerOutage tells long outages apart from short ones. */
class D65Test {
    private val hour = 3_600_000L
    private fun entry(id: String, day: Double, atMs: Long) = CalendarEntry(id, day, atMs, "world", id, "", false, "", "src")
    private val all = CalendarSource.values().toSet()

    @Test fun aPassedStandingResetIsDroppedButOtherPassedEntriesStayADay() {
        val b = CalendarBook()
        val now = 100 * hour
        b.merge(listOf(entry("standing_reset", 24.0, now + hour), entry("other", 5.0, now + hour)), now, all)
        // an hour later: both passed, the next reset is built
        val later = now + 2 * hour
        b.merge(listOf(entry("standing_reset", 48.0, later + 22 * hour), entry("other", 5.0, now + hour)), later, all)
        val ids = b.visible().map { it.id }
        assertEquals(listOf("other", "standing_reset"), ids)
        assertEquals(48.0, b.visible().last().day, 0.0)
    }

    @Test fun aShortOutageGivesNoLongNotice() {
        val o = ServerOutage()
        assertEquals(null, o.failed(0L, false) { "t" })
        assertEquals(null, o.failed(5 * 60_000L, false) { "t" })
        assertEquals(null, o.worked(6 * 60_000L) { "t" })
    }

    @Test fun aLongOutageGivesTheDownAndBackNotices() {
        val o = ServerOutage()
        o.failed(0L, false) { "t" }
        assertEquals("server_down_long", o.failed(16 * 60_000L, false) { "t" }?.kind)
        val back = o.worked(20 * 60_000L) { "t" }
        assertTrue(back != null && back.kind == "server_back_long")
    }
}
