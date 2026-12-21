package local.solwatch.app.watch

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/**
 * d43: what moved our score today. PROVEN rules (API chat, 9 Dec): the score is 5 per operation level and 5 per active craft (plus
 * kinds we do not count); fleet ships and brand-new sites add 0; the score can fall. We keep the two counts at the first read of the
 * board day (the same day as [ScoreDay], so the numbers match the "+N today" next to it) and say which of them moved.
 * Pure logic; the Runner saves the state, Home shows [text].
 */
object ScoreBreakdown {
    const val STATE = "score_counts"

    /** The sum of the levels of our sites in an `/industry` body (`industry.sites[].level`); null when the list is not there. */
    fun opLevels(industryBody: String): Int? {
        val sites = JSONObject(industryBody).optJSONObject("industry")?.optJSONArray("sites") ?: return null
        var sum = 0
        for (i in 0 until sites.length()) sum += sites.optJSONObject(i)?.optInt("level", 0) ?: 0
        return sum
    }

    /** Our craft that are working (status "active"); null while our company id is not known. */
    fun activeCraft(missions: List<CraftMission>, myId: Long?): Int? =
        if (myId == null) null else missions.count { it.companyId == myId && it.status == "active" }

    @Suppress("UNUSED_PARAMETER")
    private fun dayOf(nowMs: Long, zone: ZoneId) = BoardDay.key(nowMs) // d48: the board day, not the local day

    /**
     * The new state after reading [op] and/or [craft] (null = not read this time) at [nowMs]. A new local day starts empty, so each
     * count's baseline is its first read of that day.
     */
    fun next(stateJson: String?, nowMs: Long, op: Int?, craft: Int?, zone: ZoneId = ZoneId.systemDefault()): String {
        val today = dayOf(nowMs, zone)
        val old = runCatching { JSONObject(stateJson ?: "") }.getOrNull()?.takeIf { it.optString("date") == today }
        val o = JSONObject().put("date", today)
        for ((key, v) in listOf("op" to op, "craft" to craft)) {
            val base = if (old != null && old.has("base_$key")) old.optInt("base_$key") else v
            val cur = v ?: if (old != null && old.has(key)) old.optInt(key) else null
            if (base != null) o.put("base_$key", base)
            if (cur != null) o.put(key, cur)
        }
        return o.toString()
    }

    /** Change of one count today, or null when it is unknown (no baseline or no current read, or the state is from another day). */
    private fun change(o: JSONObject, key: String): Int? =
        if (o.has("base_$key") && o.has(key)) o.optInt(key) - o.optInt("base_$key") else null

    /** "operation levels -8 · active craft +1": only the kinds that moved; null when nothing moved or nothing is known. */
    fun text(stateJson: String?, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
        val o = runCatching { JSONObject(stateJson ?: return null) }.getOrNull() ?: return null
        if (o.optString("date") != dayOf(nowMs, zone)) return null
        val parts = listOfNotNull(
            change(o, "op")?.takeIf { it != 0 }?.let { "operation levels " + signed(it) },
            change(o, "craft")?.takeIf { it != 0 }?.let { "active craft " + signed(it) },
        )
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }

    /** "+3" or "-8" (a plain minus, so it reads the same in every font). */
    fun signed(n: Int): String = if (n >= 0) "+$n" else "-${-n}"

    /** The score change as Home writes it: "+40", "-40", with thousands commas; the minus is the typographic one used on the card. */
    fun signedScore(delta: Long): String =
        (if (delta >= 0) "+" else "−") + String.format(java.util.Locale.ROOT, "%,d", Math.abs(delta))
}
