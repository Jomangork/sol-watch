package local.solwatch.app.watch

import org.json.JSONObject
import java.util.Locale

/*
 * d37: faction standing "left today". The game's `/factions` reply has `standingPaceToday`: the raw standing allowance used today,
 * by faction id (UEG is "ueg"). It is {} right after the reset, and a faction missing from it has used nothing.
 * Every faction resets at once at the game-day boundary that is a multiple of 24 (PROVEN 8 Dec: 10:02:50 UTC). Same boundary as new contracts.
 * Pure logic, no screen code; the screens pass in the time words.
 */
object StandingPace {
    /** The daily caps, in ONE place. d48: the exact values (API chat, 10 Dec: from the game's own formula, matching the API to every digit; FMR and the UEG were AT the cap). */
    const val FACTION_CAP = 5.545177444479562
    const val UEG_CAP = 3.9233170120469048
    const val UEG_ID = "ueg"

    /** A read this far above the cap is not believed (the cap may have changed): "left today" is hidden. */
    private const val OVER_TOLERANCE = 0.005

    /** Under this much left it is shown as maxed (it would print as 0.0). */
    private const val MAXED_BELOW = 0.05

    fun cap(id: String): Double = if (id == UEG_ID) UEG_CAP else FACTION_CAP

    /** The `standingPaceToday` map of a `/factions` reply: {} when it is empty, null when the field is missing (unknown, not "nothing used"). */
    fun parse(body: String): Map<String, Double>? {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val p = o.optJSONObject("standingPaceToday") ?: return null
        val m = LinkedHashMap<String, Double>()
        for (k in p.keys()) {
            val v = p.optDouble(k, Double.NaN)
            if (!v.isNaN()) m[k] = v
        }
        return m
    }

    /** The allowance left today for [id], or null when it cannot be told (no read, or use above the cap). Never negative. */
    fun left(id: String, used: Map<String, Double>?): Double? {
        if (used == null) return null
        val u = used[id] ?: 0.0
        val cap = cap(id)
        if (u > cap + OVER_TOLERANCE || u < 0.0) return null
        return (cap - u).coerceAtLeast(0.0)
    }

    fun isMaxed(left: Double?): Boolean = left != null && left < MAXED_BELOW

    /** The next game-day boundary that is a multiple of 24 after [nowMs], in real time. */
    fun nextResetMs(clock: GameClock, nowMs: Long): Long {
        val day = clock.gameDayAt(nowMs)
        var next = Math.ceil(day / 24.0) * 24.0
        if (next <= day) next += 24.0
        return clock.realMsFor(next)
    }

    /** The game day of that boundary (for a Calendar entry). */
    fun nextResetDay(clock: GameClock, nowMs: Long): Double {
        val day = clock.gameDayAt(nowMs)
        var next = Math.ceil(day / 24.0) * 24.0
        if (next <= day) next += 24.0
        return next
    }

    /** A saved read is only good until the reset it was read before; after that it is stale and nothing is shown. */
    fun usable(used: Map<String, Double>?, resetMs: Long?, nowMs: Long): Map<String, Double>? =
        if (used != null && resetMs != null && nowMs < resetMs) used else null

    /** "1.3 left today" or "maxed today"; null when unknown. */
    fun leftText(left: Double?): String? = when {
        left == null -> null
        isMaxed(left) -> "maxed today"
        else -> String.format(Locale.ROOT, "%.1f", left) + " left today"
    }

    /** One Home line: "WSA +64 · 1.3 left today" (just "WSA +64" when it cannot be told). Uses the real minus sign. */
    fun line(tag: String, value: Double, left: Double?): String {
        val n = Math.round(value).toInt()
        val num = if (n < 0) "−${-n}" else "+$n"
        return listOfNotNull("$tag $num", leftText(left)).joinToString(" · ")
    }

    /** The reset line: "Standing resets tomorrow 4:03 AM (in 17 h)" (d38: the day word replaces the cryptic "+1"). */
    fun footer(dayDistance: Int, timeText: String, awayText: String) = StandingRank.resetLine(dayDistance, timeText, awayText)

    /** The contract-board addition when a faction is maxed: "WSA standing is maxed until 4:03 AM". */
    fun maxedUntil(tag: String, timeText: String) = "$tag standing is maxed until $timeText"

    /** d47: faction id to its "maxed until" sentence for every faction (and the UEG) whose allowance is used up; empty when the read is unknown. */
    fun maxedNotes(used: Map<String, Double>?, timeText: String): Map<String, String> {
        if (used == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((id, tag) in Dash.TAGS + (UEG_ID to "UEG")) if (isMaxed(left(id, used))) out[id] = maxedUntil(tag, timeText)
        return out
    }
}
