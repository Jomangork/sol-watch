package local.solwatch.app.ui

import local.solwatch.app.data.ApiResult
import local.solwatch.app.data.PauseReason

/**
 * When the Map tab reads the game, and when it gives up. Pure logic, no network, no key (unit-tested in MapScheduleTest).
 *  - The map reads only while its screen is in front (the screen's own code stops and restarts the loop).
 *  - A read that failed is retried a few times at most, and only when waiting could help; otherwise the plain message stays until Refresh.
 *  - A web page that Android stopped is rebuilt a few times, then the message waits for Refresh.
 */
object MapSchedule {
    const val REFRESH_MS = 10 * 60 * 1000L
    const val RETRY_MS = 30 * 1000L
    const val MAX_RETRIES = 3
    const val MAX_CRASH_REBUILDS = 3

    /** How long to wait before the first read after the screen comes (back) to the front. [forced] = the Refresh button. */
    fun waitBeforeFirstRead(lastLiveAt: Long, now: Long, forced: Boolean, pageHasData: Boolean = true): Long {
        if (forced || lastLiveAt <= 0L || !pageHasData) return 0L   // a page with no data (new, or rebuilt after a crash) must not wait for data the app holds only in memory
        val age = now - lastLiveAt
        return if (age >= REFRESH_MS) 0L else if (age < 0L) 0L else REFRESH_MS - age
    }

    /** After a round with a message and no map to show: the wait before trying again, or null = stop and wait for Refresh. */
    fun nextRetryWait(retriesDone: Int, retryable: Boolean): Long? = if (retryable && retriesDone < MAX_RETRIES) RETRY_MS else null

    /** Can waiting fix it? A missing key, a rejected key or a key without the needed section need the player; a bad connection or a busy game may pass. */
    fun retryable(r: ApiResult): Boolean = when (r) {
        is ApiResult.SectionMissing, is ApiResult.KeyRejected, is ApiResult.KeyLockout -> false
        is ApiResult.Paused -> r.reason == PauseReason.SERVER_RATE_LIMIT || r.reason == PauseReason.OWN_RATE_LIMIT
        else -> true
    }

    /** The page really drew and answered (its stats came back as something). A crash count is only cleared after this, never just because a read finished. */
    fun pageAnswered(stats: String?): Boolean = !stats.isNullOrBlank() && stats.trim() != "null"

    /** What the message says once the app has stopped retrying on its own: no "soon", and where to press. */
    fun giveUpText(msg: String): String =
        msg.replace(" Trying again soon.", "").replace(" The map will fill in when you are back online.", "").trim() + " Press the refresh button to try again."

    /** The web page was stopped by Android (low memory or a crash): rebuild it ([crashesSoFar] counts this one), or give up until Refresh. */
    fun rebuildAfterCrash(crashesSoFar: Int): Boolean = crashesSoFar <= MAX_CRASH_REBUILDS
}
