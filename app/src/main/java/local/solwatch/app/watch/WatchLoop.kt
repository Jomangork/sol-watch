package local.solwatch.app.watch

import local.solwatch.app.data.TimeSource

/** What the screen shows about the watching. */
data class LoopStatus(
    val lastStepWallMs: Long,
    val lastReads: Int,
    val lastAlerts: Int,
    /** Why reading is held back (key problem, rate limit), or null. */
    val stoppedBecause: String?,
    val storeError: String?,
    /** An unexpected failure inside the last step (it keeps going), or null. */
    val loopError: String?,
    val totalReads: Long,
)

/**
 * One turn of the watching, with no threads of its own: [runOnce] does a runner step, delivers the notification,
 * reports the status, and says how many milliseconds to sleep before the next turn. The Android service calls it
 * in a loop on a background thread. It never throws: a surprise is reported in the status and the loop carries on.
 */
class WatchLoop(
    private val runner: Runner,
    private val notifier: Notifier,
    private val intervals: () -> IntervalSet,
    private val time: TimeSource,
    private val wallMs: () -> Long,
    private val onStatus: (LoopStatus) -> Unit,
) {
    private var totalReads = 0L

    fun runOnce(): Long {
        val step = try {
            runner.step(intervals())
        } catch (e: Exception) {
            onStatus(LoopStatus(wallMs(), 0, 0, null, null, e.javaClass.simpleName, totalReads))
            return ERROR_SLEEP_MS
        }
        totalReads += step.reads
        // Alerts are already in the history (the runner saves them first), so a failing notifier loses nothing.
        val notifyError = try {
            notifier.deliver(step)
            null
        } catch (e: Exception) {
            e.javaClass.simpleName
        }
        onStatus(LoopStatus(wallMs(), step.reads, step.alerts.size, step.stoppedBecause, step.storeError, notifyError, totalReads))
        return sleepFor(step.nextWakeMs)
    }

    private fun sleepFor(wake: Long?): Long {
        if (wake == null) return IDLE_SLEEP_MS
        return (wake - time.nowMs()).coerceIn(MIN_SLEEP_MS, MAX_SLEEP_MS)
    }

    companion object {
        const val MIN_SLEEP_MS = 1_000L
        const val MAX_SLEEP_MS = 300_000L
        const val IDLE_SLEEP_MS = 60_000L
        const val ERROR_SLEEP_MS = 60_000L
    }
}
