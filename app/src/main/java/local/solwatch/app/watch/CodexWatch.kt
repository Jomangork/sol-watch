package local.solwatch.app.watch

import org.json.JSONObject

/*
 * 0.5.1d8: codex finds. `/discoveries` `codex.finds[]` lists a site we found but have not recovered (recoveredDay null;
 * recoverEndDay null = waiting, set = recovering). The same read the app already makes for the hostile marks, every half hour.
 * SAMPLED (83 saved replies, Nov to Dec 2026): waiting finds can sit for days (three at Ceres orbit waited over a day), and
 * a recovery takes about 3 game days (3 real hours). NOT RUN live: a real new find. `present` is ignored (meaning unknown).
 * A faction `codex_recover` offer cannot be completed as a contract: it only says where a site is, so it is a quiet tip.
 */
data class CodexFind(val storyId: String, val what: String, val where: String, val placeId: String, val foundDay: Double, val recoverEndDay: Double?, val recoveredDay: Double?) {
    val done: Boolean get() = recoveredDay != null
    val recovering: Boolean get() = !done && recoverEndDay != null
}

/** A faction offer to recover a codex site (`/contracts` `codex_recover`). */
data class CodexTip(val storyId: String, val title: String, val expiresDay: Double?)

object CodexParse {
    fun finds(body: String): List<CodexFind>? {
        val arr = runCatching { JSONObject(body).optJSONObject("codex")?.optJSONArray("finds") }.getOrNull() ?: return null
        val out = ArrayList<CodexFind>()
        for (i in 0 until arr.length()) {
            val x = arr.optJSONObject(i) ?: continue
            val id = x.optString("storyId", "").ifEmpty { continue }
            fun num(k: String) = if (x.has(k) && !x.isNull(k)) x.optDouble(k).takeUnless { it.isNaN() } else null
            out += CodexFind(id, x.optString("what", ""), x.optString("where", ""), x.optString("placeId", ""), num("foundDay") ?: Double.NaN, num("recoverEndDay"), num("recoveredDay"))
        }
        return out
    }

    fun tips(offers: List<Offer>): List<CodexTip> =
        offers.filter { it.kind == "codex_recover" && !it.storyId.isNullOrEmpty() }.map { CodexTip(it.storyId!!, it.title, it.expiresDay) }
}

class CodexWatcher {
    private var seeded = false
    private var tipsSeeded = false
    /** storyId -> real ms when we first saw it open (not recovered); -1 once the waiting reminder went out. */
    private val open = LinkedHashMap<String, Long>()
    private val known = LinkedHashSet<String>()
    private val tipsSeen = LinkedHashSet<String>()

    private fun left(day: Double, clock: GameClock, nowMs: Long): String {
        val h = (clock.realMsFor(day) - nowMs) / 3_600_000.0
        return if (h <= 0) "due now" else "done in " + ResearchWatcher.durationText(h)
    }

    fun update(finds: List<CodexFind>, clock: GameClock?, nowMs: Long): List<Alert> {
        val day = clock?.gameDayAt(nowMs) ?: 0.0
        val out = ArrayList<Alert>()
        val first = !seeded
        for (f in finds) {
            val isNew = known.add(f.storyId)
            if (f.done) { open.remove(f.storyId); continue }
            if (isNew && !first) {
                val state = if (f.recovering && clock != null) "Recovering: ${left(f.recoverEndDay!!, clock, nowMs)}." else "Waiting to be recovered."
                out += Alert("codex_find", Priority.NORMAL, "New codex find${if (f.where.isNotEmpty()) " at ${f.where}" else ""}", "${f.what.replaceFirstChar { it.uppercase() }}. $state", day, nowMs, "codex:find:${f.storyId}", "/discoveries", "Craft")
            }
            if (!open.containsKey(f.storyId)) open[f.storyId] = if (first) -1L else nowMs // already waiting at the first look: no reminder
            val since = open[f.storyId] ?: continue
            if (since > 0 && !f.recovering && nowMs - since >= WAIT_REMIND_MS) {
                open[f.storyId] = -1L
                reminded += f.storyId
                out += Alert("codex_waiting", Priority.LOW, "Codex find still waiting${if (f.where.isNotEmpty()) " at ${f.where}" else ""}", "${f.what.replaceFirstChar { it.uppercase() }} has been found for ${WAIT_REMIND_MS / 3_600_000L} hours and nobody is recovering it.", day, nowMs, "codex:wait:${f.storyId}", "/discoveries", "Craft")
            }
        }
        open.keys.retainAll(finds.map { it.storyId }.toSet())
        reminded.retainAll(open.keys)
        seeded = true
        return out
    }

    /** Faction offers to recover a site we have not found: a quiet tip about where it is. First look is silent. */
    fun tips(tips: List<CodexTip>, clock: GameClock?, nowMs: Long): List<Alert> {
        val day = clock?.gameDayAt(nowMs) ?: 0.0
        val out = ArrayList<Alert>()
        for (t in tips) {
            if (t.storyId in known) { tipsSeen += t.storyId; continue } // already one of our finds
            if (tipsSeen.add(t.storyId) && tipsSeeded) {
                out += Alert("codex_tip", Priority.LOW, "A faction points at a codex site", "${t.title}. A tip only: this cannot be completed as a contract; you can intercept and collect it yourself.", day, nowMs, "codex:tip:${t.storyId}", "/contracts", "Contracts")
            }
        }
        tipsSeeded = true
        return out
    }

    /** Amber lines for finds that have waited past the reminder time and are still not being recovered. */
    fun attentionLines(finds: List<CodexFind>): List<AttentionLine> =
        finds.filter { !it.done && !it.recovering && it.storyId in reminded }.map {
            AttentionLine("codex", "Codex find waiting${if (it.where.isNotEmpty()) " at ${it.where}" else ""}", "${it.what.replaceFirstChar { c -> c.uppercase() }}: found, not being recovered.", amber = true, key = "codex:${it.storyId}", snooze = true)
        }

    private val reminded = LinkedHashSet<String>()

    fun snapshotJson(): String = JSONObject()
        .put("seeded", seeded).put("tipsSeeded", tipsSeeded)
        .put("open", JSONObject().also { o -> open.forEach { (k, v) -> o.put(k, v) } })
        .put("known", org.json.JSONArray(known.toList())).put("reminded", org.json.JSONArray(reminded.toList())).put("tips", org.json.JSONArray(tipsSeen.toList())).toString()

    companion object {
        const val WAIT_REMIND_MS = 6L * 3_600_000L

        fun restore(json: String): CodexWatcher = CodexWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded"); w.tipsSeeded = o.optBoolean("tipsSeeded")
                o.optJSONObject("open")?.let { m -> for (k in m.keys()) w.open[k] = m.optLong(k) }
                o.optJSONArray("known")?.let { a -> for (i in 0 until a.length()) w.known += a.optString(i) }
                o.optJSONArray("reminded")?.let { a -> for (i in 0 until a.length()) w.reminded += a.optString(i) }
                o.optJSONArray("tips")?.let { a -> for (i in 0 until a.length()) w.tipsSeen += a.optString(i) }
            }
        }
    }
}
