package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Game
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarBookTest {
    private val hour = 3_600_000L
    private val all = CalendarSource.values().toSet()

    private fun entry(id: String, hoursAhead: Double, day: Double = 12_500.0, title: String = id) =
        CalendarEntry(id, day, (hoursAhead * hour).toLong(), "world", title, "", false, "", "src")

    private fun key(e: CalendarEntry) = CalendarBook.keyOf(e)

    @Test
    fun aFutureEntryIsShownAndStaysADayAfterItsTimePassesEvenWhenTheGameForgetsIt() {
        val b = CalendarBook()
        val e = entry("research:a", 5.0)
        b.merge(listOf(e), 0, all)
        assertEquals(listOf(e), b.visible())
        // time passes, the game no longer lists it (the research finished)
        b.merge(emptyList(), 6 * hour, all)
        assertEquals("still there for a day after it passed", listOf(e), b.visible())
        b.merge(emptyList(), 28 * hour, all)
        assertEquals("a bit under a day after: still there", listOf(e), b.visible())
        b.merge(emptyList(), 31 * hour, all)
        assertTrue("more than a day after it passed: gone", b.visible().isEmpty())
    }

    @Test
    fun dismissingRemovesItForGoodEvenIfTheDataStillListsIt() {
        val b = CalendarBook()
        val e = entry("landing_rules", 5.0)
        b.merge(listOf(e), 0, all)
        b.merge(listOf(e), 6 * hour, all) // passed, still in the data
        assertTrue(b.dismiss(key(e)))
        assertTrue(b.visible().isEmpty())
        b.merge(listOf(e), 7 * hour, all)
        b.merge(listOf(e), 9 * hour, all)
        assertTrue("does not come back", b.visible().isEmpty())
        assertFalse("dismissing twice does nothing", b.dismiss(key(e)))
        assertFalse(b.dismiss("nope@1.000"))
    }

    @Test
    fun anEntryAlreadyPastWhenFirstSeenIsIgnoredSoOldDatesDoNotFlood() {
        val b = CalendarBook()
        b.merge(listOf(entry("relay_rules_start", -400.0), entry("module_parts", -10.0), entry("ahead", 3.0)), 0, all)
        assertEquals(listOf("ahead"), b.visible().map { it.id })
    }

    @Test
    fun aFutureEntryTheGameDropsIsRemovedOnlyIfItsSourceWasReadThisTime() {
        val b = CalendarBook()
        val bill = entry("build:habitat:LEO", 50.0)
        val research = entry("research:a", 40.0)
        b.merge(listOf(bill, research), 0, all)
        // app restarted: company not read yet, research read and still has no job
        b.merge(emptyList(), hour, setOf(CalendarSource.RULES, CalendarSource.RESEARCH))
        assertEquals("company entry kept: its source was not read", listOf("build:habitat:LEO"), b.visible().map { it.id })
        // company read, the job is gone from the data
        b.merge(emptyList(), 2 * hour, all)
        assertTrue(b.visible().isEmpty())
    }

    @Test
    fun aMovedDateIsANewEntryAndTheOldFutureOneGoes() {
        val b = CalendarBook()
        b.merge(listOf(entry("module_parts", 50.0, day = 12_100.0)), 0, all)
        b.merge(listOf(entry("module_parts", 80.0, day = 12_130.0)), hour, all)
        assertEquals(listOf(12_130.0), b.visible().map { it.day })
    }

    @Test
    fun visibleIsSortedEarliestFirstAndTextUpdatesAreKept() {
        val b = CalendarBook()
        b.merge(listOf(entry("b", 20.0), entry("a", 10.0)), 0, all)
        assertEquals(listOf("a", "b"), b.visible().map { it.id })
        b.merge(listOf(entry("a", 10.0, title = "A renamed"), entry("b", 20.0)), hour, all)
        assertEquals("A renamed", b.visible().first().title)
    }

    @Test
    fun theBookAndTheDismissalsSurviveARestart() {
        val st = MemoryStore()
        val b = CalendarBook(st)
        val e = entry("research:a", 5.0)
        val keep = entry("keep", 600.0)
        b.merge(listOf(e, keep), 0, all)
        b.merge(listOf(keep), 6 * hour, all) // research:a passed and was forgotten by the game
        b.dismiss(key(keep))
        val back = CalendarBook(st)
        assertEquals("the passed entry is still waiting", listOf("research:a"), back.visible().map { it.id })
        back.merge(listOf(keep), 7 * hour, all)
        assertEquals("the dismissed one stays dismissed", listOf("research:a"), back.visible().map { it.id })
        back.dismiss(key(e))
        assertTrue(CalendarBook(st).visible().isEmpty())
    }

    @Test
    fun aDamagedSavedBookStartsEmptyAndAFailingStoreDoesNotBreakIt() {
        val st = MemoryStore().also { it.saveState(CalendarBook.STATE, "{ not json") }
        assertTrue(CalendarBook(st).visible().isEmpty())
        val broken = object : Store by MemoryStore() {
            override fun saveState(name: String, json: String) = throw IllegalStateException("disk full")
        }
        val b = CalendarBook(broken)
        assertTrue(b.merge(listOf(entry("x", 5.0)), 0, all))
        assertEquals(1, b.visible().size)
    }

    @Test
    fun theScreenIsToldWhenSomethingChanges() {
        var calls = 0
        val b = CalendarBook(null) { calls++ }
        val e = entry("x", 5.0)
        b.merge(listOf(e), 0, all)
        b.merge(listOf(e), 1, all) // nothing changed
        b.dismiss(key(e))
        assertEquals(2, calls)
    }

    // ---- with the runner ----

    private val set = IntervalSet(
        Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY || it == Check.CALENDAR },
    )

    @Test
    fun aFinishedResearchEntryStaysInTheRunnersCalendarUntilDismissed() {
        val s = Setup()
        s.runner.step(set)
        val done = s.runner.calendar.first { it.id == "research:a" }
        s.game.research = Game.research(listOf("x", "a"), null, 0.0, 0.0)
        s.game.etag = 2
        s.advance(11 * hour) // past day 12010
        s.runner.step(set)
        assertTrue("still listed after it finished and the game forgot it", s.runner.calendar.any { it.id == "research:a" })
        assertTrue(s.runner.book.dismiss(CalendarBook.keyOf(done)))
        s.advance(61_000)
        s.runner.step(set)
        assertFalse(s.runner.calendar.any { it.id == "research:a" })
    }
}
