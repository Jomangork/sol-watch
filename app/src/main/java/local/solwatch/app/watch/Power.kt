package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the app itself caused in one clock hour. Everything here is measured by the app, none of it estimated. */
data class PowerBucket(
    val hour: Long, // epoch hours (epoch ms / 3,600,000)
    val cpuMs: Long = 0, // the app process's CPU time
    val wakeMs: Long = 0, // time the CPU was held awake by our wake lock
    val turns: Int = 0,
    val reads: Int = 0,
    val notModified: Int = 0,
    val wifiBytes: Long = 0,
    val mobileBytes: Long = 0,
    val upMs: Long = 0, // time the watcher was running
) {
    operator fun plus(o: PowerBucket) = PowerBucket(
        hour, cpuMs + o.cpuMs, wakeMs + o.wakeMs, turns + o.turns, reads + o.reads, notModified + o.notModified,
        wifiBytes + o.wifiBytes, mobileBytes + o.mobileBytes, upMs + o.upMs,
    )
}

/**
 * Hourly record of what the app causes: CPU time, time kept awake, turns, reads, data (Wi-Fi and mobile apart) and
 * running time. Pure logic; the Android service feeds it. Kept for [keepHours] hours (8 days by default).
 */
class PowerLog(private val keepHours: Int = 24 * 8) {
    private val buckets = java.util.TreeMap<Long, PowerBucket>()

    @Synchronized
    fun record(nowMs: Long, cpuMs: Long, wakeMs: Long, reads: Int, notModified: Int, bytes: Long, mobile: Boolean, upMs: Long) {
        val hour = nowMs / HOUR_MS
        val add = PowerBucket(
            hour, cpuMs.coerceAtLeast(0), wakeMs.coerceAtLeast(0), 1, reads.coerceAtLeast(0), notModified.coerceAtLeast(0),
            if (mobile) 0 else bytes.coerceAtLeast(0), if (mobile) bytes.coerceAtLeast(0) else 0, upMs.coerceAtLeast(0),
        )
        buckets[hour] = (buckets[hour] ?: PowerBucket(hour)) + add
        while (buckets.size > keepHours) buckets.pollFirstEntry()
    }

    /** The sum of every bucket that starts at or after [sinceMs]. */
    @Synchronized
    fun totals(sinceMs: Long): PowerBucket =
        buckets.values.filter { it.hour * HOUR_MS + HOUR_MS > sinceMs }.fold(PowerBucket(0)) { acc, b -> acc + b }

    @Synchronized
    fun buckets(): List<PowerBucket> = buckets.values.toList()

    @Synchronized
    fun snapshotJson(): String = JSONArray().also { arr ->
        buckets.values.forEach {
            arr.put(
                JSONObject().put("h", it.hour).put("cpu", it.cpuMs).put("wake", it.wakeMs).put("turns", it.turns).put("reads", it.reads)
                    .put("nm", it.notModified).put("wifi", it.wifiBytes).put("mob", it.mobileBytes).put("up", it.upMs),
            )
        }
    }.toString()

    companion object {
        const val HOUR_MS = 3_600_000L

        fun restore(json: String?, keepHours: Int = 24 * 8): PowerLog = PowerLog(keepHours).also { log ->
            runCatching {
                val arr = JSONArray(json ?: return@runCatching)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val h = o.getLong("h")
                    log.buckets[h] = PowerBucket(
                        h, o.optLong("cpu"), o.optLong("wake"), o.optInt("turns"), o.optInt("reads"), o.optInt("nm"),
                        o.optLong("wifi"), o.optLong("mob"), o.optLong("up"),
                    )
                }
            }
        }
    }
}

/** One stretch with the screen off: battery at the start and end, whether the phone was charging, and the settings in use. */
data class ScreenWindow(
    val startMs: Long, val startLevel: Int, val chargingStart: Boolean, val profile: String,
    val endMs: Long? = null, val endLevel: Int? = null, val chargingEnd: Boolean? = null,
) {
    val closed: Boolean get() = endMs != null
    val hours: Double get() = if (endMs == null) 0.0 else (endMs - startMs) / 3_600_000.0
    val dropPercent: Int? get() = endLevel?.let { startLevel - it }
}

/**
 * Screen-off stretches with the battery level at both ends. Only stretches that are long enough and never on the
 * charger say anything about quiet-time drain. This is the PHONE's total drain in those stretches (not the app's share);
 * grouping by the settings in use ([ScreenWindow.profile]) lets nights on different presets be compared.
 */
class ScreenWindowLog(private val max: Int = 60) {
    private val list = ArrayList<ScreenWindow>()

    @Synchronized
    fun screenOff(nowMs: Long, level: Int, charging: Boolean, profile: String) {
        if (list.lastOrNull()?.closed == false) list.removeAt(list.lastIndex) // a stale open one (the app was killed): drop it
        list += ScreenWindow(nowMs, level, charging, profile)
        while (list.size > max) list.removeAt(0)
    }

    @Synchronized
    fun screenOn(nowMs: Long, level: Int, charging: Boolean) {
        val open = list.lastOrNull()?.takeIf { !it.closed } ?: return
        list[list.lastIndex] = open.copy(endMs = nowMs, endLevel = level, chargingEnd = charging)
    }

