package local.solwatch.app.watch

/**
 * Decides which checks to read and when. Pure logic with no clock, no network and no threads: the caller passes
 * "now", reads whatever [due] returns through the shared fetch layer, then calls [done] (or [postpone]).
 *
 *  - Each check runs every `interval` seconds from the set in use; a check missing from the set is Off and never runs.
 *  - [setTimer] adds a due-time read (craft arrival, research end) on top of the interval, and works in every preset.
 *  - A check's first read is due at once (the watchers treat it as a silent baseline).
 *  - [postpone] pushes a check back after a pause, rate limit or outage so it doesn't hammer.
 *  - Fast tier first when several are due; the caller stops when the rate limiter says wait.
 */
class Scheduler {
    private val lastDone = HashMap<Check, Long>()
    private val timers = HashMap<Check, Long>()
    private val holdUntil = HashMap<Check, Long>()

    /** Short retry delays after a failed read (no network, server error). Unlike [holdUntil] they can be dropped when the network is back. */
    private val failureHold = HashMap<Check, Long>()

    /** Checks due now, in the order they should be read. */
    fun due(nowMs: Long, set: IntervalSet): List<Check> =
        Check.values()
            .filter { dueAt(it, set)?.let { at -> at <= nowMs } == true }
            .sortedWith(compareBy({ it.tier }, { dueAt(it, set) }))

    /** The moment the earliest check becomes due (may be in the past), or null when everything is Off. */
    fun nextWakeMs(set: IntervalSet): Long? = Check.values().mapNotNull { dueAt(it, set) }.minOrNull()

    /** A read of [c] finished at [nowMs]. Clears a timer that has arrived. */
    fun done(c: Check, nowMs: Long) {
        lastDone[c] = nowMs
        timers[c]?.let { if (it <= nowMs) timers.remove(c) }
        holdUntil.remove(c)
        failureHold.remove(c)
    }

    /** Try [c] again after a failed read, not before [untilMs] (or sooner, see [clearFailureHolds]). */
    fun postponeAfterFailure(c: Check, untilMs: Long) {
        failureHold[c] = maxOf(untilMs, failureHold[c] ?: 0L)
    }

    /** The network is back: read the checks that were only waiting out a failure delay right away. Pauses and rate limits stay. */
    fun clearFailureHolds() {
        failureHold.clear()
    }

    /** Don't try [c] again before [untilMs] (pause, rate limit, outage). */
    fun postpone(c: Check, untilMs: Long) {
        holdUntil[c] = maxOf(untilMs, holdUntil[c] ?: 0L)
    }

    /** Read [c] at [atMs] whatever its interval says. A later timer never replaces an earlier one. */
    fun setTimer(c: Check, atMs: Long) {
        val cur = timers[c]
        if (cur == null || atMs < cur) timers[c] = atMs
    }

    fun clearTimer(c: Check) {
        timers.remove(c)
    }

    private fun dueAt(c: Check, set: IntervalSet): Long? {
        val sec = set.intervalSec(c) ?: return null // Off
        val last = lastDone[c]
        val byInterval = if (last == null) Long.MIN_VALUE else last + sec * 1000L
        val at = minOf(byInterval, timers[c] ?: Long.MAX_VALUE)
        return maxOf(at, holdUntil[c] ?: Long.MIN_VALUE, failureHold[c] ?: Long.MIN_VALUE)
    }
}
