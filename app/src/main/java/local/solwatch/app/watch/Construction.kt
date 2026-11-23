package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * Construction finished, from `/company` `workBills[]` (`{kind, ref, what, where, placeId, readyDay, upgrade, ...}`): shipyards,
 * habitat and site upgrades, new facilities. Refits (`refit`) and ship builds (`units`) are in the same list but the yard
 * watcher already announces those, so they are left out here. Pure logic. Rules:
 *  - the first look only records what is there (nothing is announced);
 *  - a job that leaves the list at or just before its ready time ([slackDays], the old bridge's 0.1 game day) is finished;
 *    one that leaves clearly earlier was cancelled or replaced and is not announced (as in the old app);
 *  - several finishing in the same read are ONE alert, one line each;
 *  - nothing fires twice (the key holds the job and its ready day), and the saved state survives a restart;
 *  - like the yard watcher, [nextDueMs] tells the scheduler when to read again, just after the next ready time (a few
 *    times a minute apart if the job is late), so the ordinary read can stay slow.
 * Not seen live yet (UNVERIFIED): what the list does when a job finishes (assumed: the entry disappears, as refits did not
 * contradict yet).
 */
class ConstructionWatcher(
    private val slackDays: Double = 0.1,
    private val slackMs: Long = 5_000,
    private val retryMs: Long = 60_000,
    private val maxRetries: Int = 5,
) {
    private var seeded = false
    private val known = LinkedHashMap<String, WorkBill>()
    private val lateChecks = HashMap<String, Int>()

    fun update(bills: List<WorkBill>, clock: GameClock?, nowMs: Long): List<Alert> {
        if (clock == null) return emptyList()
        val gameNow = clock.gameDayAt(nowMs)
        val current = LinkedHashMap<String, WorkBill>().also { m -> bills.filter { it.kind !in YARD_KINDS }.forEach { m[keyOf(it)] = it } }
        val done = ArrayList<Pair<String, WorkBill>>()
        if (seeded) {
            for ((key, bill) in known) if (key !in current && bill.readyDay - gameNow <= slackDays) done += key to bill
        }
        for ((key, bill) in current) {
            val late = clock.realMsFor(bill.readyDay) + slackMs <= nowMs
            if (late) lateChecks[key] = (lateChecks[key] ?: 0) + 1 else lateChecks.remove(key)
        }
        lateChecks.keys.retainAll(current.keys)
        known.clear()
        known.putAll(current)
        seeded = true
        if (done.isEmpty()) return emptyList()

        val lines = done.map { (_, b) -> "${b.what.replaceFirstChar { it.uppercase() }}${if (b.where.isEmpty()) "" else " ${b.where}"}" }
        val key = "built:" + done.joinToString(",") { (k, b) -> "$k@${"%.3f".format(java.util.Locale.ROOT, b.readyDay)}" }
        return listOf(
            Alert(
                "construction_finished", Priority.NORMAL,
                if (done.size == 1) "Construction finished" else "${done.size} constructions finished",
                if (done.size == 1) "Finished: ${lines[0]}." else lines.joinToString("\n") { "• $it" },
                gameNow, nowMs, key, "/company", "Company",
            ),
        )
    }

    /** The next moment to read again (Unix ms): just after the earliest ready time. Null when nothing is being built. */
    fun nextDueMs(nowMs: Long, clock: GameClock?): Long? {
        if (clock == null) return null
        var best: Long? = null
        for ((key, bill) in known) {
            val due = clock.realMsFor(bill.readyDay) + slackMs
            val at = if (due > nowMs) due else if ((lateChecks[key] ?: 0) <= maxRetries) nowMs + retryMs else continue
            if (best == null || at < best) best = at
        }
        return best
    }

    private fun keyOf(b: WorkBill) = "${b.kind}|${b.ref}|${b.what}"

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put(
        "bills",
        JSONArray().also { arr ->
            known.values.forEach {
                arr.put(JSONObject().put("kind", it.kind).put("ref", it.ref).put("what", it.what).put("where", it.where).put("readyDay", it.readyDay))
            }
        },
    ).toString()

    companion object {
        private val YARD_KINDS = setOf("refit", "units")

        /** A damaged saved state starts fresh: the next read is a first look (silent). */
        fun restore(json: String): ConstructionWatcher = ConstructionWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                val arr = o.getJSONArray("bills")
                val loaded = LinkedHashMap<String, WorkBill>()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    val b = WorkBill(m.getString("kind"), m.getString("ref"), m.getString("what"), m.optString("where", ""), m.getDouble("readyDay"))
                    loaded[w.keyOf(b)] = b
                }
                w.known.putAll(loaded)
                w.seeded = o.optBoolean("seeded")
            }.onFailure { w.known.clear(); w.seeded = false }
        }
    }
}
