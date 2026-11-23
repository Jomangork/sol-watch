package local.solwatch.app.service

import android.content.Context
import local.solwatch.app.data.HttpTransport
import local.solwatch.app.watch.Alert
import local.solwatch.app.watch.Priority
import local.solwatch.app.watch.UpdateCheck
import local.solwatch.app.watch.UpdateSchedule
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Looks for a newer release of the app (see [UpdateCheck]) on its own thread. The watcher calls [maybeRun] after every turn
 * and it only goes out when [UpdateSchedule] says so; "Check now" on the Data page calls [runNow]. No game key is involved:
 * this read goes to GitHub with no Authorization header and nothing about the person or the phone but the app's name.
 * A new version is announced once with an alert; nothing is downloaded or installed.
 */
object UpdateRefresh {
    private val running = AtomicBoolean(false)

    fun currentVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    }.getOrDefault("")

    fun maybeRun(context: Context) {
        if (local.solwatch.app.BuildConfig.DEV) return // the dev build is private: it never looks for a public release
        if (running.get()) return
        if (!UpdateSchedule.due(System.currentTimeMillis(), Graph.updatesOn, Graph.updateInfo, Graph.isMetered(context))) return
        runNow(context)
    }

    /** Starts a check on a background thread; false if one is already running. */
    fun runNow(context: Context): Boolean {
        if (local.solwatch.app.BuildConfig.DEV) return false // the dev build never looks for a public release, not even by hand
        if (!running.compareAndSet(false, true)) return false
        val app = context.applicationContext
        Graph.updateBusy.value = true
        thread(name = "update-check", isDaemon = true) {
            try {
                check(app)
            } finally {
                Graph.updateBusy.value = false
                running.set(false)
            }
        }
        return true
    }

    private fun check(app: Context) {
        val now = System.currentTimeMillis()
        val before = Graph.updateInfo
        Graph.setUpdateInfo(app, before.copy(tryMs = now))
        val response = runCatching {
            HttpTransport(connectTimeoutMs = 10_000, readTimeoutMs = 15_000, maxBodyBytes = 512 * 1024).get(
                UpdateCheck.API_URL,
                mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "SolWatch-remake", "Accept-Encoding" to "gzip"),
            )
        }.getOrNull()
        if (response == null) {
            Graph.updateMessage.value = "No connection to GitHub. Tried again later."
            return
        }
        when {
            response.status == 404 -> {
                // no public release page yet (or a private repository, which the app cannot read)
                Graph.setUpdateInfo(app, Graph.updateInfo.copy(okMs = now))
                Graph.updateMessage.value = "No public release page yet, so there is nothing to compare with."
            }
            response.status != 200 -> Graph.updateMessage.value = "GitHub answered ${response.status}. Tried again later."
            else -> {
                val release = UpdateCheck.parse(response.body)
                if (release == null) {
                    Graph.setUpdateInfo(app, Graph.updateInfo.copy(okMs = now))
                    Graph.updateMessage.value = "No release with a version number found."
                    return
                }
                val current = currentVersion(app)
                val newer = UpdateCheck.isNewer(release.tag, current)
                val old = Graph.updateInfo
                Graph.setUpdateInfo(
                    app,
                    old.copy(okMs = now, tag = if (newer) release.tag else "", url = if (newer) release.url else "", notes = if (newer) release.notes else ""),
                )
                if (!newer) {
                    Graph.updateMessage.value = "You have the newest version ($current)."
                } else {
                    Graph.updateMessage.value = "Version ${release.tag} is available (you have $current)."
                    if (old.notifiedTag != release.tag) {
                        Graph.setUpdateInfo(app, Graph.updateInfo.copy(notifiedTag = release.tag))
                        Graph.externalAlerts.add(
                            Alert(
                                "app_update", Priority.NORMAL, "Sol Watch ${release.tag} is available",
                                "You have $current. Open Settings, Data, App updates to see what is new and go to the download page. Nothing is installed by itself.",
                                Double.NaN, now, "app_update:${release.tag}", "github", "Server",
                            ),
                        )
                    }
                }
            }
        }
    }
}
