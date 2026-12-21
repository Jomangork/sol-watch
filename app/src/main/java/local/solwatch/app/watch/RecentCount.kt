package local.solwatch.app.watch

/** d33: how many alerts the Home "Recent alerts" card lists when opened (Settings > Look): 5 or 10. */
object RecentCount {
    const val PREFS = "dash"
    const val KEY = "recent_count"
    val CHOICES = listOf(5, 10)
    const val DEFAULT = 5

    /** Anything that is not 10 means 5, so a bad saved value can never empty the card. */
    fun clamp(n: Int): Int = if (n == 10) 10 else DEFAULT

    fun load(context: android.content.Context): Int =
        clamp(context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getInt(KEY, DEFAULT))

    fun save(context: android.content.Context, n: Int) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putInt(KEY, clamp(n)).apply()
    }
}
