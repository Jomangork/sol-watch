package local.solwatch.app.watch

/**
 * Converts between the game's day count and real time, from `/clock`:
 * `realMs = epochRealMs + (gameDay - epochGameDay) / timeScale x 86,400,000`.
 * [timeScale] is game days per real day (24, so 1 game day = 1 real hour).
 */
data class GameClock(val epochRealMs: Long, val epochGameDay: Double, val timeScale: Double) {
    fun realMsFor(gameDay: Double): Long =
        epochRealMs + ((gameDay - epochGameDay) / timeScale * MS_PER_DAY).toLong()

    fun gameDayAt(realMs: Long): Double =
        epochGameDay + (realMs - epochRealMs).toDouble() / MS_PER_DAY * timeScale

    private companion object {
        const val MS_PER_DAY = 86_400_000.0
    }
}
