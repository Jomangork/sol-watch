package local.solwatch.app.watch

/**
 * When to refresh the company and alliance logos from the game (pure logic, no Android):
 *  - never done: right away (so pressing Start watching gets them);
 *  - on Wi-Fi (not metered): about once a night, in the small hours (2:00 to 5:59), at least 20 hours after the last success;
 *    if that has somehow been missed for 40 hours, at any time;
 *  - on mobile data (metered): once a week, at any time;
 *  - after a failed try: wait an hour before trying again.
 * "Success" means at least one logo was loaded.
 */
object LogoSchedule {
    const val RETRY_MS = 3_600_000L
    const val WIFI_MIN_GAP_MS = 20 * 3_600_000L
    const val WIFI_OVERDUE_MS = 40 * 3_600_000L
    const val MOBILE_GAP_MS = 7 * 24 * 3_600_000L

    fun due(nowMs: Long, lastOkMs: Long, lastTryMs: Long, metered: Boolean, hourOfDay: Int): Boolean {
        if (lastTryMs > lastOkMs && nowMs - lastTryMs < RETRY_MS) return false // the last try failed: wait
        if (lastOkMs <= 0L) return true
        val since = nowMs - lastOkMs
        return if (metered) since >= MOBILE_GAP_MS
        else since >= WIFI_OVERDUE_MS || (since >= WIFI_MIN_GAP_MS && hourOfDay in 2..5)
    }

    /** Plain words for the screen: when the next refresh is expected. */
    fun nextText(metered: Boolean): String =
        if (metered) "Next refresh: within a week (you are on mobile data)." else "Next refresh: tonight, while you are on Wi-Fi."
}
