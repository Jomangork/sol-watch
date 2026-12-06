package local.solwatch.app.watch

/**
 * Tells a phone with no connection apart from a game server that is not answering. A failed read can mean either; blaming the
 * server when the phone has no signal gave false "Server unreachable" alerts. The phone counts as offline when Android reports
 * no working connection now, or it lost its connection within the last [GRACE_MS] (a short dead spot, or a switch between Wi-Fi and
 * mobile data, can leave the first reads after it failing).
 *
 * "No working connection" means Android has no network that is both connected and validated (Android checked that the internet
 * really answers through it). A Wi-Fi that is fading out loses validation before it is reported lost.
 */
object ConnectionState {
    const val GRACE_MS = 120_000L

    /** After reads start failing and the phone still looks fine, wait this long before blaming the game server: Android can report the phone's loss a few seconds late. */
    const val HOLD_MS = 90_000L

    fun phoneOffline(connected: Boolean, nowMs: Long, lastLostMs: Long, graceMs: Long = GRACE_MS): Boolean =
        !connected || (lastLostMs > 0 && nowMs - lastLostMs in 0 until graceMs)

    /** The phone's network changed (lost, or a new one came up) at or after [sinceMs]: reads that started failing then were the phone's doing. */
    fun changedSince(lastChangeMs: Long, sinceMs: Long): Boolean = lastChangeMs > 0 && lastChangeMs >= sinceMs
}

/** The widget's Refresh button: it wakes the watcher at most once per [GAP_MS]; while that gap runs the button is drawn dimmed. */
object RefreshGate {
    const val GAP_MS = 30_000L
    fun accepts(nowMs: Long, lastTapMs: Long): Boolean = nowMs - lastTapMs >= GAP_MS
    fun cooling(nowMs: Long, lastTapMs: Long): Boolean = lastTapMs > 0 && nowMs - lastTapMs < GAP_MS
}

/** What is wrong with reading the game right now, for the Watch tab and the widget. */
data class ConnectionProblem(
    /** When reads started failing (Unix ms). */
    val sinceMs: Long,
    /** True when the phone has no connection; false when the phone is fine and the game is not answering. */
    val phone: Boolean,
    /** When a read last worked (Unix ms), or null if none this run. */
    val lastGoodMs: Long?,
    /** True before the full verdict: the very first reads failed and nothing has been read yet, so the screens say so at once (no alert yet). */
    val provisional: Boolean = false,
)

/** The words for a [ConnectionProblem]; [stamp] formats a time the way the user chose (12 or 24 hour). */
object ConnectionText {
    fun line(p: ConnectionProblem, stamp: (Long) -> String): String {
        val what = if (p.phone) "Phone offline since ${stamp(p.sinceMs)}" else if (p.provisional) "Can't reach the game yet, trying again (since ${stamp(p.sinceMs)})" else "Game not answering since ${stamp(p.sinceMs)}"
        return what + (p.lastGoodMs?.let { ". Data from ${stamp(it)}" } ?: "")
    }

    /** Short form for the widget header. */
    fun short(p: ConnectionProblem, stamp: (Long) -> String): String =
        if (p.provisional && !p.phone) "Can't reach the game yet" else (if (p.phone) "Offline since " else "Game down since ") + stamp(p.sinceMs)

    /** The widget header: the short form plus how old the figures shown are ("Offline since 7:21 PM · data from 7:20 PM"). */
    fun shortWithData(p: ConnectionProblem, stamp: (Long) -> String): String =
        short(p, stamp) + (p.lastGoodMs?.let { " · data from ${stamp(it)}" } ?: " · no data yet")
}
