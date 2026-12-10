package local.solwatch.app.watch

import local.solwatch.app.ui.HISTORY_CHOICES
import local.solwatch.app.ui.historyFilterFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Timeline plan Step 4: one merged chip row for dated things and alerts. */
class D43Test {
    private fun entry(id: String, title: String = "t", sub: String = "") =
        CalendarEntry(id = id, day = 1.0, atMs = 1000L, kind = "k", title = title, sub = sub, major = false, about = "", source = "")
    private fun alert(topic: String, priority: Priority = Priority.NORMAL, kind: String = "k") =
        Alert(kind = kind, priority = priority, title = "T", text = "x", gameDay = 1.0, realMs = 1L, key = "x", source = "s", topic = topic)

    @Test fun everyOldCalendarTopicHasAChip() {
        (listOf(CalendarTopics.ALL) + CalendarTopics.topics).forEach { old ->
            assertEquals(if (old == "Construction") "Company" else old, TimelineTopics.fromOld(old))
            assertTrue(old, TimelineTopics.fromOld(old) in TimelineTopics.chips)
        }
    }

    @Test fun everyOldHistoryChipHasAChip() {
        HISTORY_CHOICES.forEach { old -> assertTrue(old, TimelineTopics.fromOld(old) in TimelineTopics.chips) }
        assertEquals("Company", TimelineTopics.fromOld("Company"))
        assertEquals("Company", TimelineTopics.fromOld("Construction")) // d35: the chip was renamed
        assertEquals("World", TimelineTopics.fromOld("Calendar"))
        assertEquals("All", TimelineTopics.fromOld(null))
        assertEquals("All", TimelineTopics.fromOld("nonsense"))
    }

    @Test fun buildsAndRepairsLandOnTheSameChipFromBothSources() {
        assertEquals("Company", TimelineTopics.ofEntry(entry("build:12")))
        assertEquals("Company", TimelineTopics.ofAlertTopic("Company"))
        assertEquals("Hazards", TimelineTopics.ofEntry(entry("repair:3")))
        assertEquals("Hazards", TimelineTopics.ofAlertTopic("Hazards"))
        assertTrue(TimelineTopics.alertFilter("Company", "").matches(alert("Company")))
        assertTrue(TimelineTopics.entryMatches(entry("build:12"), "Company"))
        assertTrue(TimelineTopics.entryMatches(entry("rule:x"), "World"))
        assertTrue(TimelineTopics.alertFilter("World", "").matches(alert("Calendar")))
    }

    @Test fun urgentMatchesOnlyUrgentAlerts() {
        val f = TimelineTopics.alertFilter("Urgent", "")
        assertTrue(f.matches(alert("Industry", Priority.URGENT)))
        assertFalse(f.matches(alert("Industry", Priority.NORMAL)))
        assertFalse(TimelineTopics.entryMatches(entry("research:1"), "Urgent"))
    }

    @Test fun earlierChipsGiveTheSameResultsAsHistory() {
        listOf("All", "Urgent", "Chat", "Alliance chat", "Research", "Fleets", "Industry", "Power", "Hazards", "Contracts", "Politics", "My alerts", "Combat", "Craft", "Server").forEach { c ->
            assertEquals(c, historyFilterFor(c, "q"), TimelineTopics.alertFilter(c, "q"))
        }
        assertEquals(historyFilterFor("Company", "q"), TimelineTopics.alertFilter("Company", "q"))
        assertEquals(historyFilterFor("Calendar", "q"), TimelineTopics.alertFilter("World", "q"))
    }

    @Test fun searchOnEntriesMatchesTitleAndSub() {
        val e = entry("build:1", title = "Shipyard level 4", sub = "Tros outpost")
        assertTrue(TimelineTopics.entrySearch(e, "shipyard"))
        assertTrue(TimelineTopics.entrySearch(e, " tros "))
        assertTrue(TimelineTopics.entrySearch(e, ""))
        assertFalse(TimelineTopics.entrySearch(e, "Morningstar"))
    }

    @Test fun forecastsSitUnderIndustry() {
        val f = Forecast(5L, "Steel out at Tros", "2 t left")
        assertTrue(TimelineTopics.forecastMatches(f, "Industry"))
        assertTrue(TimelineTopics.forecastMatches(f, "All"))
        assertFalse(TimelineTopics.forecastMatches(f, "Research"))
        assertTrue(TimelineTopics.forecastSearch(f, "steel"))
    }

    @Test fun alertsOnlyChips() {
        assertTrue(TimelineTopics.alertsOnly("Urgent"))
        assertTrue(TimelineTopics.alertsOnly("Chat"))
        assertFalse(TimelineTopics.alertsOnly("All"))
        assertFalse(TimelineTopics.alertsOnly("Research"))
        assertFalse(TimelineTopics.alertsOnly("Industry"))
    }
}
