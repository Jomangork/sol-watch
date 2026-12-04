package local.solwatch.app.watch

import local.solwatch.app.ui.glanceLines
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d14: a used break-in try is noted quietly with the time the next one is back (one game day later); the tries-back alert is Gentle. */
class D14Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)
    private fun at(day: Double) = clock.realMsFor(day)
    private fun tries(n: Int) = BreakIns(listOf("a"), emptyList(), n, 6, 5)

    @Test
    fun usingATryGivesAQuietNoteAndRemembersWhenItIsBack() {
        val store = MemoryStore()
        val w = BreakInWatch(store)
        assertTrue(w.update(tries(1), clock, at(12519.07)).isEmpty()) // first look: remembers only
        val used = w.update(tries(0), clock, at(12519.11)).single()
        assertEquals("breakin_used", used.kind)
        assertEquals(Priority.LOW, used.priority)
        assertTrue(used.text, used.text.contains("0 left") && used.text.contains("Next try about"))
        assertEquals(12520.11, w.nextTryDay!!, 1e-9)
        assertEquals(12520.11, BreakInWatch(store).nextTryDay!!, 1e-9) // survives a restart
        val back = w.update(tries(1), clock, at(12520.12)).single()
        assertEquals("breakin_tries", back.kind)
        assertNull(w.nextTryDay)
    }

    @Test
    fun aTryUsedWhileOthersRemainSaysHowManyAndSetsNoReturnTime() {
        val w = BreakInWatch()
        w.update(tries(3), clock, at(12519.0))
        val used = w.update(tries(2), clock, at(12519.1)).single()
        assertTrue(used.text, used.text.contains("2 left") && !used.text.contains("Next try"))
        assertNull(w.nextTryDay)
    }

    @Test
    fun theCardShowsHowLongUntilTheNextTry() {
        val json = GlanceD7.json(null, null, tries(0), emptyList(), 0L, 12520.11)
        val lines = glanceLines(json, 12519.60)
        assertTrue(lines.toString(), lines.any { it.startsWith("Next break-in try in about") })
        assertTrue(lines.any { it == "Break-in tries left: 0" })
        assertTrue(glanceLines(json, 12520.50).none { it.startsWith("Next break-in try") }) // already back
        assertTrue(glanceLines(GlanceD7.json(null, null, tries(1), emptyList(), 0L), 12519.0).none { it.startsWith("Next break-in try") })
        assertNotNull(JSONObject(json).optDouble("nextTryDay"))
    }

    @Test
    fun theLevelsAreSilentForUsedAndGentleForBack() {
        assertEquals(NotifyLevel.SILENT, AlertKinds.defaultLevel("breakin_used"))
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("breakin_tries"))
    }
}
