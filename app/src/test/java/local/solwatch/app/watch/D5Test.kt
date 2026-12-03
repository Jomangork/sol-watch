package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d5: own dates, comms satellite limit, expertise lines, the investigation wording. */
class D5Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)

    @Test
    fun gameDatesConvertBothWaysAndMatchTheCurieStation() {
        // the Curie station was finished on game day 10996.96, which the game shows as 2030-02-09
        assertEquals(10957.5 + 39.0, GameDate.parse("2030-02-10")!! - 1.0, 1e-9)
        assertEquals("2030-02-09", GameDate.format(10957.5 + 39.0))
        val lock = GameDate.parse("2034-04-09")!!
        assertEquals("2034-04-09", GameDate.format(lock))
        assertEquals("2034-04-09 18:30", GameDate.format(GameDate.parse("2034-04-09 18:30")!!))
        assertEquals(1559.0, lock - GameDate.ANCHOR_DAY, 1e-9) // 4 years (1461 days) + 98 days
        assertNull(GameDate.parse("soon"))
        assertNull(GameDate.parse("2034-02-30"))
        assertNull(GameDate.parse("2034-04-09 25:00"))
    }

    @Test
    fun anOwnDateAlertsOnceWhenItsTimeComes() {
        val book = OwnDates()
        val nowDay = 12488.0
        book.add("Curie lockout ends", 12516.5, nowDay)
        val at = clock.realMsFor(12516.5)
        assertTrue(book.check(at - 60_000, clock).isEmpty())
        val a = book.check(at + 1_000, clock)
        assertEquals(1, a.size)
        assertEquals("own_date", a[0].kind)
        assertEquals("Curie lockout ends", a[0].title)
        assertTrue(book.check(at + 2_000, clock).isEmpty()) // fires once
    }

    @Test
    fun aDateAlreadyPassedOrMoreThanADayLateStaysQuiet() {
        val book = OwnDates()
        book.add("old", 12400.0, 12488.0) // passed when added
        book.add("late", 12500.0, 12488.0)
        assertTrue(book.check(clock.realMsFor(12500.0) + 26L * 3_600_000L, clock).isEmpty())
        assertEquals(2, book.all().size)
        book.remove(book.all()[0].id)
        assertEquals(1, book.all().size)
    }

    @Test
    fun ownDatesAreSavedAndComeBack() {
        val store = MemoryStore()
        OwnDates(store).add("x", 12600.0, 12488.0)
        val back = OwnDates(store).all()
        assertEquals(1, back.size)
        assertEquals(12600.0, back[0].day, 0.0)
    }

    @Test
    fun theCalendarListsOwnDatesAndNamesAnInvestigationNotATech() {
        val own = listOf(OwnDate(1, "Curie lockout ends", 12516.5))
        val job2 = ResearchJob("investigation:140", 12477.0, 12499.5, "")
        val built = Calendar.build(clock, clock.realMsFor(12488.0), null, null, TechNames(), research2 = job2, own = own)
        assertNotNull(built.firstOrNull { it.id == "own:1" && it.title == "Curie lockout ends" })
        assertEquals("Failure investigation done", built.first { it.id.startsWith("research2:") }.title)
        assertEquals(CalendarSource.OWN, CalendarBook.sourceOf(built.first { it.id == "own:1" }))
        assertEquals(CalendarSource.RESEARCH, CalendarBook.sourceOf(built.first { it.id.startsWith("research2:") }))
    }

    private fun mission(id: Long, payload: String, status: String = "active", company: Long = 22) =
        CraftMission(id, company, "m$id", status, "GEO", 0.0, 0.0, 0.0, "", false, "", payload)

    @Test
    fun commsSatellitesWarnFromThirtySixAndOverForty() {
        fun sats(n: Int) = (1..n).map { mission(it.toLong(), "comms_sat") } + mission(999, "eo_sat") + mission(998, "comms_sat", company = 5)
        assertTrue(CommsLimit.alerts(sats(35), 22, clock, 0).isEmpty())
        val near = CommsLimit.alerts(sats(36), 22, clock, 0).single()
        assertEquals("comms_limit", near.kind)
        assertTrue(near.text, near.text.contains("36 of 40"))
        val over = CommsLimit.alerts(sats(42), 22, clock, 0).single()
        assertTrue(over.text, over.text.contains("newest 2"))
        assertEquals(2, CommsLimit.count(listOf(mission(1, "comms_sat"), mission(2, "comms_sat", "transit"), mission(3, "comms_sat", "failed")), 22))
        assertTrue(CommsLimit.alerts(sats(40), null, clock, 0).isEmpty())
    }

    @Test
    fun expertiseAlertsWhenATotalPassesItsLineButNotOnTheFirstLook() {
        val w = ExpertiseWatch()
        fun body(mining: Double) = """{"expertise":{"done":{"mining":$mining,"refining":441836,"parts":280259,"freight":22558168,"shipbuilding":61}}}"""
        assertTrue(w.update(body(83_246.0), clock, 0).isEmpty()) // first look: nothing passed
        assertTrue(w.update(body(239_999.0), clock, 0).isEmpty())
        val a = w.update(body(240_001.0), clock, 0).single()
        assertEquals("expertise_level", a.kind)
        assertEquals("expertise:mining", a.key)
        assertTrue(w.update(body(300_000.0), clock, 0).isEmpty()) // once
        // already past a line at the very first look: recorded, no alert
        assertTrue(ExpertiseWatch().update(body(500_000.0), clock, 0).isEmpty())
        assertTrue(ExpertiseWatch().update("""{"expertise":{}}""", clock, 0).isEmpty())
    }
}
