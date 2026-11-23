package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L

    private fun alert(key: String, topic: String, kind: String, priority: Priority, title: String, text: String, ms: Long) =
        Alert(kind, priority, title, text, 1.0, ms, key, "/x", topic)

    private fun filled(): MemoryStore = MemoryStore().also { s ->
        s.saveAlert(alert("1", "Research", "research_finished", Priority.NORMAL, "Research finished", "Alpha Drive finished.", now - 5 * day), now - 5 * day)
        s.saveAlert(alert("2", "Combat", "incoming_fleet", Priority.URGENT, "Incoming fleet", "Rival Co is sending 2 Cruiser to our Ganymede base.", now - 3 * day), now - 3 * day)
        s.saveAlert(alert("3", "Chat", "chat_global", Priority.NORMAL, "Global chat: Rival Co", "100% sure it_works", now - 2 * day), now - 2 * day)
        s.saveAlert(alert("4", "Craft", "craft_failed", Priority.URGENT, "Craft failed", "Coyote-1 failed!", now - day), now - day)
        s.saveAlert(alert("5", "Craft", "craft_arrived", Priority.NORMAL, "Craft arrived", "Coyote-2 arrived at Callisto.", now), now)
    }

    @Test
    fun noFilterGivesEverythingNewestFirstAndALimitCutsTheOldest() {
        val s = filled()
        assertEquals(listOf("5", "4", "3", "2", "1"), s.search(HistoryFilter(), 10).map { it.alert.key })
        assertEquals(listOf("5", "4"), s.search(HistoryFilter(), 2).map { it.alert.key })
        assertEquals(5, s.countAlerts())
    }

    @Test
    fun aTopicFilterIgnoresCapitalLettersAndUrgentKeepsOnlyUrgentOnes() {
        val s = filled()
        assertEquals(listOf("5", "4"), s.search(HistoryFilter(topic = "craft"), 10).map { it.alert.key })
        assertEquals(listOf("4", "2"), s.search(HistoryFilter(urgentOnly = true), 10).map { it.alert.key })
        assertEquals("both together", listOf("4"), s.search(HistoryFilter(topic = "Craft", urgentOnly = true), 10).map { it.alert.key })
        assertTrue(s.search(HistoryFilter(topic = "Calendar"), 10).isEmpty())
    }

    @Test
    fun searchLooksInTheTitleTheTextAndTheKindWithoutCaringAboutCapitals() {
        val s = filled()
        assertEquals(listOf("3", "2"), s.search(HistoryFilter(query = "rival co"), 10).map { it.alert.key })
        assertEquals("in the text only", listOf("1"), s.search(HistoryFilter(query = "ALPHA"), 10).map { it.alert.key })
        assertEquals("in the kind only", listOf("4"), s.search(HistoryFilter(query = "craft_failed"), 10).map { it.alert.key })
        assertEquals("spaces around are ignored", listOf("5"), s.search(HistoryFilter(query = "  callisto "), 10).map { it.alert.key })
        assertTrue(s.search(HistoryFilter(query = "nothing like this"), 10).isEmpty())
        assertEquals("a blank query means no search", 5, s.search(HistoryFilter(query = "   "), 10).size)
    }

    @Test
    fun percentAndUnderscoreAreMatchedAsTheLettersTheyAre() {
        val s = filled()
        assertEquals(listOf("3"), s.search(HistoryFilter(query = "100%"), 10).map { it.alert.key })
        assertEquals(listOf("3"), s.search(HistoryFilter(query = "it_works"), 10).map { it.alert.key })
        assertTrue("an underscore is not a wildcard", s.search(HistoryFilter(query = "it?works"), 10).isEmpty())
    }

    @Test
    fun allThreePartsCombine() {
        val s = filled()
        assertEquals(listOf("2"), s.search(HistoryFilter(topic = "Combat", urgentOnly = true, query = "ganymede"), 10).map { it.alert.key })
        assertTrue(s.search(HistoryFilter(topic = "Chat", urgentOnly = true), 10).isEmpty())
    }

    @Test
    fun theKeepDaysSettingIsClampedAndRemovesOnlyAlertsSavedBeforeTheCutoff() {
        assertEquals(7, HistoryPolicy.clampDays(1))
        assertEquals(90, HistoryPolicy.clampDays(1000))
        assertEquals(30, HistoryPolicy.clampDays(30))
        assertEquals(listOf(7, 14, 30, 60, 90), HistoryPolicy.CHOICES)
        assertEquals(now - 30 * day, HistoryPolicy.cutoffMs(now, 30))
        assertEquals("a silly value still keeps a week", now - 7 * day, HistoryPolicy.cutoffMs(now, 0))

        val s = filled()
        assertEquals("nothing is older than a week", 0, s.pruneOlderThan(HistoryPolicy.cutoffMs(now, 7)))
        assertEquals(2, s.pruneOlderThan(now - 2 * day - 1)) // removes the 5-day-old and 3-day-old ones
        assertEquals(listOf("5", "4", "3"), s.search(HistoryFilter(), 10).map { it.alert.key })
    }

    @Test
    fun theTopicsTheHistoryScreenOffersMatchTheTopicsTheWatchersUse() {
        // the topics used by the alert makers in the code base
        val used = setOf("Research", "Fleets", "Industry", "Power", "Hazards", "Contracts", "Politics", "My alerts", "Company", "Combat", "Chat", "Craft", "Calendar", "Server")
        assertEquals(used, local.solwatch.app.ui.HISTORY_TOPICS.toSet())
        assertFalse(local.solwatch.app.ui.HISTORY_TOPICS.isEmpty())
    }
}
