package local.solwatch.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import local.solwatch.app.data.KeyFile

/** Starts the watcher again after the phone boots or the app is updated, if the user had watching switched on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        Graph.store(context) // loads the saved "watching" choice
        val start = BootPolicy.shouldStart(intent?.action, Graph.watchingWanted, KeyFile(context).exists())
        Graph.events.add(System.currentTimeMillis(), "received ${intent?.action}: ${if (start) "starting the watcher" else "not starting (off, or no key)"}")
        if (start) runCatching { WatchService.start(context) }
    }
}
