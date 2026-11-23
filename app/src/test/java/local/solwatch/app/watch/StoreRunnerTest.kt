package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Game
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreRunnerTest {
    private val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY })

    private fun alert(key: String, ms: Long) =
        Alert("k", Priority.NORMAL, "t", "x", 1.0, ms, key, "/research", "Research")

    private fun finish(s: Setup) {
        s.game.research = Game.research(listOf("x", "a"), null, 0.0, 0.0)
        s.game.etag = 2
    }

    private fun restart(s: Setup, store: Store) = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, store)

    @Test
    fun alertsGoToTheHistoryNewestFirstAndOnlyOncePerKey() {
        val st = MemoryStore()
        assertTrue(st.saveAlert(alert("a", 100), 1))
        assertTrue(st.saveAlert(alert("b", 200), 2))
        assertTrue("same key is not stored twice", !st.saveAlert(alert("a", 300), 3))
        assertEquals(listOf("b", "a"), st.recentAlerts(10).map { it.alert.key })
        assertEquals(1, st.prune(1))
        assertEquals(listOf("b"), st.recentAlerts(10).map { it.alert.key })
    }

    @Test
    fun aRunnerWritesItsAlertsAndStateToTheStore() {
        val st = MemoryStore()
        val s = Setup(store = st)
        s.runner.step(set)
        assertNotNull("state saved after the first step", st.loadState("research"))
        finish(s)
        s.advance(61_000)
        s.runner.step(set)
        assertEquals(listOf("research_idle"), st.recentAlerts(10).map { it.alert.kind })
    }

    @Test
    fun aRestartRemembersWhatItSawSoNothingIsRepeatedAndNothingIsMissed() {
        val st = MemoryStore()
        val s = Setup(store = st)
        s.runner.step(set) // baseline: Alpha running
        // the app is closed; Alpha finishes while it is off
        finish(s)
        s.advance(5 * 60_000L)
        val back = restart(s, st)
        val caught = back.step(set).alerts
        assertEquals("the finish while off is announced once, not swallowed", listOf("research_idle"), caught.map { it.kind })
        s.advance(61_000)
        assertTrue("and not again", restart(s, st).step(set).alerts.isEmpty())
    }

    @Test
    fun withoutAStoreARestartStartsFreshAndSilent() {
        val s = Setup()
        s.runner.step(set)
        finish(s)
        s.advance(61_000)
        assertTrue(Runner(s.rig.api, s.rig.time, { s.rig.time.now }).step(set).alerts.isEmpty())
    }

    @Test
    fun aDamagedSavedStateIsIgnoredAndTheAppStillStarts() {
        val st = MemoryStore()
        st.saveState("research", "{ this is not json")
        val s = Setup(store = st)
        val step = s.runner.step(set)
        assertTrue(step.alerts.isEmpty())
        assertNull(step.storeError)
        assertNotNull("a good state replaces the damaged one", st.loadState("research")?.takeIf { it.startsWith("{\"seeded\"") || it.contains("seeded") })
    }

    @Test
    fun aFailingStoreNeverStopsAlertsFromBeingReturned() {
        val broken = object : Store {
            override fun saveAlert(alert: Alert, savedAtMs: Long): Boolean = throw IllegalStateException("disk full")
            override fun recentAlerts(limit: Int) = emptyList<StoredAlert>()
            override fun prune(keep: Int) = 0
            override fun loadState(name: String): String? = null
            override fun saveState(name: String, json: String) = throw IllegalStateException("disk full")
        }
        val s = Setup(store = broken)
        s.runner.step(set)
        finish(s)
        s.advance(61_000)
        val step = s.runner.step(set)
        assertEquals(listOf("research_idle"), step.alerts.map { it.kind })
        assertEquals("IllegalStateException", step.storeError)
    }

    @Test
    fun theStateIsOnlyWrittenWhenItChanged() {
        var writes = 0
        val st = object : Store by MemoryStore() {
            val inner = MemoryStore()
            override fun saveState(name: String, json: String) { writes++; inner.saveState(name, json) }
        }
        val s = Setup(store = st)
        s.runner.step(set)
        val afterFirst = writes
        s.advance(10_000)
        s.runner.step(set) // nothing due, nothing changed
        assertEquals(afterFirst, writes)
    }
}