    @Synchronized
    fun windows(): List<ScreenWindow> = list.toList()

    /** Closed, on battery at both ends, at least [minMs] long, and no rise in level. */
    @Synchronized
    fun usable(minMs: Long = 60 * 60_000L): List<ScreenWindow> = list.filter {
        it.closed && !it.chargingStart && it.chargingEnd == false && (it.endMs!! - it.startMs) >= minMs && (it.dropPercent ?: -1) >= 0
    }

    /** profile -> (number of usable windows, average percent per hour, total hours). */
    fun summaryByProfile(minMs: Long = 60 * 60_000L): Map<String, Triple<Int, Double, Double>> =
        usable(minMs).groupBy { it.profile }.mapValues { (_, ws) ->
            val hours = ws.sumOf { it.hours }
            val drop = ws.sumOf { it.dropPercent ?: 0 }
            Triple(ws.size, if (hours > 0) drop / hours else 0.0, hours)
        }

    @Synchronized
    fun snapshotJson(): String = JSONArray().also { arr ->
        list.forEach {
            arr.put(
                JSONObject().put("s", it.startMs).put("sl", it.startLevel).put("sc", it.chargingStart).put("p", it.profile)
                    .also { o -> it.endMs?.let { e -> o.put("e", e) }; it.endLevel?.let { e -> o.put("el", e) }; it.chargingEnd?.let { e -> o.put("ec", e) } },
            )
        }
    }.toString()

    companion object {
        fun restore(json: String?, max: Int = 60): ScreenWindowLog = ScreenWindowLog(max).also { log ->
            runCatching {
                val arr = JSONArray(json ?: return@runCatching)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    log.list += ScreenWindow(
                        o.getLong("s"), o.getInt("sl"), o.optBoolean("sc"), o.optString("p"),
                        if (o.has("e")) o.getLong("e") else null, if (o.has("el")) o.getInt("el") else null, if (o.has("ec")) o.getBoolean("ec") else null,
                    )
                }
            }
        }
    }
}

/** Words for the power numbers, shared by the report and the Settings card. */
object PowerText {
    fun lines(log: PowerLog, windows: ScreenWindowLog, nowMs: Long, androidNote: String): List<String> {
        val out = ArrayList<String>()
        fun block(name: String, b: PowerBucket) {
            if (b.turns == 0) {
                out += "$name: nothing recorded."
                return
            }
            val mb = (b.wifiBytes + b.mobileBytes) / 1_048_576.0
            val cached = if (b.reads > 0) 100.0 * b.notModified / b.reads else 0.0
            out += "$name: running %s, CPU %s, kept awake %s, %d turns, %d reads (%.0f%% unchanged), data %.2f MiB (Wi-Fi %.2f, mobile %.2f)".format(
                Locale.ROOT, span(b.upMs), span(b.cpuMs), span(b.wakeMs), b.turns, b.reads, cached, mb,
                b.wifiBytes / 1_048_576.0, b.mobileBytes / 1_048_576.0,
            )
        }
        block("Last 24 hours", log.totals(nowMs - 24 * 3_600_000L))
        block("Last 7 days", log.totals(nowMs - 7 * 24 * 3_600_000L))
        val busiest = log.buckets().filter { it.hour * 3_600_000L > nowMs - 24 * 3_600_000L }.maxByOrNull { it.wakeMs }
        if (busiest != null && busiest.turns > 0) {
            out += "Busiest hour (last 24 h): %s, kept awake %s, %d reads".format(Locale.ROOT, SimpleDateFormat("d MMM HH:00", Locale.ENGLISH).format(Date(busiest.hour * 3_600_000L)), span(busiest.wakeMs), busiest.reads)
        }
        val summary = windows.summaryByProfile()
        if (summary.isEmpty()) {
            out += "Screen-off battery windows: none long enough yet (they need 1 hour or more with the screen off and the phone not charging)."
        } else {
            out += "Screen-off battery drain (the PHONE's total, not the app's share), by settings in use:"
            summary.forEach { (profile, t) -> out += "  %s: %.2f%% an hour over %d window(s), %.1f hours".format(Locale.ROOT, profile, t.second, t.first, t.third) }
        }
        windows.windows().takeLast(5).forEach {
            out += "  window %s, %s, battery %d%% to %s%%, %s%s".format(
                Locale.ROOT, SimpleDateFormat("d MMM HH:mm", Locale.ENGLISH).format(Date(it.startMs)),
                if (it.closed) "%.1f h".format(Locale.ROOT, it.hours) else "still open", it.startLevel, it.endLevel?.toString() ?: "?",
                if (it.chargingStart || it.chargingEnd == true) "charging (not counted), " else "", it.profile,
            )
        }
        out += if (androidNote.isBlank()) "Android's own figure for the app: not entered." else "Android's own figure for the app (typed in by hand): ${androidNote.trim()}"
        return out
    }

    fun span(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 90 -> "${s}s"
            s < 5400 -> "${s / 60}m ${s % 60}s"
            else -> "${s / 3600}h ${(s % 3600) / 60}m"
        }
    }
}
