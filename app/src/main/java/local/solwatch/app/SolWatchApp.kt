package local.solwatch.app

import android.app.Application
import local.solwatch.app.service.CrashLog

/** Starts the crash note (see [CrashLog]) before anything else runs. */
class SolWatchApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }
}
