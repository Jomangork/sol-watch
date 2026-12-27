package local.solwatch.app.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionD3Test {
    private val hour = 3_600_000L

    @Test fun amberFlagKeyAndSnoozeSurviveSavingAndOldLinesStayRed() {
        val lines = listOf(AttentionLine("lab", "Research lab idle", "x", amber = true, key = "lab_idle", snooze = true), AttentionLine("life", "Life support short", "y"))
        val back = AttentionParse.parse(AttentionParse.json(5L, lines))!!.second
        assertTrue(back[0].amber); assertTrue(back[0].snooze); assertEquals("lab_idle", back[0].id)
        assertFalse(back[1].amber); assertEquals("life|Life support short", back[1].id)
        val old = AttentionParse.parse("""{"at":1,"lines":[{"g":"gap","t":"t","x":"x"}]}""")!!.second.single()
        assertFalse("a card saved before d3 is all red", old.amber)
    }

    @Test fun theBoardKeepsAmberOffTheRedListAndForgetsADismissalOnceTheProblemClears() {
        val store = MemoryStore()
        val b = AttentionBoard(store)
        b.set("lab", listOf(AttentionLine("lab", "Research lab idle", "x", amber = true, key = "lab_idle")), 1_000L)
        b.set("life", listOf(AttentionLine("life", "Life support short", "y")), 1_000L)
        assertEquals(listOf("Life support short"), b.redLines().map { it.title })
        assertEquals(2, b.lines().size)
        store.saveState(AttentionDismissals.STATE, AttentionDismissals.json(mapOf("lab_idle" to 0L, "other" to 0L)))
        b.set("lab", listOf(AttentionLine("lab", "Research lab idle", "x2", amber = true, key = "lab_idle")), 2_000L)
        assertTrue("still there: kept; a key no line has: dropped", AttentionDismissals.parse(store.loadState(AttentionDismissals.STATE)).keys == setOf("lab_idle"))
        b.set("lab", emptyList(), 3_000L)
        assertTrue("research started: forgotten", AttentionDismissals.parse(store.loadState(AttentionDismissals.STATE)).isEmpty())
    }

    @Test fun dismissHidesUntilClearOrUntilTheSnoozeEnds() {
        val D = AttentionDismissals
        var m = D.dismiss(emptyMap(), "a", 0L)
        m = D.dismiss(m, "b", 10_000L)
        assertTrue(D.hidden(m, "a", 999_999_999L))
        assertTrue(D.hidden(m, "b", 9_999L)); assertFalse(D.hidden(m, "b", 10_000L))
        assertFalse(D.hidden(m, "c", 0L))
        assertFalse(D.hidden(D.restore(m, "a"), "a", 0L))
        assertEquals(m, D.parse(D.json(m)))
    }

    @Test fun theLabOnlyShowsAfterTwelveHoursIdleAndGoesWhenResearchRuns() {
        val s = AttentionSources
        var since = s.labIdleSince(null, true, 1_000L)
        assertEquals(1_000L, since)
        assertEquals("kept while idle", 1_000L, s.labIdleSince(since, true, 5_000L))
        assertTrue(s.labIdle(since, 1_000L + 11 * hour).isEmpty())
        val line = s.labIdle(since, 1_000L + 13 * hour).single()
        assertTrue(line.amber); assertTrue(line.snooze); assertEquals("lab_idle", line.id)
        assertEquals(null, s.labIdleSince(since, false, 9_000L))
        assertTrue(s.labIdle(null, 1L).isEmpty())
    }

    @Test fun aPausedStandingLaunchIsARedLineAndOnlyWhilePaused() {
        val w = StandingLaunchWatcher()
        val items = listOf(StandingLaunch(104, "Goods to LEO", "arkhangelsk", 1.0, 3, true), StandingLaunch(103, "Goods to LEO", "pilbara", 1.0, 0, false))
        val l = w.attentionLines(items) { it.replaceFirstChar { c -> c.uppercase() } }.single()
        assertFalse(l.amber); assertEquals("standing:104", l.id); assertTrue(l.title, l.title.contains("Arkhangelsk"))
        assertTrue(w.attentionLines(items.map { it.copy(paused = false) }) { it }.isEmpty())
    }

    @Test fun capsulesAreRedAndOnlySafeModeWeSetIsAmber() {
        val body = """{"missions":[],"losses":[],"safeMode":[{"missionId":7,"eventId":null},{"missionId":8,"eventId":99}],"capsules":[{"id":5,"crew":3}]}"""
        val data = CraftParse.parse(body)
        val l = CraftWatcher.attentionLines(data, mapOf(7L to "Packed Lunch 7", 8L to "Packed Lunch 8"))
        val caps = l.single { it.group == "capsules" }
        assertFalse(caps.amber); assertEquals("capsule:5", caps.id)
        val safe = l.single { it.group == "safe" }
        assertTrue(safe.amber); assertEquals("safe:7", safe.id); assertTrue(safe.title.contains("Packed Lunch 7"))
        assertEquals("a hazard's safe mode is not listed", 1, l.count { it.group == "safe" })
    }
}
