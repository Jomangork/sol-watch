package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTest {
    private val now = 1_000_000_000L
    private fun entry(id: String, inMin: Long, title: String) =
        CalendarEntry(id, 0.0, now + inMin * 60_000, "ours", title, "sub", false, "", "company")

    @Test
    fun settingsDefaultToThreeItemsWithTheLogo() {
        assertEquals(WidgetSettings(3, true), WidgetSettings())
        assertEquals(WidgetSettings(3, true), WidgetSettings.fromJson(null))
        assertEquals(WidgetSettings(3, true), WidgetSettings.fromJson("junk"))
    }

    @Test
    fun settingsRoundTripAndStayInRange() {
        assertEquals(WidgetSettings(5, false), WidgetSettings.fromJson(WidgetSettings(5, false).toJson()))
        assertEquals(5, WidgetSettings.fromJson("{\"items\":99}").items)
        assertEquals(2, WidgetSettings.fromJson("{\"items\":0}").items)
    }

    @Test
    fun theWidgetListsTheSoonestThingsFirstFromCalendarAndForecasts() {
        val entries = listOf(entry("build:a", 50, "Level 9 ready"), entry("research:b", 10, "Lasers done"))
        val forecasts = listOf(Forecast(now + 30 * 60_000, "Steel out at Lapland", "x"))
        val next = Timeline.next(now, entries, forecasts, 3)
        assertEquals(listOf("Lasers done", "Steel out at Lapland", "Level 9 ready"), next.map { it.title })
    }

    @Test
    fun onlyTheRequestedNumberAndOnlyTheNext24HoursAreListed() {
        val entries = (1..8).map { entry("build:$it", it * 10L, "Item $it") } + entry("build:far", 25 * 60, "Too far")
        assertEquals(4, Timeline.next(now, entries, emptyList(), 4).size)
        assertTrue(Timeline.next(now, entries, emptyList(), 5).none { it.title == "Too far" })
    }

    @Test
    fun thingsThatAlreadyHappenedAreNotListed() {
        val entries = listOf(entry("build:old", -5, "Already done"), entry("build:new", 5, "Coming"))
        assertEquals(listOf("Coming"), Timeline.next(now, entries, emptyList(), 3).map { it.title })
    }

    @Test
    fun anEmptyDayGivesAnEmptyList() {
        assertTrue(Timeline.next(now, emptyList(), emptyList(), 3).isEmpty())
    }
}
