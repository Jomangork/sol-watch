package local.solwatch.app.service

import android.content.Context
import local.solwatch.app.data.KeyFile
import local.solwatch.app.watch.LogoSchedule
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Keeps the company and alliance logos fresh without any typing: the watcher calls [maybeRun] after every turn, and it
 * refreshes when [LogoSchedule] says so (right after Start watching if never done, then nightly on Wi-Fi or weekly on mobile
 * data). "Update now" on the Look page calls [runNow]. The three small reads happen on their own thread, so watching is not held up.
 */
object LogoRefresh {
    private val running = AtomicBoolean(false)

    fun maybeRun(context: Context) {
        if (running.get()) return
        val now = System.currentTimeMillis()
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        if (!KeyFile(context).exists()) return
        if (!LogoSchedule.due(now, Graph.logoOkMs, Graph.logoTryMs, Graph.isMetered(context), hour)) return
        runNow(context)
    }

    /** Starts a refresh on a background thread; returns false if one is already running. */
    fun runNow(context: Context): Boolean {
        if (!running.compareAndSet(false, true)) return false
        val app = context.applicationContext
        Graph.logoBusy.value = true
        thread(name = "logo-refresh", isDaemon = true) {
            try {
                val tried = System.currentTimeMillis()
                Graph.markLogoTry(app, tried)
                val r = runCatching { LogoFetcher.fetch(app) }.getOrNull()
                if (r != null && (r.company || r.alliance)) Graph.markLogoOk(app, System.currentTimeMillis())
                Graph.logoMessage.value = r?.message ?: "The logo update failed."
            } finally {
                Graph.logoBusy.value = false
                running.set(false)
            }
        }
        return true
    }
}
