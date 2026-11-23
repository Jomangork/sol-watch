package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class QuietHoursTest {
    private val zone = TimeZone.getTimeZone("Europe/London")
    private fun at(h: Int, m: Int = 0): Long = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.MARCH, 10, h, m, 0) }.timeInMillis

    private class Recorder : NotificationSink {
        val shown = ArrayList<PlannedNotification>()
        override fun show(n: PlannedNotification): Boolean { shown += n; return true }
    }

    private fun alert(kind: String, p: Priority, key: String = kind) = Alert(kind, p, "T-$kind", "text", 1.0, 1L, key, "/x", "X")

    @Test
    fun aWindowThatCrossesMidnightIsQuietLateAndEarlyButNotInTheDay() {
        val q = QuietHours(enabled = true, startMin = 22 * 60, endMin = 7 * 60)
        assertTrue(q.isQuiet(at(22, 0), zone))
        assertTrue(q.isQuiet(at(23, 59), zone))
        assertTrue(q.isQuiet(at(0, 0), zone))
        assertTrue(q.isQuiet(at(6, 59), zone))
        assertFalse("the end is not included", q.isQuiet(at(7, 0), zone))
        assertFalse(q.isQuiet(at(12, 0), zone))
        assertFalse(q.isQuiet(at(21, 59), zone))
    }

    @Test
    fun aSameDayWindowAndTheOffCases() {
        val q = QuietHours(enabled = true, startMin = 13 * 60, endMin = 14 * 60 + 30)
        assertTrue(q.isQuiet(at(13, 0), zone))
        assertTrue(q.isQuiet(at(14, 29), zone))
        assertFalse(q.isQuiet(at(14, 30), zone))
        assertFalse(q.isQuiet(at(12, 59), zone))
        assertFalse("switched off", q.copy(enabled = false).isQuiet(at(13, 30), zone))
        assertFalse("same start and end means no window", q.copy(endMin = q.startMin).isQuiet(at(13, 30), zone))
    }

    @Test
    fun theTimeIsReadInTheGivenTimeZone() {
        val q = QuietHours(enabled = true, startMin = 22 * 60, endMin = 7 * 60)
        val instant = at(23, 0) // 23:00 in London on 10 March (winter time, UTC+0)
        assertTrue(q.isQuiet(instant, zone))
        assertFalse("the same instant is 08:00 in Tokyo, outside the window", q.isQuiet(instant, TimeZone.getTimeZone("Asia/Tokyo")))
    }

    @Test
    fun loudAndGentleBecomeSilentInQuietHoursUnlessLoudBreaksThroughAndSilentAndNoneNeverChange() {
        val q = QuietHours(enabled = true, startMin = 22 * 60, endMin = 7 * 60)
        assertEquals(NotifyLevel.SILENT, q.apply(NotifyLevel.LOUD, at(23), zone))
        assertEquals(NotifyLevel.SILENT, q.apply(NotifyLevel.GENTLE, at(23), zone))
        assertEquals(NotifyLevel.SILENT, q.apply(NotifyLevel.SILENT, at(23), zone))
        assertEquals(NotifyLevel.NONE, q.apply(NotifyLevel.NONE, at(23), zone))
        assertEquals("outside the window", NotifyLevel.LOUD, q.apply(NotifyLevel.LOUD, at(12), zone))
        assertEquals("outside the window", NotifyLevel.GENTLE, q.apply(NotifyLevel.GENTLE, at(12), zone))
        assertEquals("Gentle never breaks through", NotifyLevel.SILENT, q.copy(loudBreaksThrough = true).apply(NotifyLevel.GENTLE, at(23), zone))
        assertEquals("breaks through", NotifyLevel.LOUD, q.copy(loudBreaksThrough = true).apply(NotifyLevel.LOUD, at(23), zone))
    }

    @Test
    fun theNotifierPostsAQuietHoursLoudAlertAsSilentAndABundleFollowsTheAdjustedLevel() {
        var now = at(23)
        val rec = Recorder()
        val n = Notifier(NotifyPolicy(), rec, nowMs = { now }, zone = zone)
        n.quiet = QuietHours(enabled = true, startMin = 22 * 60, endMin = 7 * 60)

        assertEquals(NotifyLevel.SILENT, n.deliver(listOf(alert("a", Priority.URGENT)), 0)!!.level)
        val bundle = n.deliver(listOf(alert("b", Priority.URGENT), alert("c", Priority.NORMAL)), 0)!!
        assertEquals("a bundle of Loud and Gentle is Silent at night", NotifyLevel.SILENT, bundle.level)

        now = at(12)
        assertEquals("by day it rings again", NotifyLevel.LOUD, n.deliver(listOf(alert("d", Priority.URGENT)), 0)!!.level)

        now = at(23)
        n.quiet = n.quiet.copy(loudBreaksThrough = true)
        assertEquals(NotifyLevel.LOUD, n.deliver(listOf(alert("e", Priority.URGENT)), 0)!!.level)
    }

    @Test
    fun aSilentAlertStaysSilentAndTheCatchUpSummaryIsAlsoQuietened() {
        val n = Notifier(NotifyPolicy().with(Notifier.CATCH_UP, NotifyLevel.LOUD), Recorder(), nowMs = { at(23) }, zone = zone)
        n.quiet = QuietHours(enabled = true, startMin = 22 * 60, endMin = 7 * 60)
        assertEquals(null, n.deliver(listOf(alert("low", Priority.LOW)), 0))
        val summary = n.plan(listOf(alert("a", Priority.NORMAL), alert("b", Priority.NORMAL, "b")), gapMs = 3_600_000)!!
        assertTrue(summary.catchUp)
        assertEquals(NotifyLevel.SILENT, summary.level)
    }

    @Test
    fun timesStepInHalfHoursAroundTheClockAndSaveAndLoadSafely() {
        assertEquals(22 * 60 + 30, QuietHours.shifted(22 * 60, 1))
        assertEquals(0, QuietHours.shifted(23 * 60 + 30, 1))
        assertEquals(23 * 60 + 30, QuietHours.shifted(0, -1))
        assertEquals("07:00", QuietHours.label(7 * 60))
        assertEquals("22:30", QuietHours.label(22 * 60 + 30))
        val q = QuietHours(true, 21 * 60 + 30, 6 * 60, true)
        assertEquals(q, QuietHours.fromJson(q.toJson()))
        assertEquals(QuietHours(), QuietHours.fromJson(null))
        assertEquals(QuietHours(), QuietHours.fromJson("{ broken"))
        assertEquals("out-of-range times wrap into the day", 60, QuietHours.fromJson("""{"enabled":true,"startMin":1500,"endMin":7}""").startMin)
    }

    private fun on(day: Int, h: Int, m: Int = 0): Long = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.MARCH, day, h, m, 0) }.timeInMillis

    @Test
    fun quietNightsCanBeLimitedToSomeDaysAndANightBelongsToTheDayItStarts() {
        // 13 Mar 2026 is a Friday. Quiet on nights that start Sunday to Thursday (weeknights).
        val q = QuietHours(enabled = true, startMin = 22 * 60, endMin = 7 * 60,
            days = setOf(Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY))
        assertTrue("Thursday night", q.isQuiet(on(12, 23), zone))
        assertTrue("its morning, Friday", q.isQuiet(on(13, 3), zone))
        assertFalse("Friday night is a weekend night", q.isQuiet(on(13, 23), zone))
        assertFalse("Saturday morning", q.isQuiet(on(14, 3), zone))
        assertFalse("Saturday night", q.isQuiet(on(14, 23), zone))
        assertTrue("Sunday morning belongs to nothing quiet... Saturday night is off", !q.isQuiet(on(15, 3), zone))
        assertTrue("Sunday night is on", q.isQuiet(on(15, 23), zone))
        assertTrue("Monday morning follows Sunday night", q.isQuiet(on(16, 3), zone))
    }

    @Test
    fun aDaytimeWindowOnlyCountsOnItsOwnDays() {
        val q = QuietHours(enabled = true, startMin = 13 * 60, endMin = 14 * 60, days = setOf(Calendar.SATURDAY))
        assertTrue(q.isQuiet(on(14, 13, 30), zone))
        assertFalse(q.isQuiet(on(13, 13, 30), zone))
    }

    @Test
    fun daysAreSavedAndAnOldSavedValueMeansEveryDay() {
        val q = QuietHours(enabled = true, days = setOf(Calendar.MONDAY, Calendar.FRIDAY))
        assertEquals(q, QuietHours.fromJson(q.toJson()))
        assertEquals(QuietHours.ALL_DAYS, QuietHours.fromJson("{\"enabled\":true,\"startMin\":1320,\"endMin\":420}").days)
    }
}
