package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ReminderBookTest {
    private val min = 60_000L
    private fun entry(id: String, at: Long) = CalendarEntry(id, 100.0, at, "ours", "Ready: Level 6 of our warehouse", "at our outpost", false, "", "Company check")
    private fun key(e: CalendarEntry) = CalendarBook.keyOf(e)

    @Test
    fun fires_once_when_the_chosen_time_before_is_reached() {
        val book = ReminderBook()
        val e = entry("build:a", 10_000 * min)
        book.set(key(e), 60)
        assertTrue(book.check(listOf(e), 10_000 * min - 90 * min).isEmpty())            // 90 min left: not yet
        val first = book.check(listOf(e), 10_000 * min - 59 * min)                      // 59 min left: due
        assertEquals(1, first.size)
        assertEquals("calendar_reminder", first[0].kind)
        assertEquals("Calendar", first[0].topic)
        assertTrue(first[0].text, first[0].text.contains("59 min"))
        assertTrue(book.check(listOf(e), 10_000 * min - 30 * min).isEmpty())           // once only
    }

    @Test
    fun nothing_without_a_choice_and_nothing_after_the_time_has_passed() {
        val book = ReminderBook()
        val e = entry("build:a", 10_000 * min)
        assertTrue(book.check(listOf(e), 10_000 * min - 5 * min).isEmpty())            // no reminder set
        book.set(key(e), 15)
        assertTrue(book.check(listOf(e), 10_000 * min + 5 * min).isEmpty())            // already happened: no late reminder
    }

    @Test
    fun choosing_again_or_off_resets_it() {
        val book = ReminderBook()
        val e = entry("build:a", 10_000 * min)
        book.set(key(e), 60)
        assertEquals(1, book.check(listOf(e), 10_000 * min - 30 * min).size)
        book.set(key(e), 15) // choose again: can fire again
        assertEquals(1, book.check(listOf(e), 10_000 * min - 10 * min).size)
        book.set(key(e), 0)
        assertEquals(0, book.minutesFor(key(e)))
        assertTrue(book.check(listOf(e), 10_000 * min - 5 * min).isEmpty())
    }

    @Test
    fun next_due_is_the_earliest_unfired_reminder() {
        val book = ReminderBook()
        val a = entry("a", 10_000 * min); val b = entry("b", 20_000 * min)
        assertNull(book.nextDueMs(listOf(a, b)))
        book.set(key(a), 60); book.set(key(b), 1440)
        assertEquals(10_000 * min - 60 * min, book.nextDueMs(listOf(a, b)))
        book.check(listOf(a, b), 10_000 * min - 30 * min) // a fires
        assertEquals(20_000 * min - 1440 * min, book.nextDueMs(listOf(a, b)))
    }

    @Test
    fun choices_and_fired_state_survive_a_restart() {
        val st = MemoryStore()
        val e = entry("a", 10_000 * min)
        val one = ReminderBook(st)
        one.set(key(e), 60)
        one.check(listOf(e), 10_000 * min - 30 * min)
        val two = ReminderBook(st)
        assertEquals(60, two.minutesFor(key(e)))
        assertTrue(two.check(listOf(e), 10_000 * min - 20 * min).isEmpty()) // already fired: not again
    }

    @Test
    fun an_entry_that_moves_asks_again() {
        val book = ReminderBook()
        val e = entry("a", 10_000 * min)
        book.set(key(e), 60)
        val moved = e.copy(day = 105.0, atMs = 12_000 * min)
        assertEquals(0, book.minutesFor(key(moved)))
    }

    @Test
    fun a_damaged_saved_state_is_ignored() {
        val st = MemoryStore().also { it.saveState(ReminderBook.STATE, "{ not json") }
        assertEquals(0, ReminderBook(st).minutesFor("x"))
    }

    @Test
    fun labels_and_spans_are_plain_words() {
        assertEquals("Off", ReminderBook.label(0))
        assertEquals("15 min before", ReminderBook.label(15))
        assertEquals("3 h before", ReminderBook.label(180))
        assertEquals("3 d before", ReminderBook.label(4320))
        assertEquals("under a minute", TimeSpan.words(10_000))
        assertEquals("45 min", TimeSpan.words(45 * min))
        assertEquals("2 h", TimeSpan.words(120 * min))
        assertEquals("1 d 3 h", TimeSpan.words((27 * 60) * min))
    }

    @Test
    fun month_grid_lines_up_the_first_day_and_counts_the_days() {
        val utc = TimeZone.getTimeZone("UTC")
        val now = Calendar.getInstance(utc).apply { clear(); set(2026, Calendar.NOVEMBER, 20, 12, 0) }.timeInMillis
        val cells = MonthGrid.cells(now, 0, utc, Calendar.MONDAY)
        // 1 Nov 2026 is a Sunday: six blanks with Monday first, then 30 days
        assertEquals(6, cells.takeWhile { it == null }.size)
        assertEquals(30, cells.count { it != null })
        assertEquals(MonthGrid.dayStart(now, utc) - 19 * 86_400_000L, cells.first { it != null })
        // the next month: December 2026 starts on a Tuesday (one blank), 31 days
        val dec = MonthGrid.cells(now, 1, utc, Calendar.MONDAY)
        assertEquals(1, dec.takeWhile { it == null }.size)
        assertEquals(31, dec.count { it != null })
    }

    @Test
    fun entries_are_grouped_by_local_day() {
        val utc = TimeZone.getTimeZone("UTC")
        val day = MonthGrid.dayStart(1_800_000_000_000L, utc)
        val list = listOf(entry("a", day + 1000), entry("b", day + 5 * 3_600_000L), entry("c", day + 25 * 3_600_000L))
        val by = MonthGrid.byDay(list, utc)
        assertEquals(2, by[day]?.size)
        assertEquals(1, by[day + 86_400_000L]?.size)
    }
}
