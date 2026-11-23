package local.solwatch.app.data

import kotlin.math.ceil

/**
 * Shared limiter for the game's rule of 60 reads a minute with bursts of 30 (per key).
 * A token bucket: [capacity] tokens, refilled at [perMinute]. Everyday reads may not use the last
 * [reservePercent] percent of the bucket; that reserve is kept for urgent reads (timers, retries).
 * One limiter must be shared by every caller that uses the same key.
 */
class RateLimiter(
    private val time: TimeSource,
    private val capacity: Int = 30,
    private val perMinute: Int = 60,
    reservePercent: Int = 10,
) {
    private val reserve = capacity * reservePercent / 100
    private var tokens = capacity.toDouble()
    private var lastMs = time.nowMs()

    /** Takes a token and returns 0, or returns how many milliseconds to wait before one is available. */
    @Synchronized
    fun tryAcquire(urgent: Boolean = false): Long {
        refill()
        val floor = if (urgent) 0 else reserve
        if (tokens - 1 >= floor - EPSILON) {
            tokens -= 1
            return 0
        }
        val missing = (floor + 1) - tokens
        return ceil(missing * 60_000.0 / perMinute).toLong().coerceAtLeast(1)
    }

    private fun refill() {
        val now = time.nowMs()
        val elapsed = (now - lastMs).coerceAtLeast(0)
        lastMs = now
        tokens = (tokens + elapsed * perMinute / 60_000.0).coerceAtMost(capacity.toDouble())
    }

    private companion object {
        const val EPSILON = 1e-9
    }
}
