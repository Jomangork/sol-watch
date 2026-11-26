package local.solwatch.app.service

import android.content.Context

/** PUBLIC BUILD: the API change watcher is not part of it. This stand-in does nothing; the real one lives in src/dev. */
object ApiSpecHook {
    @Suppress("UNUSED_PARAMETER")
    fun tick(context: Context) {
    }
}
