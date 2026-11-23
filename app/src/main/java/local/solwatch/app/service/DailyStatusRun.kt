package local.solwatch.app.service

import android.content.Context
import local.solwatch.app.watch.DailyStatus

/** Called by the watcher after every turn; sends the daily status line when it is due (see [DailyStatus]). */
object DailyStatusRun {
    private const val STATE = "daily_status_last"

    fun maybeRun(context: Context) {
        runCatching {
            val settings = Graph.dailyStatus
            if (!settings.enabled) return
            val store = Graph.store(context)
            val now = System.currentTimeMillis()
            val last = store.loadState(STATE)?.toLongOrNull() ?: 0L
            if (!DailyStatus.isDue(settings, now, last)) return
            val count = store.recentAlerts(Int.MAX_VALUE).count { it.alert.kind != "daily_status" && it.alert.realMs >= now - 24 * 3_600_000L }
            val status = Graph.status.value
            val text = DailyStatus.text(count, status?.lastStepWallMs?.takeIf { it > 0 }, status?.stoppedBecause, now)
            store.saveState(STATE, now.toString())
            Graph.externalAlerts.add(DailyStatus.alert(text, now))
        }
    }
}
