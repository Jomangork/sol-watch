package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun stored(title: String, atMs: Long, topic: String = "Research", id: Long = atMs) =
        StoredAlert(id, Alert("k", Priority.NORMAL, title, "text of $title", 1.0, atMs, "key$id", "/x", topic), atMs)

    private fun entry(id: String, title: String, atMs: Long) = CalendarEntry(id, 1.0, atMs, "ours", title, "sub of $title", false, "", "")

    @Test
    fun pastAlertsAndUpcomingEntriesAreMergedOldestFirstInsideTheWindow() {
        val rows = Timeline.build(
            now,
            alerts = listOf(stored("recent", now - 1 * hour), stored("older", now - 20 * hour), stored("too old", now - 25 * hour)),
            entries = listOf(entry("research:x", "soon", now + 2 * hour), entry("landing_rules", "far", now + 30 * hour)),
        )
        assertEquals(listOf("older", "recent", "soon"), rows.map { it.title })
        assertEquals(listOf(true, true, false), rows.map { it.past })
        assertEquals(listOf("alert", "alert", "calendar"), rows.map { it.source })
    }

    @Test
    fun aCalendarRowCarriesItsKeySoTheScreenCanOpenItsCard() {
        val e = entry("research:a", "Research done", now + hour)
        val rows = Timeline.build(now, listOf(stored("old", now - hour)), listOf(e))
        assertEquals(CalendarBook.keyOf(e), rows.single { it.source == "calendar" }.key)
        assertEquals(null, rows.single { it.source == "alert" }.key)
    }

    @Test
    fun chatIsLeftOutUnlessAskedFor() {
        val alerts = listOf(stored("chat line", now - hour, topic = "Chat"), stored("research", now - 2 * hour))
        assertEquals(listOf("research"), Timeline.build(now, alerts, emptyList()).map { it.title })
        assertEquals(2, Timeline.build(now, alerts, emptyList(), includeChat = true).size)
    }

    @Test
    fun aCalendarEntryThatHasPassedIsNotShownAgainBecauseItsAlertIsInThePast() {
        val rows = Timeline.build(now, listOf(stored("Research finished", now - hour)), listOf(entry("research:x", "Research done", now - hour)))
        assertEquals(listOf("Research finished"), rows.map { it.title })
    }

    @Test
    fun theEdgesOfTheWindowAreInclusiveForThePastAndAheadIsExclusiveOfNow() {
        val rows = Timeline.build(
            now,
            alerts = listOf(stored("edge past", now - Timeline.WINDOW_MS), stored("right now", now)),
            entries = listOf(entry("a", "at now", now), entry("b", "edge ahead", now + Timeline.WINDOW_MS)),
        )
        assertEquals(listOf("edge past", "right now", "edge ahead"), rows.map { it.title })
    }

    @Test
    fun entriesGetTheTopicWordsTheHistoryUses() {
        val rows = Timeline.build(
            now, emptyList(),
            listOf(entry("research:t", "r", now + hour), entry("shipRefit:1", "s", now + 2 * hour), entry("build:habitat:x", "b", now + 3 * hour), entry("landing_rules", "l", now + 4 * hour)),
        )
        assertEquals(listOf("Research", "Fleets", "Company", "Calendar"), rows.map { it.topic })
        assertTrue(rows.none { it.past })
        assertFalse(Timeline.build(now, emptyList(), emptyList()).isNotEmpty())
    }

    @Test
    fun forecastsInsideTheNext24HoursJoinTheAheadHalfAndOthersAreLeftOut() {
        val rows = Timeline.build(
            now, emptyList(), listOf(entry("research:x", "Research done", now + 5 * hour)),
            forecasts = listOf(Forecast(now + 3 * hour, "Storage full at Lapland", "d"), Forecast(now + 40 * hour, "far", "d"), Forecast(now - hour, "gone", "d")),
        )
        assertEquals(listOf("Storage full at Lapland", "Research done"), rows.map { it.title })
        assertEquals(listOf("forecast", "calendar"), rows.map { it.source })
        assertEquals("Industry", rows[0].topic)
    }
}
