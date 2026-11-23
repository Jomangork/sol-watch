package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/*
 * Earth's ballot (from the `/factions` read the app already makes) and the daily login gift (`/account`, a tiny read).
 *  - Ballot: an alert when nominations open and when voting opens (only if we can take part), and a reminder 24 and 4 hours
 *    before voting closes while we have not voted. The same dates go on the Calendar.
 *  - Daily gift: one reminder per UTC day when the gift is not claimed, and a last call 3 hours before the UTC day ends,
 *    because a missed day ends the login streak.
 * Loudness comes from the alert kind and the user's levels, never from a symbol in the text.
 */

data class BallotState(
    val year: Int, val phase: String, val votingDay: Double?, val closesDay: Double?, val nextOpensDay: Double?,
    val options: List<String>, val canNominate: Boolean, val canVote: Boolean, val voted: Boolean, val nominated: Boolean,
) {
    val isNominations: Boolean get() = phase.contains("nominat", ignoreCase = true)
    val isVoting: Boolean get() = phase.contains("vot", ignoreCase = true)
}

object BallotParse {
    /** The ballot part of a `/factions` reply, or null when there is none. */
    @Throws(JSONException::class)
    fun parse(body: String): BallotState? {
        val o = JSONObject(body)
        val b = o.optJSONObject("ballot") ?: return null
        val mine = o.optJSONObject("ballotMine")
        val opts = ArrayList<String>()
        b.optJSONArray("options")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optString("id")?.takeIf { it.isNotEmpty() }?.let { opts += it } }
        fun day(k: String): Double? = if (b.has(k) && !b.isNull(k)) b.optDouble(k).takeIf { !it.isNaN() } else null
        return BallotState(
            b.optInt("year"), b.optString("phase"), day("votingDay"), day("closesDay"), day("nextOpensDay"), opts,
            mine?.optBoolean("canNominate", false) ?: false, mine?.optBoolean("canVote", false) ?: false,
            mine != null && !mine.isNull("vote") && mine.optString("vote").isNotEmpty(),
            mine != null && !mine.isNull("nomination") && mine.optString("nomination").isNotEmpty(),
        )
    }
}

class BallotWatcher(private val marksHours: List<Int> = listOf(24, 4)) {
    private var seeded = false
    private var phaseKey: String? = null
    private val handledMarks = LinkedHashMap<Int, Int>() // ballot year -> index of the last closing mark handled (-1 = none)

    fun update(b: BallotState?, clock: GameClock?, nowMs: Long): List<Alert> {
        if (b == null || clock == null) return emptyList()
        val out = ArrayList<Alert>()
        val gameNow = clock.gameDayAt(nowMs)
        fun alert(kind: String, title: String, text: String, key: String) =
            Alert(kind, Priority.NORMAL, title, text, gameNow, nowMs, key, "/factions", "Politics")
        val first = !seeded
        val key = "${b.year}:${b.phase}"
        if (!first && key != phaseKey) {
            if (b.isNominations && b.canNominate) {
                val until = b.votingDay?.let { clock.realMsFor(it) - nowMs }?.takeIf { it > 0 }?.let { " Voting opens in ${TimeSpan.words(it)}." } ?: ""
                out += alert("ballot_open", "Nominations are open", "You can put a proposal forward for Earth's ballot.$until", "ballot:$key")
            } else if (b.isVoting && b.canVote && !b.voted) {
                val closes = b.closesDay?.let { clock.realMsFor(it) - nowMs }?.takeIf { it > 0 }?.let { " Voting closes in ${TimeSpan.words(it)}." } ?: ""
                val opts = if (b.options.isEmpty()) "" else " Options: ${b.options.joinToString(", ") { GameText.tidy(it) }}."
                out += alert("ballot_open", "Voting is open", "You have not voted yet.$opts$closes", "ballot:$key")
            }
        }
        phaseKey = key

        // closing reminders: only while we can vote and have not
        val closesMs = b.closesDay?.let { clock.realMsFor(it) }
        if (b.isVoting && b.canVote && !b.voted && closesMs != null) {
            val hours = (closesMs - nowMs) / 3_600_000.0
            val crossed = if (hours <= 0) -1 else marksHours.indexOfLast { hours <= it }
            val before = handledMarks[b.year]
            if (before == null) handledMarks[b.year] = crossed // first sighting: marks already behind count as handled
            else if (crossed > before) {
                handledMarks[b.year] = crossed
                if (hours > 0) out += alert(
                    "ballot_closing", "Voting closes soon",
                    "Voting on Earth's ballot closes in ${TimeSpan.words(closesMs - nowMs)} and you have not voted.", "ballot:${b.year}:closing:${marksHours[crossed]}",
                )
            }
        }
        seeded = true
        return out
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put("phase", phaseKey ?: JSONObject.NULL)
        .put("marks", JSONObject().also { o -> handledMarks.forEach { (k, v) -> o.put(k.toString(), v) } }).toString()

    companion object {
        fun restore(json: String): BallotWatcher = BallotWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                w.phaseKey = if (o.isNull("phase")) null else o.getString("phase")
                o.optJSONObject("marks")?.let { m -> for (k in m.keys()) w.handledMarks[k.toInt()] = m.getInt(k) }
            }
        }
    }
}

