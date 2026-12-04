package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/** One break-in lockout: after a miss at a station the company cannot try again until game day [untilDay]. */
data class Lockout(val stationId: String, val untilDay: Double)

/**
 * `/research` `breakIns` (Update 105/106): files copied, each lockout, tries left today, and the file counts the game names
 * (`total` for the Curie files, `cameronTotal` for the Cameron files). Read live on 3 Dec 2026: files [], one lockout (curie), triesLeft 1.
 */
data class BreakIns(
    val files: List<String>,
    val lockouts: List<Lockout>,
    val triesLeft: Int?,
    val total: Int?,
    val cameronTotal: Int?,
)

object BreakInParse {
    fun parse(root: JSONObject): BreakIns? {
        val o = root.optJSONObject("breakIns") ?: return null
        val files = ArrayList<String>()
        o.optJSONArray("files")?.let { a -> for (i in 0 until a.length()) a.opt(i)?.let { files += if (it is JSONObject) it.optString("id", it.toString()) else it.toString() } }
        val locks = ArrayList<Lockout>()
        o.optJSONArray("lockouts")?.let { a ->
            for (i in 0 until a.length()) {
                val l = a.optJSONObject(i) ?: continue
                val id = l.optString("stationId", "")
                val day = l.optDouble("untilDay", Double.NaN)
                if (id.isNotEmpty() && !day.isNaN()) locks += Lockout(id, day)
            }
        }
        fun int(k: String) = if (o.has(k) && !o.isNull(k)) o.optInt(k) else null
        return BreakIns(files, locks, int("triesLeft"), int("total"), int("cameronTotal"))
    }
}

object BreakInNames {
    fun station(id: String): String = GameText.tidy(id).replaceFirstChar { it.uppercase() }

    /** The five military techs that need a file copied in a break-in at Cameron Shipworks (Update 106). */
    val CAMERON_TECHS = listOf("nuclear_warheads", "cluster_warheads", "strike_craft", "spaced_armor", "low_observable_hulls")

    /** Cameron techs not yet known (companies that knew them before Update 106 keep them). */
    fun cameronMissing(known: Set<String>): List<String> = CAMERON_TECHS.filter { it !in known }
}

/** One alert when a break-in lockout ends. The first look only remembers; a lockout already past when first seen stays quiet. */
class BreakInWatch(private val store: Store? = null) {
    private val pending = LinkedHashMap<String, Double>() // stationId -> untilDay seen
    private var seeded = false
    private var lastTries: Int? = null
    /** Game day when a used try comes back (one game day after the try was used, seen live 3 Dec 2026: used 12519.11, back 12520.11); null when tries are available. */
    var nextTryDay: Double? = null
        private set

    init {
        runCatching {
            store?.loadState(STATE)?.let { s ->
                val o = JSONObject(s)
                seeded = o.optBoolean("seeded")
                lastTries = if (o.has("tries")) o.optInt("tries") else null
                nextTryDay = if (o.has("next")) o.optDouble("next") else null
                o.optJSONObject("pending")?.let { m -> for (k in m.keys()) pending[k] = m.getDouble(k) }
            }
        }
    }

    fun update(b: BreakIns?, clock: GameClock?, nowMs: Long): List<Alert> {
        if (b == null || clock == null) return emptyList()
        val day = clock.gameDayAt(nowMs)
        val out = ArrayList<Alert>()
        var changed = !seeded
        // a lockout we knew about whose time has come: one alert, then forget it
        for ((id, until) in pending.toMap()) {
            if (day >= until) {
                out += Alert(
                    "breakin_lockout_end", Priority.NORMAL, "${BreakInNames.station(id)} break-in lockout is over",
                    "You can try a break-in at ${BreakInNames.station(id)} again.${b.triesLeft?.let { " Tries left: $it." } ?: ""}",
                    day, nowMs, "breakin:$id:$until", "research check", "Research",
                )
                pending.remove(id)
                changed = true
            } else if (b.lockouts.none { it.stationId == id }) {
                pending.remove(id) // the game dropped it early: nothing to wait for
                changed = true
            }
        }
        for (l in b.lockouts) {
            if (l.untilDay > day && pending[l.stationId] != l.untilDay) {
                pending[l.stationId] = l.untilDay
                changed = true
            }
        }
        // tries are back: they were used up (0 left) and the game gives some again (daily reset)
        b.triesLeft?.let { t ->
            val before = lastTries
            // a try was used: say so quietly, and remember when the first one comes back (one game day later)
            if (seeded && before != null && t < before) {
                if (t == 0) nextTryDay = day + 1.0
                val back = if (t == 0) {
                    val at = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(clock.realMsFor(day + 1.0)))
                    " Next try about $at (one game day after you used it)."
                } else ""
                out += Alert(
                    "breakin_used", Priority.LOW, "Break-in try used",
                    "You used a break-in try. $t left.$back", day, nowMs, "breakin_used:${nowMs / 60_000}", "research check", "Research",
                )
                changed = true
            }
            if (t > 0 && nextTryDay != null) { nextTryDay = null; changed = true }
            if (seeded && before != null && before == 0 && t > 0) {
                out += Alert(
                    "breakin_tries", Priority.LOW, "Break-in tries are back",
                    "You have $t break-in ${if (t == 1) "try" else "tries"} left.${if (b.lockouts.any { it.untilDay > day }) " A station lockout is still running (see the Calendar)." else ""}",
                    day, nowMs, "breakin_tries:${day.toInt()}", "research check", "Research",
                )
            }
            if (before != t) { lastTries = t; changed = true }
        }
        seeded = true
        if (changed) save()
        return out
    }

    private fun save() {
        val m = JSONObject()
        pending.forEach { (k, v) -> m.put(k, v) }
        runCatching { store?.saveState(STATE, JSONObject().put("seeded", seeded).put("pending", m).also { o -> lastTries?.let { o.put("tries", it) }; nextTryDay?.let { o.put("next", it) } }.toString()) }
    }

    companion object {
        const val STATE = "breakin"
    }
}

/** What the "At a glance" card shows; saved by the Runner and read by the Calendar screen. */
object GlanceD7 {
    const val STATE = "glance_d7"

    fun json(uegStanding: Double?, uegTier: String?, b: BreakIns?, cameronMissing: List<String>, tz: Long, nextTryDay: Double? = null): String {
        val o = JSONObject()
        if (uegStanding != null) o.put("uegStanding", uegStanding)
        if (uegTier != null) o.put("uegTier", uegTier)
        if (b != null) {
            o.put("triesLeft", b.triesLeft ?: JSONObject.NULL)
            o.put("files", b.files.size)
            o.put("total", b.total ?: JSONObject.NULL)
            o.put("cameronTotal", b.cameronTotal ?: JSONObject.NULL)
            o.put("lockouts", JSONArray().also { a -> b.lockouts.forEach { a.put(JSONObject().put("stationId", it.stationId).put("untilDay", it.untilDay)) } })
        }
        if (nextTryDay != null) o.put("nextTryDay", nextTryDay)
        o.put("cameronMissing", JSONArray().also { a -> cameronMissing.forEach { a.put(it) } })
        o.put("at", tz)
        return o.toString()
    }
}
