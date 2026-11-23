package local.solwatch.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.solwatch.app.watch.CalendarBook
import local.solwatch.app.watch.CalendarEntry
import local.solwatch.app.watch.CalendarSource
import local.solwatch.app.watch.SqliteStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The calendar book on real SQLite: an entry whose time passed stays and a dismissal survives closing the database. */
@RunWith(AndroidJUnit4::class)
class CalendarBookDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val all = CalendarSource.values().toSet()
    private fun entry(id: String, atMs: Long, title: String) =
        CalendarEntry(id, atMs / 3_600_000.0, atMs, "ours", title, "sub with 'quotes'", false, "about text", "Company check")

    @Test
    fun passedEntriesStayAndDismissalsSurviveReopening() {
        ctx.deleteDatabase("book-test.db")
        val now = System.currentTimeMillis()
        val e = entry("research:a", now + 3_600_000, "Research done: Alpha")
        var store = SqliteStore(ctx, "book-test.db")
        CalendarBook(store).merge(listOf(e), now, all)
        store.close()

        store = SqliteStore(ctx, "book-test.db")
        val later = CalendarBook(store)
        later.merge(emptyList(), now + 2 * 3_600_000, all) // an hour after its time; the game forgot it
        assertEquals(listOf(e), later.visible())
        later.dismiss(CalendarBook.keyOf(e))
        store.close()

        store = SqliteStore(ctx, "book-test.db")
        assertTrue(CalendarBook(store).visible().isEmpty())
        store.close()
        ctx.deleteDatabase("book-test.db")
    }

    /**
     * Only when run with `-e seed true`: puts one passed and one upcoming entry into the app's REAL calendar so the
     * screen can be looked at by hand. Run it again with `-e seed clear` to remove them.
     */
    @Test
    fun seedTheRealCalendarForALookAtTheScreen() {
        val mode = InstrumentationRegistry.getArguments().getString("seed")
        assumeTrue("not seeding", mode == "true" || mode == "clear")
        val store = SqliteStore(ctx)
        val now = System.currentTimeMillis()
        val past = entry("seed:past", now - 2 * 3_600_000, "TEST: Ready: Level 12 of the habitat")
        val future = entry("seed:future", now + 5 * 3_600_000, "TEST: Research done: Alpha Drive")
        val book = CalendarBook(store)
        if (mode == "true") {
            book.merge(listOf(future, past), now - 3 * 3_600_000, all) // both first seen while still ahead
            book.merge(emptyList(), now, setOf())
        } else {
            book.visible().filter { it.id.startsWith("seed:") }.forEach { book.dismiss(CalendarBook.keyOf(it)) }
            book.merge(emptyList(), now + 100 * 3_600_000, all)
        }
        store.close()
    }
}
