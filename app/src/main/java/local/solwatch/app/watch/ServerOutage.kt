package local.solwatch.app.watch

import org.json.JSONObject

/**
 * A long game-server outage (like the 502s of 9 Dec, about 5 h 50 min), told once: "Game server down since 5:35 AM" after the reads
 * have failed for [AFTER_MS] while the phone itself was fine, then "Game server back, down 5 h 50 min" when a read works again.
 * Failures while the phone is offline never count (and clear a streak that had not been announced yet). Pure: the caller gives the
 * times and the phone verdict; [stamp] writes a time the way the user chose (12 or 24 hour).
 */
class ServerOutage(
    private var downSinceMs: Long? = null,
    private var announced: Boolean = false,
) {
    /** What to tell the user: the title and text of one alert. */
    data class Notice(val kind: String, val title: String, val text: String)

    /** A read failed ([phoneOffline]: the phone has no connection, so not the game's fault). Returns the "down" notice once per outage. */
    fun failed(nowMs: Long, phoneOffline: Boolean, stamp: (Long) -> String): Notice? {
        if (phoneOffline) {
            if (!announced) downSinceMs = null
            return null
        }
        val since = downSinceMs ?: nowMs.also { downSinceMs = it }
        if (announced || nowMs - since < AFTER_MS) return null
        announced = true
        return Notice("server_down_long", "Game server down since ${stamp(since)}", "The game server has not been answering for ${duration(nowMs - since)}. Alerts may be late until it is back.")
    }

    /** A read worked. Returns the "back" notice when an outage had been announced; either way the streak ends. */
    fun worked(nowMs: Long, stamp: (Long) -> String): Notice? {
        val since = downSinceMs
        val told = announced
        downSinceMs = null
        announced = false
        if (!told || since == null) return null
        return Notice("server_back_long", "Game server back, down ${duration(nowMs - since)}", "The game server is answering again. It was down since ${stamp(since)}.")
    }

    fun snapshotJson(): String = JSONObject().put("announced", announced).also { o -> downSinceMs?.let { o.put("since", it) } }.toString()

    companion object {
        const val STATE = "server_outage"

        /** Real time the failures must last before the outage is announced. */
        const val AFTER_MS = 15 * 60_000L

        fun restore(json: String): ServerOutage {
            val o = JSONObject(json)
            return ServerOutage(if (o.has("since")) o.getLong("since") else null, o.optBoolean("announced", false))
        }

        /** "5 h 50 min", "40 min", "2 d 3 h": plain, never rounded down to nothing. */
        fun duration(ms: Long): String {
            val minutes = maxOf(0L, ms) / 60_000
            val hours = minutes / 60
            return when {
                minutes < 1 -> "under a minute"
                hours < 1 -> "$minutes min"
                hours < 48 -> if (minutes % 60 == 0L) "$hours h" else "$hours h ${minutes % 60} min"
                else -> "${hours / 24} d ${hours % 24} h"
            }
        }
    }
}
