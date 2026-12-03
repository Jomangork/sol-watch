package local.solwatch.app.watch

/**
 * The game allows 40 comms satellites a company; ones past it lose their income over 30 real days, newest first (Update 105).
 * Counts our comms satellites (payload `comms_sat`, in flight or working) from `/craft` and warns from 36 up. One alert per count.
 */
object CommsLimit {
    const val LIMIT = 40
    const val WARN_FROM = 36

    private val LIVE = setOf("preparing", "transit", "active")

    fun count(missions: List<CraftMission>, myId: Long?): Int =
        if (myId == null) 0 else missions.count { it.companyId == myId && it.payloadId == "comms_sat" && it.status in LIVE }

    fun alerts(missions: List<CraftMission>, myId: Long?, clock: GameClock?, nowMs: Long): List<Alert> {
        val n = count(missions, myId)
        if (n < WARN_FROM) return emptyList()
        val day = clock?.gameDayAt(nowMs) ?: 0.0
        val over = n - LIMIT
        val title = if (over > 0) "Comms satellites over the limit" else "Comms satellites near the limit"
        val text = if (over > 0) "You fly $n comms satellites; the limit is $LIMIT. The newest $over lose their income over 30 real days."
        else "You fly $n of $LIMIT comms satellites. Satellites past $LIMIT lose their income over 30 real days, newest first."
        return listOf(Alert("comms_limit", if (over > 0) Priority.NORMAL else Priority.LOW, title, text, day, nowMs, "comms_limit:$n", "craft check", "Craft"))
    }
}
