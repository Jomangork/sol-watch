package local.solwatch.app.watch

import local.solwatch.app.ui.TimeText
import org.junit.Assert.assertEquals
import org.junit.Test

/** Dev 0.2.3d22: short countdowns, clock-time option, research points on the widget. */
class D22Test {
    @Test
    fun compactCountdownsHaveNoInAndNoSpaces() {
        assertEquals("<1m", TimeText.compact(20_000))
        assertEquals("39m", TimeText.compact(39 * 60_000L))
        assertEquals("1h 39m", TimeText.compact((60 + 39) * 60_000L))
        assertEquals("13h", TimeText.compact(13 * 3_600_000L))
        assertEquals("2d 6h", TimeText.compact(54 * 3_600_000L))
    }

    @Test
    fun comingTimesSettingRoundTripsAndDefaultsToCountdown() {
        assertEquals(WidgetSettings.COUNTDOWN, WidgetSettings.fromJson(null).comingTimes)
        val s = WidgetSettings(comingTimes = WidgetSettings.CLOCK)
        assertEquals(WidgetSettings.CLOCK, WidgetSettings.fromJson(s.toJson()).comingTimes)
        assertEquals(WidgetSettings.COUNTDOWN, WidgetSettings.fromJson("""{"comingTimes":"nonsense"}""").comingTimes)
    }

    @Test
    fun researchPointsAreReadAndProjectedLikeMoney() {
        val me = GlanceParse.me("""{"id":22,"name":"X","money":100.0,"incomeRate":10.0,"settledDay":100.0,"gameDay":102.0,"rp":1000.0,"rpRate":50.0}""")!!
        assertEquals(1000.0, me.rp!!, 1e-9)
        val clock = GameClock(epochRealMs = 0L, epochGameDay = 102.0, timeScale = 24.0)
        val g = Glance.build(0L, me, null, null, null, clock) { it }
        assertEquals(1100.0, g.rp!!, 1e-6)
        assertEquals(50.0, g.rpPerDay!!, 1e-9)
        assertEquals("1,240", GlanceText.rp(1240.0))
        assertEquals("12.5k", GlanceText.rp(12_500.0))
        assertEquals("+4.5/day", GlanceText.rpRate(4.5))
        assertEquals("+85/day", GlanceText.rpRate(85.0))
    }

    @Test
    fun dayDistanceCountsCalendarDaysEitherWay() {
        val zone = java.util.TimeZone.getTimeZone("UTC")
        val noon = 1_700_000_000_000L - (1_700_000_000_000L % 86_400_000L) + 12 * 3_600_000L
        assertEquals(0, TimeText.dayDistance(noon, noon + 3_600_000L, zone))
        assertEquals(1, TimeText.dayDistance(noon + 86_400_000L, noon, zone))
        assertEquals(1, TimeText.dayDistance(noon - 86_400_000L, noon, zone))
        assertEquals(7, TimeText.dayDistance(noon + 7 * 86_400_000L, noon, zone))
        assertEquals(1, TimeText.dayDistance(noon + 13 * 3_600_000L, noon, zone)) // 13 hours later crosses midnight
    }
}
