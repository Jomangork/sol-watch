package local.solwatch.app.watch

import org.json.JSONObject

/*
 * 0.5.1d2: standing launches (`/craft` -> `standingLaunches[]`, the read the app already makes; no extra cost).
 * Fields used: id, label, request.launchRegionId, everyDays, skips, paused, queued.
 * Game rule (glossary `standing-launch`): a standing launch skips a period when its last launch is still waiting (weather or a busy pad);
 * 3 skipped periods in a row pause it, and it never restarts by itself: the player must press Start again.
 * Two alerts: skips reach 2 (Gentle, a warning) and paused (Loud). No weather forecast here; that is a later step.
 * The first look announces a launch that is already paused (once: the state is saved), but not a skip count.
 */

data class StandingLaunch(val id: Long, val label: String, val regionId: String, val everyDays: Double?, val skips: Int, val paused: Boolean)

object StandingLaunchParse {
    fun parse(body: String): List<StandingLaunch> {
        val arr = runCatching { JSONObject(body).optJSONArray("standingLaunches") }.getOrNull() ?: return emptyList()
        val out = ArrayList<StandingLaunch>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.has("id")) continue
            out += StandingLaunch(
                o.optLong("id"), o.optString("label"), o.optJSONObject("request")?.optString("launchRegionId").orEmpty(),
                if (o.has("everyDays") && !o.isNull("everyDays")) o.optDouble("everyDays") else null, o.optInt("skips", 0), o.optBoolean("paused", false),
            )
        }
        return out
    }
}

class StandingLaunchWatcher {
    private data class Saved(val skips: Int, val paused: Boolean)

    private val saved = HashMap<Long, Saved>()
    private var seeded = false

    fun update(items: List<StandingLaunch>, placeName: (String) -> String, clock: GameClock?, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val gameNow = clock?.gameDayAt(nowMs) ?: Double.NaN
        val seen = HashSet<Long>()
        for (s in items) {
            seen += s.id
            val old = saved[s.id]
            val wasPaused = old?.paused ?: false
            val oldSkips = old?.skips ?: 0
            val where = if (s.regionId.isEmpty()) "" else " from ${placeName(s.regionId)}"
            val name = s.label.ifEmpty { "Standing launch" }
            if (s.paused && !wasPaused) out += Alert(
                "standing_paused", Priority.URGENT, "Standing launch paused$where",
                "\"$name\"$where is paused after ${s.skips.coerceAtLeast(3)} skipped launches in a row (the last one was still waiting, from weather or a busy pad). It does not restart by itself: press Start again in the game.",
                gameNow, nowMs, "standing:paused:${s.id}:${s.skips}", "/craft", "Craft",
            )
            else if (seeded && !s.paused && s.skips >= 2 && oldSkips < 2) out += Alert(
                "standing_skips", Priority.NORMAL, "Standing launch has skipped ${s.skips}$where",
                "\"$name\"$where skipped ${s.skips} launches in a row because the last one was still waiting (weather or a busy pad). At 3 skips it pauses and needs a manual restart.",
                gameNow, nowMs, "standing:skips:${s.id}:${s.skips}", "/craft", "Craft",
            )
            saved[s.id] = Saved(s.skips, s.paused)
        }
        saved.keys.retainAll(seen)
        seeded = true
        return out
    }

    /** 0.5.1d3: for the "Needs you now" card: a paused standing launch stays a problem until the player presses Start (red, no dismiss). */
    fun attentionLines(items: List<StandingLaunch>, placeName: (String) -> String): List<AttentionLine> = items.filter { it.paused }.map { s ->
        val where = if (s.regionId.isEmpty()) "" else " from ${placeName(s.regionId)}"
        AttentionLine("standing", "Standing launch paused$where", "\"${s.label.ifEmpty { "Standing launch" }}\"$where is paused after skipped launches. Press Start again in the game.", key = "standing:${s.id}")
    }

    fun snapshotJson(): String {
        val m = JSONObject()
        saved.forEach { (k, v) -> m.put(k.toString(), JSONObject().put("s", v.skips).put("p", v.paused)) }
        return JSONObject().put("seeded", seeded).put("items", m).toString()
    }

    companion object {
        fun restore(json: String): StandingLaunchWatcher = StandingLaunchWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                val m = o.optJSONObject("items")
                if (m != null) for (k in m.keys()) {
                    val x = m.getJSONObject(k)
                    w.saved[k.toLong()] = Saved(x.optInt("s"), x.optBoolean("p"))
                }
            }
        }
    }
}
