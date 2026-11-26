package local.solwatch.app.watch

/**
 * Tells a phone with no connection apart from a game server that is not answering. A failed read can mean either; blaming the
 * server when the phone has no signal gave false "Server unreachable" alerts. The phone counts as offline when Android reports
 * no connection now, or it lost its connection within the last [GRACE_MS] (a short dead spot, or a switch between Wi-Fi and
 * mobile data, can leave the first reads after it failing).
 */
object ConnectionState {
    const val GRACE_MS = 120_000L

    fun phoneOffline(connected: Boolean, nowMs: Long, lastLostMs: Long, graceMs: Long = GRACE_MS): Boolean =
        !connected || (lastLostMs > 0 && nowMs - lastLostMs in 0 until graceMs)
}
