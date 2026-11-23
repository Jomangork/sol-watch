package local.solwatch.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.solwatch.app.watch.Alert
import local.solwatch.app.watch.HistoryFilter
import local.solwatch.app.watch.HistoryPolicy
import local.solwatch.app.watch.Priority
import local.solwatch.app.watch.SqliteStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The history filter, search and keep-days pruning on the REAL SQLite store (the SQL must behave like the memory store). */
@RunWith(AndroidJUnit4::class)
class SqliteHistoryTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "history-test.db"
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private lateinit var store: SqliteStore

    private fun alert(key: String, topic: String, kind: String, p: Priority, title: String, text: String, ms: Long) =
        Alert(kind, p, title, text, 1.0, ms, key, "/x", topic)

    @Before fun open() {
        ctx.deleteDatabase(name)
        store = SqliteStore(ctx, name)
        store.saveAlert(alert("1", "Research", "research_finished", Priority.NORMAL, "Research finished", "Alpha Drive finished.", now - 5 * day), now - 5 * day)
        store.saveAlert(alert("2", "Combat", "incoming_fleet", Priority.URGENT, "Incoming fleet", "Rival Co is sending 2 Cruiser.", now - 3 * day), now - 3 * day)
        store.saveAlert(alert("3", "Chat", "chat_global", Priority.NORMAL, "Global chat: Rival Co", "100% sure it_works", now - 2 * day), now - 2 * day)
        store.saveAlert(alert("4", "Craft", "craft_failed", Priority.URGENT, "Craft failed", "Coyote-1 failed!", now - day), now - day)
        store.saveAlert(alert("5", "Craft", "craft_arrived", Priority.NORMAL, "Craft arrived", "Coyote-2 'quoted' arrived.", now), now)
    }

    @After fun close() {
        store.close()
        ctx.deleteDatabase(name)
    }

    private fun keys(f: HistoryFilter, limit: Int = 10) = store.search(f, limit).map { it.alert.key }

    @Test fun filtersAndSearchGiveTheSameAnswersAsTheMemoryStore() {
        assertEquals(listOf("5", "4", "3", "2", "1"), keys(HistoryFilter()))
        assertEquals(listOf("5", "4"), keys(HistoryFilter(), 2))
        assertEquals(listOf("5", "4"), keys(HistoryFilter(topic = "craft")))
        assertEquals(listOf("4", "2"), keys(HistoryFilter(urgentOnly = true)))
        assertEquals(listOf("4"), keys(HistoryFilter(topic = "Craft", urgentOnly = true)))
        assertEquals(listOf("3", "2"), keys(HistoryFilter(query = "rival co")))
        assertEquals(listOf("1"), keys(HistoryFilter(query = "ALPHA")))
        assertEquals(listOf("4"), keys(HistoryFilter(query = "craft_failed")))
        assertEquals(listOf("3"), keys(HistoryFilter(query = "100%")))
        assertEquals(listOf("3"), keys(HistoryFilter(query = "it_works")))
        assertTrue("underscore is not a wildcard", keys(HistoryFilter(query = "it?works")).isEmpty())
        assertEquals("a quote in the text and the search is harmless", listOf("5"), keys(HistoryFilter(query = "'quoted'")))
        assertTrue("an injection attempt just finds nothing", keys(HistoryFilter(query = "x'; DROP TABLE alerts; --")).isEmpty())
        assertEquals(5, store.countAlerts())
    }

    @Test fun keepDaysRemovesOnlyOldRows() {
        assertEquals(0, store.pruneOlderThan(HistoryPolicy.cutoffMs(now, 7)))
        assertEquals(2, store.pruneOlderThan(now - 2 * day - 1))
        assertEquals(listOf("5", "4", "3"), keys(HistoryFilter()))
        assertEquals(3, store.countAlerts())
    }
}
