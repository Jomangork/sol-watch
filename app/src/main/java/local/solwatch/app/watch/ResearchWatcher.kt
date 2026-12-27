package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Turns the research reads into alerts. Pure logic: no network, no Android, no clock of its own, so it is tested
 * by replaying data. The behaviour is the old bridge's `ResearchWatcher`, kept on purpose, with fire-once keys
 * and a due time the scheduler can sleep until instead of polling for it.
 *
 *  - The first update only records a baseline (no alerts), so installing or restarting never floods.
 *  - A tech newly in the known list = finished. A new job in the lab = started.
 *  - Lab empty after a finish: if nothing is queued, one "lab idle" alert at once; if something is queued, wait
 *    [graceMs] (the game takes about 3 minutes to start the next item) and alert only if it still hasn't started.
 *  - A job vanishing with no finish = stopped.
 *  - [warnMs] before the current job completes: one "ending soon" alert, dropped if the job changes first.
 *
 * Call [update] after each read of `/research` and `/company`, and [tick] when [nextDueMs] arrives.
 * Persist [snapshotJson] and bring it back with [restore] so a restart repeats nothing.
 * Priorities are provisional: the final alert list is chosen later with the owner.
 */
class ResearchWatcher(
    private val graceMs: Long = 180_000,
    private val warnMs: Long = 900_000,
    private val maxFired: Int = 500,
) {
    private var seeded = false
    private var known: Set<String> = emptySet()
    private var currentTechId: String? = null
    private var currentStartDay: Double? = null
    private var currentCompleteDay: Double? = null
    private var warn: Warn? = null
    private var idleWait: IdleWait? = null
    private var pendingStart: PendingStart? = null
    private var pendingStop: PendingStop? = null
    private var lastQueue: List<QueuedTech> = emptyList()
    private val fired = LinkedHashSet<String>()

    private data class Warn(val techId: String, val completeDay: Double, val atMs: Long, val completeMs: Long)
    private data class IdleWait(val finished: List<String>, val sinceMs: Long)

    /** The running project vanished without being listed as finished: held a little, because a new project may follow (one switched alert) or the finish may just be listed late. */
    private data class PendingStop(val techId: String, val startDay: Double?, val sinceMs: Long, val completeDay: Double = Double.NaN)

    /** A new project started right after another one, before the game listed the old one as finished: held back so both go out as ONE alert. */
    private data class PendingStart(val prevTechId: String, val techId: String, val text: String, val gameDay: Double, val realMs: Long, val key: String, val sinceMs: Long, val prevCompleteDay: Double = Double.NaN)

    /** New data arrived. Returns the alerts that should fire now (possibly none). */
    fun update(
        snapshot: ResearchSnapshot,
        queue: List<QueuedTech>,
        names: TechNames,
        clock: GameClock,
        nowMs: Long,
    ): List<Alert> {
        val job = snapshot.job
        val techId = job?.techId
        val out = ArrayList<Alert>()
        val gameNow = clock.gameDayAt(nowMs)

        if (!seeded) {
            known = snapshot.known
            currentTechId = techId
            currentStartDay = job?.startDay
            currentCompleteDay = job?.completeDay
            lastQueue = queue
            scheduleWarning(job, clock)
            seeded = true
            return emptyList()
        }

        val finishedIds = (snapshot.known - known).sorted()
        val startedNew = job != null && (techId != currentTechId || job.startDay != currentStartDay)
        val startText = if (startedNew && job != null) {
            val hours = job.completeDay - job.startDay
            val left = job.completeDay - gameNow
            // 0.5.1d8: a project the game moved up from the second slot began long ago: say what is left, not its full length
            if (!job.startDay.isNaN() && gameNow - job.startDay > 0.25 && !left.isNaN() && left > 0) "Already running: ${names.name(job.techId)}. About ${durationText(left)} left."
            else "Started ${names.name(job.techId)}.${if (hours.isNaN()) "" else " Done in ${durationText(hours)}."}"
        } else null
        var startMerged = false

        if (finishedIds.isNotEmpty()) {
            val nothingElse = job == null && queue.isEmpty()
            val label = finishedIds.joinToString(", ") { names.name(it) }
            if (nothingElse) {
                out += make(
                    "research_idle", Priority.NORMAL, "Research lab idle",
                    "$label finished and nothing else started. The lab is idle: queue new research.",
                    gameNow, nowMs, "research:idle:${finishedIds.joinToString(",")}",
                )
            } else {
                val title = if (finishedIds.size == 1) "Research finished" else "${finishedIds.size} research projects finished"
                // one alert for "finished" and "the next one started": the start from this look, or the one held back from a look just before
                val next = if (startedNew) startText else pendingStart?.text
                if (next != null) startMerged = true
                pendingStart = null
                pendingStop = null // the project did finish: it was only listed late
                out += make(
                    "research_finished", Priority.NORMAL, title, if (next != null) "$label finished. $next" else "$label finished.",
                    gameNow, nowMs, "research:finished:${finishedIds.joinToString(",")}",
                )
            }
        }

        if (startedNew && job != null && !startMerged) {
            val gd = job.startDay.takeUnless { it.isNaN() } ?: gameNow
            val rm = if (job.startDay.isNaN()) nowMs else clock.realMsFor(job.startDay)
            val key = "research:started:${job.techId}:${r3(job.startDay)}"
            val stop = pendingStop
            if (stop != null && finishedIds.isEmpty()) {
                pendingStop = null
                if (stop.techId == job.techId) {
                    out += make("research_started", Priority.LOW, "Research started", startText ?: "", gd, rm, key)
                } else if (ranItsCourse(stop.completeDay, stop.sinceMs, clock)) {
                    // it ran to its due time but was never listed as finished (a failure investigation is not): say it finished
                    out += make("research_finished", Priority.NORMAL, "Research finished", "${names.name(stop.techId)} finished. ${startText ?: ""}".trim(), gd, rm, key.replace("research:started:", "research:finished:"))
                } else {
                    // stopped, then something else started: ONE alert
                    out += make("research_switched", Priority.NORMAL, "Research switched", "Stopped ${names.name(stop.techId)}. ${startText ?: ""}".trim(), gd, rm, key.replace("research:started:", "research:switched:"))
                }
            } else if (currentTechId != null && currentTechId != job.techId && finishedIds.isEmpty()) {
                // the old project was replaced by a new one but is not listed as finished yet: wait a little for it, then say what happened in one alert
                pendingStart = PendingStart(currentTechId!!, job.techId, startText ?: "Started ${names.name(job.techId)}.", gd, rm, key, nowMs, currentCompleteDay ?: Double.NaN)
            } else {
                out += make("research_started", Priority.LOW, "Research started", startText ?: "", gd, rm, key)
            }
        }

        if (job != null) {
            idleWait = null
        } else {
            if (finishedIds.isNotEmpty() && queue.isNotEmpty()) {
                idleWait = IdleWait(finishedIds, nowMs)
            } else if (finishedIds.isEmpty() && currentTechId != null) {
                if (pendingStop == null) pendingStop = PendingStop(currentTechId!!, currentStartDay, nowMs, currentCompleteDay ?: Double.NaN)
            }
            val waiting = idleWait
            if (waiting != null && queue.isEmpty()) {
                out += idleAlert(waiting, queue, names, clock, nowMs)
                idleWait = null
            }
        }

        known = snapshot.known
        currentTechId = techId
        currentStartDay = job?.startDay
            currentCompleteDay = job?.completeDay
        lastQueue = queue
        scheduleWarning(job, clock)
        return fireOnce(out)
    }

    /** Time passed. Returns alerts that were waiting on the clock (the ending-soon warning, the idle grace period). */
    fun tick(nowMs: Long, names: TechNames, clock: GameClock): List<Alert> {
        val out = ArrayList<Alert>()
        val gameNow = clock.gameDayAt(nowMs)

        warn?.let { w ->
            if (nowMs >= w.atMs) {
                warn = null
                if (nowMs < w.completeMs) {
                    val minutes = max(1L, ceil((w.completeMs - nowMs) / 60_000.0).toLong())
                    out += make(
                        "research_ending_soon", Priority.NORMAL, "Research ending soon",
                        "${names.name(w.techId)} completes in about $minutes minute${if (minutes == 1L) "" else "s"}.",
                        gameNow, nowMs, warnKey(w.techId, w.completeDay),
                    )
                } else {
                    fired.add(warnKey(w.techId, w.completeDay)) // already past: never announce a warning late
                }
            }
        }

        idleWait?.let { w ->
            if (nowMs - w.sinceMs >= graceMs) {
                idleWait = null
                out += idleAlert(w, lastQueue, names, clock, nowMs)
            }
        }

        pendingStart?.let { p ->
            if (nowMs - p.sinceMs >= graceMs) {
                pendingStart = null // the old project never showed as finished: it was replaced by another (or ran to its due time unlisted), so say which, once
                if (ranItsCourse(p.prevCompleteDay, p.sinceMs, clock)) {
                    out += make("research_finished", Priority.NORMAL, "Research finished", "${names.name(p.prevTechId)} finished. ${p.text}", p.gameDay, p.realMs, p.key.replace("research:started:", "research:finished:"))
                } else out += make("research_switched", Priority.NORMAL, "Research switched", "Stopped ${names.name(p.prevTechId)}. ${p.text}", p.gameDay, p.realMs, p.key.replace("research:started:", "research:switched:"))
            }
        }

        pendingStop?.let { p ->
            if (nowMs - p.sinceMs >= graceMs) {
                pendingStop = null // nothing followed and it never showed as finished: it stopped (or ran to its due time unlisted), and the lab is idle
                if (ranItsCourse(p.completeDay, p.sinceMs, clock)) {
                    out += make("research_idle", Priority.NORMAL, "Research lab idle", "${names.name(p.techId)} finished and nothing else started. The lab is idle: queue new research.", gameNow, nowMs, "research:idle:${p.techId}:${r3(p.startDay ?: Double.NaN)}")
                } else out += make(
                    "research_stopped", Priority.NORMAL, "Research stopped", "Research on ${names.name(p.techId)} stopped. The lab is idle.",
                    gameNow, nowMs, "research:stopped:${p.techId}:${r3(p.startDay ?: Double.NaN)}",
                )
            }
        }
        return fireOnce(out)
    }

    /** The next moment [tick] has something to do (Unix ms), or null. A time in the past means "now". */
    /** True while a "lab idle" check is waiting out its grace period (the runner then refreshes the queue first). */
    fun waitingOnIdle(): Boolean = idleWait != null

    fun nextDueMs(): Long? = listOfNotNull(warn?.atMs, idleWait?.let { it.sinceMs + graceMs }, pendingStart?.let { it.sinceMs + graceMs }, pendingStop?.let { it.sinceMs + graceMs }).minOrNull()

    fun snapshotJson(): String = JSONObject().apply {
        put("seeded", seeded)
        put("known", JSONArray(known.sorted()))
        put("currentTechId", currentTechId ?: JSONObject.NULL)
        put("currentStartDay", num(currentStartDay))
        put("currentCompleteDay", num(currentCompleteDay))
        warn?.let {
            put(
                "warn",
                JSONObject().put("techId", it.techId).put("completeDay", num(it.completeDay))
                    .put("atMs", it.atMs).put("completeMs", it.completeMs),
            )
        }
        pendingStop?.let { put("pendingStop", JSONObject().put("techId", it.techId).put("startDay", num(it.startDay)).put("sinceMs", it.sinceMs).put("completeDay", num(it.completeDay))) }
        idleWait?.let { put("idleWait", JSONObject().put("finished", JSONArray(it.finished)).put("sinceMs", it.sinceMs)) }
        pendingStart?.let {
            put("pendingStart", JSONObject().put("prevTechId", it.prevTechId).put("techId", it.techId).put("text", it.text).put("gameDay", num(it.gameDay)).put("realMs", it.realMs).put("key", it.key).put("sinceMs", it.sinceMs).put("prevCompleteDay", num(it.prevCompleteDay)))
        }
        put(
            "lastQueue",
            JSONArray().also { arr ->
                lastQueue.forEach { q ->
                    arr.put(
                        JSONObject().put("id", q.id).put("techId", q.techId).put("createdDay", num(q.createdDay))
                            .put("reason", q.reason ?: JSONObject.NULL),
                    )
                }
            },
        )
        put("fired", JSONArray(fired.toList()))
    }.toString()

    private fun restoreFrom(json: String) {
        val o = JSONObject(json)
        seeded = o.optBoolean("seeded")
        known = strings(o.optJSONArray("known")).toSet()
        currentTechId = if (o.isNull("currentTechId")) null else o.optString("currentTechId")
        currentStartDay = if (o.isNull("currentStartDay")) null else o.optDouble("currentStartDay")
        currentCompleteDay = if (o.isNull("currentCompleteDay")) null else o.optDouble("currentCompleteDay")
        warn = o.optJSONObject("warn")?.let {
            Warn(it.getString("techId"), it.optDouble("completeDay"), it.getLong("atMs"), it.getLong("completeMs"))
        }
        idleWait = o.optJSONObject("idleWait")?.let { IdleWait(strings(it.optJSONArray("finished")), it.getLong("sinceMs")) }
        pendingStop = o.optJSONObject("pendingStop")?.let { PendingStop(it.getString("techId"), if (it.isNull("startDay")) null else it.optDouble("startDay"), it.getLong("sinceMs"), it.optDouble("completeDay", Double.NaN)) }
        pendingStart = o.optJSONObject("pendingStart")?.let {
            PendingStart(it.optString("prevTechId", ""), it.getString("techId"), it.getString("text"), it.optDouble("gameDay"), it.getLong("realMs"), it.getString("key"), it.getLong("sinceMs"), it.optDouble("prevCompleteDay", Double.NaN))
        }
        lastQueue = o.optJSONArray("lastQueue")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map {
                QueuedTech(
                    it.optLong("id"), it.optString("techId"), it.optDouble("createdDay"),
                    if (it.isNull("reason")) null else it.optString("reason"),
                )
            }
        } ?: emptyList()
        fired.clear()
        fired.addAll(strings(o.optJSONArray("fired")))
    }

    // ---- helpers ----

    /** True when the project that vanished had reached its due time (within 2 minutes) when it was last seen to be gone: it finished, it was not stopped. */
    private fun ranItsCourse(completeDay: Double, seenGoneMs: Long, clock: GameClock): Boolean =
        !completeDay.isNaN() && seenGoneMs >= clock.realMsFor(completeDay) - 120_000

    private fun scheduleWarning(job: ResearchJob?, clock: GameClock) {
        if (job == null || job.completeDay.isNaN()) {
            warn = null
            return
        }
        if (warnKey(job.techId, job.completeDay) in fired) {
            warn = null
            return
        }
        val completeMs = clock.realMsFor(job.completeDay)
        warn = Warn(job.techId, job.completeDay, completeMs - warnMs, completeMs)
    }

    private fun idleAlert(w: IdleWait, queue: List<QueuedTech>, names: TechNames, clock: GameClock, nowMs: Long): Alert {
        val done = w.finished.joinToString(", ") { names.name(it) }
        val minutes = max(1L, ((nowMs - w.sinceMs) / 60_000.0).roundToLong())
        val head = queue.firstOrNull()
        val held = if (head != null) {
            val reason = head.reason?.let { ": $it" } ?: ""
            " ${names.name(head.techId)} is next in the queue (${queue.size} queued) but hasn't started$reason."
        } else {
            " The queue has emptied since."
        }
        return make(
            "research_idle", Priority.NORMAL, "Research lab idle",
            "The lab is idle, $minutes min after $done finished.$held",
            clock.gameDayAt(nowMs), nowMs, "research:idle:${w.finished.joinToString(",")}",
        )
    }

    private fun make(kind: String, priority: Priority, title: String, text: String, gameDay: Double, realMs: Long, key: String) =
        Alert(kind, priority, title, text, gameDay, realMs, key, source = "/research", topic = "Research")

    private fun fireOnce(alerts: List<Alert>): List<Alert> {
        val result = ArrayList<Alert>()
        for (a in alerts) {
            if (!fired.add(a.key)) continue
            while (fired.size > maxFired) fired.remove(fired.first())
            result += a
        }
        return result
    }

    private fun warnKey(techId: String, completeDay: Double) = "research:soon:$techId:${r3(completeDay)}"

    private fun r3(day: Double): String = if (day.isNaN()) "na" else "%.3f".format(java.util.Locale.ROOT, day)

    private fun num(d: Double?): Any = if (d == null || d.isNaN() || d.isInfinite()) JSONObject.NULL else d

    private fun strings(arr: JSONArray?): List<String> =
        if (arr == null) emptyList() else (0 until arr.length()).map { arr.optString(it) }

    companion object {
        fun restore(json: String, graceMs: Long = 180_000, warnMs: Long = 900_000): ResearchWatcher =
            ResearchWatcher(graceMs, warnMs).also { it.restoreFrom(json) }

        /** Game days equal real hours. */
        fun durationText(hours: Double): String = when {
            hours < 1 -> "${max(1L, (hours * 60).roundToLong())} min"
            hours < 48 -> hours.roundToLong().let { if (it <= 1L) "about 1 hour" else "about $it hours" }
            else -> "about ${"%.1f".format(java.util.Locale.ROOT, hours / 24)} days"
        }
    }
}
