package local.solwatch.app.watch

/** One row of the alert history. */
data class StoredAlert(val id: Long, val alert: Alert, val savedAtMs: Long)

/** Which history rows to show. Every part is optional and they combine (all must match). Capital letters never matter. */
data class HistoryFilter(val topic: String? = null, val urgentOnly: Boolean = false, val query: String = "", val kind: String? = null) {
    fun matches(a: Alert): Boolean =
        (topic == null || a.topic.equals(topic, ignoreCase = true)) &&
            (kind == null || a.kind == kind) &&
            (!urgentOnly || a.priority == Priority.URGENT) &&
            (query.isBlank() || listOf(a.title, a.text, a.kind).any { it.contains(query.trim(), ignoreCase = true) })
}

/** How long the history is kept. */
object HistoryPolicy {
    const val MIN_DAYS = 7
    const val MAX_DAYS = 90
    const val DEFAULT_DAYS = 30
    val CHOICES = listOf(7, 14, 30, 60, 90)

    fun clampDays(days: Int): Int = days.coerceIn(MIN_DAYS, MAX_DAYS)
    fun cutoffMs(nowMs: Long, days: Int): Long = nowMs - clampDays(days) * 86_400_000L
}

/**
 * What the app remembers between runs: the alert history and each watcher's saved state (so a restart repeats nothing).
 * [MemoryStore] is for tests; [SqliteStore] is the real one on the phone.
 */
interface Store {
    /** Adds an alert to the history. The same [Alert.key] is only ever stored once (returns false if it was already there). */
    fun saveAlert(alert: Alert, savedAtMs: Long): Boolean

    /** Newest first. */
    fun recentAlerts(limit: Int): List<StoredAlert>

    /** d36: one saved alert by its [Alert.key] (the full-text view opened from a notification, the Timeline, Home or the widget); null when it is gone. */
    fun alertByKey(key: String): StoredAlert? = recentAlerts(Int.MAX_VALUE).firstOrNull { it.alert.key == key }

    /** Keeps only the newest [keep] alerts; returns how many were removed. */
    fun prune(keep: Int): Int

    /** Newest first, only rows that match [filter]. */
    fun search(filter: HistoryFilter, limit: Int): List<StoredAlert> =
        recentAlerts(Int.MAX_VALUE).filter { filter.matches(it.alert) }.take(limit)

    /** Removes rows saved before [cutoffMs]; returns how many were removed. */
    fun pruneOlderThan(cutoffMs: Long): Int = 0

    fun countAlerts(): Int = recentAlerts(Int.MAX_VALUE).size

    /** Newest first: alerts at or after [sinceMs] that are not Chat (so a busy global chat cannot push the rest out of a fixed-size list). */
    fun alertsSinceExceptChat(sinceMs: Long, limit: Int = 2_000): List<StoredAlert> =
        recentAlerts(Int.MAX_VALUE).filter { it.alert.realMs >= sinceMs && !it.alert.topic.equals("Chat", ignoreCase = true) }.take(limit)

    /** How many alerts are at or after [sinceMs], not counting those of kind [exceptKind]. */
    fun countAlertsSince(sinceMs: Long, exceptKind: String? = null): Int =
        recentAlerts(Int.MAX_VALUE).count { it.alert.realMs >= sinceMs && it.alert.kind != exceptKind }

    /** Runs [block] as one unit of writes (the real store makes it one transaction, so the disk is synced once). */
    fun <T> inTransaction(block: () -> T): T = block()

    fun loadState(name: String): String?
    fun saveState(name: String, json: String)
}

class MemoryStore : Store {
    private val rows = ArrayList<StoredAlert>()
    private val states = HashMap<String, String>()
    private var nextId = 1L

    override fun saveAlert(alert: Alert, savedAtMs: Long): Boolean {
        if (rows.any { it.alert.key == alert.key }) return false
        rows += StoredAlert(nextId++, alert, savedAtMs)
        return true
    }

    override fun recentAlerts(limit: Int): List<StoredAlert> =
        rows.sortedWith(compareByDescending<StoredAlert> { it.alert.realMs }.thenByDescending { it.id }).take(limit)

    override fun prune(keep: Int): Int {
        val drop = rows.sortedWith(compareByDescending<StoredAlert> { it.alert.realMs }.thenByDescending { it.id }).drop(keep)
        rows.removeAll(drop.toSet())
        return drop.size
    }

    override fun pruneOlderThan(cutoffMs: Long): Int {
        val old = rows.filter { it.savedAtMs < cutoffMs }
        rows.removeAll(old.toSet())
        return old.size
    }

    override fun loadState(name: String): String? = states[name]
    override fun saveState(name: String, json: String) {
        states[name] = json
    }
}
