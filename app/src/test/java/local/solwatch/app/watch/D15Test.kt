package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d15: the next break-in try is a Calendar entry in the Research group. */
class D15Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)

    @Test
    fun nextBreakInTryIsInResearch() {
        val now = clock.realMsFor(12510.0)
        val built = Calendar.build(clock, now, CompanyDates(null, null, emptyList(), emptyList()), null, TechNames(), emptyList(), emptyMap(), emptyMap(), nextBreakInTry = 12520.0)
        val e = built.single { it.id == "breakin:try" }
        assertEquals(CalendarSource.RESEARCH, CalendarBook.sourceOf(e))
        assertTrue(e.title, e.title.contains("Break-in try"))
        assertTrue(Calendar.build(clock, now, CompanyDates(null, null, emptyList(), emptyList()), null, TechNames(), emptyList(), emptyMap(), emptyMap()).none { it.id == "breakin:try" })
    }

    @Test
    fun switchingTheSecondSlotTwiceQuicklyAlertsOnlyOnce() {
        val names = TechNames()
        val w = Research2Watch(MemoryStore())
        val a = ResearchJob("strike_craft", 12500.0, 12520.0, "")
        val b = ResearchJob("spaced_armor", 12501.0, 12540.0, "")
        val c = ResearchJob("strike_craft", 12502.0, 12520.0, "")
        val t0 = 100L * 60_000L
        assertTrue(w.update(a, names, clock, 0).isEmpty())
        assertEquals(1, w.update(b, names, clock, t0).size) // first switch after a long time: told
        assertTrue(w.update(c, names, clock, t0 + 31_000).isEmpty()) // switched back half a minute later: your own doing, quiet
        assertEquals("research2_done", w.update(null, names, clock, t0 + 40_000).single().kind) // an empty slot always alerts
    }
}