/** The daily login gift. Days are UTC days counted since 1970, as the game counts them. */
data class GiftStreak(val day: Int?, val claimedDay: Long?)

object AccountParse {
    @Throws(JSONException::class)
    fun streak(body: String): GiftStreak? {
        val s = JSONObject(body).optJSONObject("streak") ?: return null
        return GiftStreak(
            if (s.has("day") && !s.isNull("day")) s.optInt("day") else null,
            if (s.has("claimedDay") && !s.isNull("claimedDay")) s.optLong("claimedDay") else null,
        )
    }
}

class DailyGiftWatcher(private val lastCallHours: Int = 3) {
    private var remindedDay = -1L
    private var lastCallDay = -1L

    fun update(s: GiftStreak?, nowMs: Long): List<Alert> {
        val claimed = s?.claimedDay ?: return emptyList()
        val today = Math.floorDiv(nowMs, DAY_MS)
        if (claimed >= today) return emptyList() // already claimed today
        val out = ArrayList<Alert>()
        val streakText = s.day?.let { " Login streak: $it days." } ?: ""
        fun alert(kind: String, title: String, text: String) =
            Alert(kind, Priority.NORMAL, title, text, 0.0, nowMs, "$kind:$today", "/account", "Company")
        if (remindedDay != today) {
            remindedDay = today
            out += alert("daily_gift", "Daily gift not claimed", "Your daily login gift is not claimed yet today.$streakText")
        }
        val leftMs = (today + 1) * DAY_MS - nowMs
        if (leftMs <= lastCallHours * 3_600_000L && lastCallDay != today) {
            lastCallDay = today
            out += alert("daily_gift_last", "Daily gift: last call", "Your daily login gift is still not claimed and the day ends in ${TimeSpan.words(leftMs)}.$streakText A missed day ends the streak.")
        }
        return out
    }

    /** When the last-call mark falls today (Unix ms), if still ahead; used to read the account again just then. */
    fun nextDueMs(nowMs: Long): Long? {
        val today = Math.floorDiv(nowMs, DAY_MS)
        if (lastCallDay == today) return null
        val mark = (today + 1) * DAY_MS - lastCallHours * 3_600_000L
        return mark.takeIf { it > nowMs }
    }

    fun snapshotJson(): String = JSONObject().put("reminded", remindedDay).put("lastCall", lastCallDay).toString()

    companion object {
        const val DAY_MS = 86_400_000L

        fun restore(json: String): DailyGiftWatcher = DailyGiftWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.remindedDay = o.optLong("reminded", -1L)
                w.lastCallDay = o.optLong("lastCall", -1L)
            }
        }
    }
}
