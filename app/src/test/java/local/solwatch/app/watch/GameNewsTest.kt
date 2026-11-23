package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class GameNewsTest {
    private val now = 1_800_000_000_000L

    @Test
    fun the_rules_version_is_read_from_a_reference_reply() {
        assertEquals("abc", RulesParse.version("{\"rulesVersion\":\"abc\",\"families\":[]}"))
        assertNull(RulesParse.version("{\"families\":[]}"))
    }

    @Test
    fun a_changed_version_is_a_game_update_but_the_first_look_is_silent() {
        val w = GameVersionWatcher()
        assertTrue(w.update("v1", now).isEmpty())
        assertTrue(w.update("v1", now + 1000).isEmpty())
        assertFalse(w.changedFrom("v1"))
        assertTrue(w.changedFrom("v2"))
        val out = w.update("v2", now + 2000)
        assertEquals(listOf("game_update"), out.map { it.kind })
        assertEquals("Server", out[0].topic)
        assertTrue(w.update("v2", now + 3000).isEmpty()) // once
        assertTrue(w.update(null, now).isEmpty())          // a bad read says nothing
    }

    @Test
    fun the_version_survives_a_restart_so_an_update_while_the_app_was_off_is_still_announced() {
        val w = GameVersionWatcher(); w.update("v1", now)
        val again = GameVersionWatcher.restore(w.snapshotJson())
        assertEquals(1, again.update("v2", now + 1000).size)
        assertTrue(GameVersionWatcher.restore("{ not json").update("v9", now).isEmpty()) // damaged state = first look
    }

    @Test
    fun new_places_are_announced_in_one_alert_after_the_first_look() {
        val w = NewPlacesWatcher()
        assertTrue(w.update(mapOf("earth" to "Earth", "moon" to "Moon"), now).isEmpty())
        assertTrue(w.update(mapOf("earth" to "Earth", "moon" to "Moon"), now + 1000).isEmpty())
        val out = w.update(mapOf("earth" to "Earth", "moon" to "Moon", "ceres/a" to "Ceres north", "vesta" to ""), now + 2000)
        assertEquals(listOf("new_places"), out.map { it.kind })
        assertEquals("2 new places in the game", out[0].title)
        assertTrue(out[0].text, out[0].text.contains("Ceres north") && out[0].text.contains("Vesta"))
        assertTrue(w.update(mapOf("earth" to "Earth", "moon" to "Moon", "ceres/a" to "Ceres north", "vesta" to ""), now + 3000).isEmpty())
    }

    @Test
    fun an_empty_places_list_is_a_bad_read_not_a_change() {
        val w = NewPlacesWatcher()
        w.update(mapOf("earth" to "Earth"), now)
        assertTrue(w.update(emptyMap(), now + 1000).isEmpty())
        assertTrue(w.update(mapOf("earth" to "Earth"), now + 2000).isEmpty())
    }

    @Test
    fun places_survive_a_restart() {
        val w = NewPlacesWatcher(); w.update(mapOf("earth" to "Earth"), now)
        val again = NewPlacesWatcher.restore(w.snapshotJson())
        assertEquals(1, again.update(mapOf("earth" to "Earth", "mars" to "Mars"), now + 1000).size)
        assertTrue(NewPlacesWatcher.restore("{ not json").update(mapOf("x" to "X"), now).isEmpty())
    }

    @Test
    fun the_real_saved_index_has_a_version() {
        val f = File("../../prototype/samples/reference_index.json")
        assumeTrue("saved samples not on this PC", f.exists())
        assertTrue(RulesParse.version(f.readText())!!.isNotEmpty())
    }
}
