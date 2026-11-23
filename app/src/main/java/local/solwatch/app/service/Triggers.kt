package local.solwatch.app.service

/**
 * When to wake the watcher early because the network changed. Pure logic: the Android callback feeds it.
 * Wake when the network moves between metered (mobile data) and not (so the matching interval set applies at once),
 * and when a connection comes back after being lost (so a retry does not wait for its long sleep).
 */
class WakeDecider {
    private var lastMetered: Boolean? = null
    private var lost = false

    /** A network is available now. */
    fun onAvailable(metered: Boolean): Boolean {
        val wasLost = lost
        val changed = lastMetered != null && lastMetered != metered
        lost = false
        lastMetered = metered
        return wasLost || changed
    }

    /** The metered state of the current network may have changed. */
    fun onMeteredMaybeChanged(metered: Boolean): Boolean {
        val changed = lastMetered != null && lastMetered != metered
        lastMetered = metered
        return changed
    }

    /** The connection was lost. Nothing to do now; the next [onAvailable] will wake the watcher. */
    fun onLost() {
        lost = true
    }
}

/** When the watcher should save its own report file (every 30 minutes, and at the first turn). */
object ReportSchedule {
    const val EVERY_MS = 30 * 60_000L
    const val KEEP_FILES = 30

    fun due(lastMs: Long?, nowMs: Long, everyMs: Long = EVERY_MS): Boolean = lastMs == null || nowMs - lastMs >= everyMs || nowMs < lastMs
}

/** Should the watcher start by itself after the phone boots or the app is updated? Only if the user had it on and a key is saved. */
object BootPolicy {
    const val BOOT = "android.intent.action.BOOT_COMPLETED"
    const val UPDATED = "android.intent.action.MY_PACKAGE_REPLACED"

    fun shouldStart(action: String?, wanted: Boolean, keyPresent: Boolean): Boolean =
        (action == BOOT || action == UPDATED) && wanted && keyPresent
}
