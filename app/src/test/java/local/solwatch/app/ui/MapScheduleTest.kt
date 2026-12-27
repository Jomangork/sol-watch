package local.solwatch.app.ui

import local.solwatch.app.data.ApiResult
import local.solwatch.app.data.PauseReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Map read timing, retry limits and crash rebuild limits (made-up numbers; no network). */
class MapScheduleTest {
    private val min = 60_000L

    @Test fun firstReadAtOnceWhenNothingReadYet() = assertEquals(0L, MapSchedule.waitBeforeFirstRead(0L, 5_000_000L, false))

    @Test fun comingBackSoonWaitsTheRest() {
        val last = 1_000_000L
        assertEquals(7 * min, MapSchedule.waitBeforeFirstRead(last, last + 3 * min, false))
    }

    @Test fun comingBackAfterTenMinutesReadsAtOnce() {
        val last = 1_000_000L
        assertEquals(0L, MapSchedule.waitBeforeFirstRead(last, last + 10 * min, false))
        assertEquals(0L, MapSchedule.waitBeforeFirstRead(last, last + 45 * min, false))
    }

    @Test fun refreshButtonAlwaysReadsAtOnce() = assertEquals(0L, MapSchedule.waitBeforeFirstRead(1_000_000L, 1_000_500L, true))

    @Test fun clockGoingBackwardsReadsAtOnce() = assertEquals(0L, MapSchedule.waitBeforeFirstRead(2_000_000L, 1_000_000L, false))

    @Test fun retriesAreBoundedThenStop() {
        assertEquals(MapSchedule.RETRY_MS, MapSchedule.nextRetryWait(0, true))
        assertEquals(MapSchedule.RETRY_MS, MapSchedule.nextRetryWait(MapSchedule.MAX_RETRIES - 1, true))
        assertNull(MapSchedule.nextRetryWait(MapSchedule.MAX_RETRIES, true))
        assertNull(MapSchedule.nextRetryWait(50, true))
    }

    @Test fun neverRetriesWhenWaitingCannotHelp() {
        assertNull(MapSchedule.nextRetryWait(0, false))
    }

    /** The loop as the screen runs it, with a key that lacks a section and no earlier map: one round, then it stops (before: every 30 s for ever). */
    @Test fun missingSectionStopsAfterOneRound() {
        var rounds = 0
        var retries = 0
        val result = ApiResult.SectionMissing("no")
        while (true) {
            rounds++
            val wait = MapSchedule.nextRetryWait(retries, MapSchedule.retryable(result)) ?: break
            retries++
            assertEquals(MapSchedule.RETRY_MS, wait)
        }
        assertEquals(1, rounds)
    }

    /** No internet: a few tries (initial + 3), then it stops and waits for Refresh. */
    @Test fun noInternetStopsAfterBoundedRounds() {
        var rounds = 0
        var retries = 0
        val result = ApiResult.NetworkError("offline")
        while (true) {
            rounds++
            MapSchedule.nextRetryWait(retries, MapSchedule.retryable(result)) ?: break
            retries++
            assertTrue(rounds < 100)
        }
        assertEquals(1 + MapSchedule.MAX_RETRIES, rounds)
    }

    @Test fun whichProblemsAreRetryable() {
        assertFalse(MapSchedule.retryable(ApiResult.SectionMissing("x")))
        assertFalse(MapSchedule.retryable(ApiResult.KeyRejected))
        assertFalse(MapSchedule.retryable(ApiResult.KeyLockout(1L)))
        assertFalse(MapSchedule.retryable(ApiResult.Paused(1L, PauseReason.NO_KEY)))
        assertFalse(MapSchedule.retryable(ApiResult.Paused(1L, PauseReason.KEY_REJECTED)))
        assertFalse(MapSchedule.retryable(ApiResult.Paused(1L, PauseReason.KEY_LOCKOUT)))
        assertTrue(MapSchedule.retryable(ApiResult.Paused(1L, PauseReason.OWN_RATE_LIMIT)))
        assertTrue(MapSchedule.retryable(ApiResult.NetworkError("x")))
        assertTrue(MapSchedule.retryable(ApiResult.RateLimited(1L)))
        assertTrue(MapSchedule.retryable(ApiResult.ServerError(500)))
    }

    @Test fun crashRebuildsAreBounded() {
        assertTrue(MapSchedule.rebuildAfterCrash(1))
        assertTrue(MapSchedule.rebuildAfterCrash(MapSchedule.MAX_CRASH_REBUILDS))
        assertFalse(MapSchedule.rebuildAfterCrash(MapSchedule.MAX_CRASH_REBUILDS + 1))
    }

    @Test fun giveUpTextSaysPressRefreshNotSoon() {
        val a = MapSchedule.giveUpText("The game says slow down. Trying again soon.")
        assertEquals("The game says slow down. Press the refresh button to try again.", a)
        val b = MapSchedule.giveUpText("No internet connection. The map will fill in when you are back online.")
        assertEquals("No internet connection. Press the refresh button to try again.", b)
        assertFalse(MapSchedule.giveUpText("The map could not read the game right now. Trying again soon.").contains("soon"))
    }

    /** A rebuilt page has no data: it fills at once (wait 0) even though the app's last read was a minute ago. A page that has data still waits. */
    @Test fun rebuiltPageDoesNotWaitForTheTimer() {
        val last = 1_000_000L
        val now = last + 60_000L
        assertEquals(0L, MapSchedule.waitBeforeFirstRead(last, now, false, pageHasData = false))
        assertEquals(9 * 60_000L, MapSchedule.waitBeforeFirstRead(last, now, false, pageHasData = true))
    }

    @Test fun pageAnsweredOnlyForRealAnswers() {
        assertTrue(MapSchedule.pageAnswered("\"{\\\"prepMs\\\":3}\""))
        assertFalse(MapSchedule.pageAnswered(null))
        assertFalse(MapSchedule.pageAnswered(""))
        assertFalse(MapSchedule.pageAnswered("null"))
    }

    /** Page crashes on the data itself: refilling from memory costs no game read, the count is not cleared (the page never answers), so the limit stops it. */
    @Test fun crashLoopOnTheDataStopsAtTheLimit() {
        var crashes = 0
        var rebuilds = 0
        while (true) {
            crashes++                                   // the page dies while drawing the held data
            if (!MapSchedule.rebuildAfterCrash(crashes)) break
            rebuilds++
            if (MapSchedule.pageAnswered(null)) crashes = 0   // it never answers, so no reset
            assertTrue(rebuilds < 100)
        }
        assertEquals(MapSchedule.MAX_CRASH_REBUILDS, rebuilds)
    }
}
