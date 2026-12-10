package local.solwatch.app.watch

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/**
 * Android removes all of an app's notifications when the app is updated (PROVEN on the emulator, 7 Dec 2026: a
 * "Contract complete" alert vanished on update). d33 keeps a copy of each alert notification while it is in the shade,
 * drops it once the user dismisses it, and after an update shows the ones still there again, silently.
 * The pure part ([ShadeList]) is tested; [ShadeMemory] is the thin Android side.
 */
data class ShadeItem(val id: Int, val title: String, val text: String, val lines: List<String>, val whenMs: Long)

object ShadeList {
    const val KEEP_MS = 24 * 3_600_000L
    const val MAX = 30
    const val RESTORED = "Restored after the app update"

    fun add(json: String?, item: ShadeItem): String {
        val list = parse(json).filter { it.id != item.id } + item
        return write(list.takeLast(MAX))
    }

    /** Keeps only what Android still shows ([active] ids); called while the app runs, never right after an update. */
    fun prune(json: String?, active: Set<Int>, nowMs: Long): String =
        write(parse(json).filter { it.id in active && nowMs - it.whenMs < KEEP_MS })

    /** What to show again after an update: recent ones that are not on screen any more. */
    fun toRestore(json: String?, active: Set<Int>, nowMs: Long): List<ShadeItem> =
        parse(json).filter { it.id !in active && nowMs - it.whenMs < KEEP_MS }

    fun parse(json: String?): List<ShadeItem> {
        val a = runCatching { JSONArray(json ?: return emptyList()) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { o ->
            ShadeItem(
                o.optInt("id"), o.optString("title"), o.optString("text"),
                o.optJSONArray("lines")?.let { l -> (0 until l.length()).map { l.optString(it) } }.orEmpty(), o.optLong("when"),
            )
        }
    }

    private fun write(list: List<ShadeItem>): String = JSONArray(list.map {
        JSONObject().put("id", it.id).put("title", it.title).put("text", it.text).put("lines", JSONArray(it.lines)).put("when", it.whenMs)
    }).toString()
}

class ShadeMemory(private val context: Context) {
    private val prefs = context.getSharedPreferences("shade_memory", Context.MODE_PRIVATE)
    private var lastPruneMs = 0L

    fun remember(n: PlannedNotification) {
        synchronized(LOCK) { prefs.edit().putString(KEY, ShadeList.add(prefs.getString(KEY, null), ShadeItem(n.id, n.title, n.text, n.lines, n.whenMs))).apply() }
    }

    private fun activeIds(): Set<Int>? = if (Build.VERSION.SDK_INT >= 23) runCatching {
        context.getSystemService(NotificationManager::class.java).activeNotifications.map { it.id }.toSet()
    }.getOrNull() else null

    /** At most once a minute: forget what the user dismissed. */
    fun pruneIfDue(nowMs: Long) {
        if (nowMs - lastPruneMs < 60_000L) return
        lastPruneMs = nowMs
        val active = activeIds() ?: return
        synchronized(LOCK) { prefs.edit().putString(KEY, ShadeList.prune(prefs.getString(KEY, null), active, nowMs)).apply() }
    }

    /**
     * At the start of watching: when the app was installed or updated since the last start (the package's update time
     * changed), show again, silently, what was in the shade before. Returns how many came back.
     */
    fun restoreAfterUpdate(show: (PlannedNotification) -> Boolean, nowMs: Long): Int {
        val updated = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        val seen = prefs.getLong(KEY_UPDATE, 0L)
        if (updated == seen) return 0
        prefs.edit().putLong(KEY_UPDATE, updated).apply()
        if (seen == 0L) return 0 // first run with this memory: nothing was kept before
        val active = activeIds() ?: emptySet()
        var n = 0
        synchronized(LOCK) {
            for (it in ShadeList.toRestore(prefs.getString(KEY, null), active, nowMs)) {
                val lines = if (it.lines.size > 1) it.lines + ShadeList.RESTORED else it.lines
                val ok = show(PlannedNotification(it.id, NotifyLevel.SILENT, it.title, it.text + "\n" + ShadeList.RESTORED, lines, it.whenMs, catchUp = false))
                if (ok) n++
            }
        }
        lastPruneMs = nowMs // give Android a minute before pruning against the restored ones
        return n
    }

    companion object {
        private const val KEY = "items"
        private const val KEY_UPDATE = "last_update_time"
        private val LOCK = Any()
    }
}
