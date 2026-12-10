package local.solwatch.app.watch

/** Small text rules for Home and the Timeline (d22, the owner's after-plan list). */
object HomeText {
    /**
     * The number on a faction standing chip: a space between the sign (or the Partner/Paragon star) and the number,
     * so "+ 13", "− 32", "✦ 97". The minus is the real minus sign, as wide as the plus.
     */
    fun chipText(value: Double, mark: String = ""): String {
        val n = Math.round(Math.abs(value)).toInt()
        return when {
            mark.isNotEmpty() -> "$mark ${Math.round(value).toInt()}" // en space: the star glyph sits tight, a plain space looked too narrow
            value < 0 && n != 0 -> "− $n"
            else -> "+ $n"
        }
    }

    const val DAY_MS = 24 * 3_600_000L
    const val WEEK_MS = 7 * DAY_MS
    const val YEAR_MS = 365 * DAY_MS

    /** Dated things more than a year away fold into one closed row at the bottom of Coming up. */
    fun isFar(atMs: Long, nowMs: Long): Boolean = atMs > nowMs + YEAR_MS

    /** Forecasts: the next 24 hours show as rows; the rest of the week sits behind one "more forecasts" row; later ones are left out. */
    fun <T> forecastSplit(items: List<T>, atMs: (T) -> Long, nowMs: Long): Pair<List<T>, List<T>> {
        val ahead = items.filter { atMs(it) >= nowMs }.sortedBy(atMs)
        return ahead.filter { atMs(it) <= nowMs + DAY_MS } to ahead.filter { atMs(it) > nowMs + DAY_MS && atMs(it) <= nowMs + WEEK_MS }
    }
}
