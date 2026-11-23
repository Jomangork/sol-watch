package local.solwatch.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.solwatch.app.watch.Alert
import local.solwatch.app.watch.Priority
import local.solwatch.app.watch.SqliteStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real SQLite store on an Android runtime (emulator or phone). Uses its own test database, deleted after. */
@RunWith(AndroidJUnit4::class)
class SqliteStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbName = "solwatch-test.db"
    private lateinit var store: SqliteStore

    @Before fun open() {
        context.deleteDatabase(dbName)
        store = SqliteStore(context, dbName)
    }

    @After fun close() {
        store.close()
        context.deleteDatabase(dbName)
    }

    private fun alert(key: String, ms: Long, gameDay: Double = 12_000.5) =
        Alert("research_idle", Priority.LOW, "Lab idle", "text with 'quotes' and \"more\"", gameDay, ms, key, "/research", "Research")

    @Test fun alertsRoundTripNewestFirstAndOnceEach() {
        assertTrue(store.saveAlert(alert("a", 100), 1))
        assertTrue(store.saveAlert(alert("b", 200, Double.NaN), 2))
        assertFalse(store.saveAlert(alert("a", 999), 3))
        val rows = store.recentAlerts(10)
        assertEquals(listOf("b", "a"), rows.map { it.alert.key })
        assertTrue(rows[0].alert.gameDay.isNaN())
        assertEquals(alert("a", 100), rows[1].alert)
        assertEquals(1, store.prune(1))
        assertEquals(listOf("b"), store.recentAlerts(10).map { it.alert.key })
    }

    @Test fun stateIsReplacedAndSurvivesReopening() {
        assertNull(store.loadState("research"))
        store.saveState("research", "{\"v\":1}")
        store.saveState("research", "{\"v\":2}")
        store.close()
        val again = SqliteStore(context, dbName)
        assertEquals("{\"v\":2}", again.loadState("research"))
        again.close()
    }
}
