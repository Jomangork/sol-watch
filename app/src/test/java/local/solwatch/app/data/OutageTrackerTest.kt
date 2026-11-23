package local.solwatch.app.data

import local.solwatch.app.data.OutageTracker.Event
import org.junit.Assert.assertEquals
import org.junit.Test

class OutageTrackerTest {
    private val fail = ApiResult.NetworkError("x")
    private val fine = ApiResult.Ok("{}", 2)

    @Test
    fun oneAlertAfterThreeFailuresInARowNotOnePerFailedRead() {
        val tracker = OutageTracker(threshold = 3)
        assertEquals(Event.NONE, tracker.record(fail))
        assertEquals(Event.NONE, tracker.record(fail))
        assertEquals(Event.WENT_DOWN, tracker.record(fail))
        repeat(530) { assertEquals(Event.NONE, tracker.record(fail)) } // the old flood
    }

    @Test
    fun aSuccessInTheMiddleResetsTheCount() {
        val tracker = OutageTracker(threshold = 3)
        tracker.record(fail); tracker.record(fail)
        assertEquals(Event.NONE, tracker.record(fine))
        assertEquals(Event.NONE, tracker.record(fail))
        assertEquals(Event.NONE, tracker.record(fail))
        assertEquals(Event.WENT_DOWN, tracker.record(fail))
    }

    @Test
    fun recoveryIsReportedOnceAndOnlyAfterAnOutage() {
        val tracker = OutageTracker(threshold = 2)
        assertEquals(Event.NONE, tracker.record(fine))
        tracker.record(ApiResult.ServerError(502)); tracker.record(ApiResult.ServerError(502))
        assertEquals(Event.RECOVERED, tracker.record(ApiResult.NotModified("{}")))
        assertEquals(Event.NONE, tracker.record(fine))
    }

    @Test
    fun keyProblemsAndPausesDoNotCountAsTheServerBeingDown() {
        val tracker = OutageTracker(threshold = 1)
        for (r in listOf(
            ApiResult.KeyRejected, ApiResult.KeyLockout(1), ApiResult.RateLimited(1),
            ApiResult.SectionMissing("x"), ApiResult.NotFound, ApiResult.BadRequest("x"),
            ApiResult.Paused(1, PauseReason.OWN_RATE_LIMIT),
        )) assertEquals(Event.NONE, tracker.record(r))
    }
}
