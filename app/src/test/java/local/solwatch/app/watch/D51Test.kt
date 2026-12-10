package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** d32: one countdown ladder, Earth's policies, the Terraforming card hidden once. */
class D51Test {
    private val clock = GameClock(1790724770179L, 10957.5, 24.0)

    @Test fun ladderMarks() {
        assertEquals(listOf(72, 24, 12, 6, 1), CountdownWatcher.DEFAULT_MARKS)
    }

    @Test fun oldCountdownStateCarriesOver() {
        // saved before d32 (no marks in it): the Earth fight had its 48 h mark handled (old index 1)
        val old = """{"earth@12611.000":1,"moon@12700.000":-1,"late@12620.000":4}"""
        val w = CountdownWatcher.restore(old)
        val json = org.json.JSONObject(w.snapshotJson())
        assertEquals(0, json.getInt("earth@12611.000"))  // new 72 h handled; the 24 h warning still comes
        assertEquals(-1, json.getInt("moon@12700.000"))
        assertEquals(3, json.getInt("late@12620.000"))   // old 4 h handled -> new 6 h handled, the 1 h still comes
        assertEquals("72,24,12,6,1", json.getString("_marks"))
        // a d32 state comes back as it was
        val again = org.json.JSONObject(CountdownWatcher.restore(w.snapshotJson()).snapshotJson())
        assertEquals(0, again.getInt("earth@12611.000"))
    }

    private fun factions(vararg p: Pair<String, Double>) = """{"government":{"nextSessionDay":13879.5,"policies":[${p.joinToString(",") { """{"id":"${it.first}","day":${it.second}}""" }}]}}"""

    @Test fun policiesPassAndLapse() {
        val w = PolicyWatcher()
        val t0 = clock.realMsFor(12607.0)
        assertTrue(w.update(factions("private_contracting" to 11977.5, "asteroid_rights" to 12341.5), clock, t0).isEmpty()) // first look: silent
        val passed = w.update(factions("private_contracting" to 11977.5, "asteroid_rights" to 12341.5, "defense_levy" to 12610.0), clock, t0 + 3_600_000L)
        assertEquals(listOf("Earth policy passed: Defense Levy"), passed.map { it.title })
        val r = PolicyWatcher.restore(w.snapshotJson())
        val lapsed = r.update(factions("asteroid_rights" to 12341.5, "defense_levy" to 12610.0, "free_trade_zone" to 12620.0), clock, t0 + 20 * 3_600_000L)
        assertEquals(setOf("policy_started", "policy_ended"), lapsed.map { it.kind }.toSet())
        val v = r.view()
        assertEquals(listOf("Asteroid Rights", "Defense Levy", "Free Trade Zone"), v.inForce.map { it.name })
        assertEquals(listOf("Private Contracting"), v.ended.map { it.name })
        assertEquals(clock.realMsFor(13879.5), v.nextSessionMs)
        assertEquals(v, PolicyWatcher.viewOf(r.snapshotJson()))
    }

    @Test fun terraformHiddenOnce() {
        val old = """{"order":["next","needs","terraform","research"],"hidden":[],"projectsUnder":true}"""
        val l = DashLayout.parse(old)
        assertTrue("terraform" in l.hidden)
        // shown again by the user: stays shown
        val shown = DashLayout.parse(DashLayout.json(l.copy(hidden = l.hidden - "terraform")))
        assertFalse("terraform" in shown.hidden)
        assertTrue("terraform" in DashLayout.default().hidden)
    }
}
