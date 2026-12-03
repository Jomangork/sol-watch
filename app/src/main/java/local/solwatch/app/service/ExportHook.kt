package local.solwatch.app.service

import android.content.Context

/** PUBLIC BUILD: nothing is copied to Downloads. This stand-in does nothing; the real one lives in src/dev. */
object ExportHook {
    @Suppress("UNUSED_PARAMETER")
    fun write(context: Context, reportText: String) {
    }
}
