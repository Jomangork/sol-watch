package local.solwatch.app.watch

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/** What `/me` says that the widget shows. Money is in millions of dollars, as the game reports it. */
data class MeInfo(
    val id: Long, val name: String, val money: Double?, val incomeRate: Double?, val settledDay: Double?, val gameDay: Double?,
    /** Research points as of [settledDay], and per game day. */
    val rp: Double? = null, val rpRate: Double? = null,
)

object GlanceParse {
    fun me(body: String): MeInfo? {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (!o.has("id") || o.isNull("id")) return null
        fun num(k: String) = o.optDouble(k, Double.NaN).takeUnless { it.isNaN() }
        return MeInfo(o.optLong("id"), o.optString("name", ""), num("money"), num("incomeRate"), num("settledDay"), num("gameDay"), num("rp"), num("rpRate"))
    }
}

/** One of our craft on its way: name, where to, and when it arrives (Unix ms). */
data class Trip(val name: String, val to: String, val atMs: Long)

/** The current research, as the widget shows it. [progress] is 0..1 or null when unknown. */
data class ResearchGlance(val name: String, val progress: Double?, val doneMs: Long?)

/** Break-in progress for the widget: files held, the total, and when the next try is back (Unix ms, null = a try is ready or unknown). */
data class BreakInGlance(val held: Int, val total: Int, val triesLeft: Int, val nextTryMs: Long?) {
    val complete: Boolean get() = held >= total
}

/**
 * The few company figures the home-screen widget shows, built from reads the app makes anyway: `/me` (company name, money,
 * income), `/research` (the current job) and `/craft` (our craft in flight). Any part may be missing until its first read.
 */
data class Glance(
    val company: String = "",
    /** Money now, in millions of dollars: the figure at the last settlement plus income since (as /me's own description says). */
    val moneyMillions: Double? = null,
    val incomePerDayMillions: Double? = null,
    val research: ResearchGlance? = null,
    val tripsUnderWay: Int = 0,
    val trips: List<Trip> = emptyList(),
    /** The second research slot: null while empty; [slot2] says the slot exists at all (an empty slot then reads "idle"). */
    val research2: ResearchGlance? = null,
    val slot2: Boolean = false,
    val breakIn: BreakInGlance? = null,
    /** Titles of what needs attention right now (the Watch tab's card). */
    val attention: List<String> = emptyList(),
    /** Research points now (projected from the last settlement) and per game day. */
    val rp: Double? = null,
    val rpPerDay: Double? = null,
    /** Set while reads of the game are failing (phone offline or game not answering); null when all is well. */
    val offline: ConnectionProblem? = null,
) {
    companion object {
        fun build(
            nowMs: Long,
            me: MeInfo?,
            job: ResearchJob?,
            techName: String?,
            craft: List<CraftMission>?,
            clock: GameClock?,
            job2: ResearchJob? = null,
            tech2Name: String? = null,
            slot2: Boolean = false,
            breakIns: BreakIns? = null,
            nextTryDay: Double? = null,
            attention: List<String> = emptyList(),
            offline: ConnectionProblem? = null,
            placeName: (String) -> String,
        ): Glance {
            val gameNow = clock?.gameDayAt(nowMs) ?: me?.gameDay
            val money = when {
                me?.money == null -> null
                me.incomeRate != null && me.settledDay != null && gameNow != null -> me.money + me.incomeRate * (gameNow - me.settledDay)
                else -> me.money
            }
            val research = job?.let {
                val progress = if (gameNow != null && it.completeDay > it.startDay) ((gameNow - it.startDay) / (it.completeDay - it.startDay)).coerceIn(0.0, 1.0) else null
                ResearchGlance(techName ?: it.techId, progress, clock?.realMsFor(it.completeDay))
            }
            fun glanceOf(j: ResearchJob, name: String?): ResearchGlance {
                val progress = if (gameNow != null && j.completeDay > j.startDay) ((gameNow - j.startDay) / (j.completeDay - j.startDay)).coerceIn(0.0, 1.0) else null
                return ResearchGlance(name ?: j.techId, progress, clock?.realMsFor(j.completeDay))
            }
            val breakIn = breakIns?.let { b ->
                BreakInGlance(b.files.size, b.total ?: 6, b.triesLeft ?: 0, if ((b.triesLeft ?: 0) > 0) null else nextTryDay?.let { clock?.realMsFor(it) })
            }
            val flying = if (craft == null || me == null || clock == null || gameNow == null) emptyList() else craft
                .filter { it.companyId == me.id && it.outcome.isEmpty() && it.arriveDay > gameNow && it.launchDay <= gameNow }
                .sortedBy { it.arriveDay }
            return Glance(
                company = me?.name.orEmpty(),
                moneyMillions = money,
                incomePerDayMillions = me?.incomeRate,
                research = research,
                tripsUnderWay = flying.size,
                trips = flying.take(3).map { Trip(it.name, placeName(it.destinationId), clock!!.realMsFor(it.arriveDay)) },
                research2 = job2?.let { glanceOf(it, tech2Name) },
                slot2 = slot2 || job2 != null,
                breakIn = breakIn,
                attention = attention,
                rp = when {
                    me?.rp == null -> null
                    me.rpRate != null && me.settledDay != null && gameNow != null -> me.rp + me.rpRate * (gameNow - me.settledDay)
                    else -> me.rp
                },
                rpPerDay = me?.rpRate,
                offline = offline,
            )
        }
    }
}

/** Short wording for the widget. */
object GlanceText {
    /** $M figures as the game shows them: $662M, $50.15B. */
    fun money(millions: Double): String =
        if (abs(millions) >= 1000) "$" + "%.2f".format(java.util.Locale.ROOT, millions / 1000) + "B" else "$" + "%.0f".format(java.util.Locale.ROOT, millions) + "M"

    /** Income per day with its sign: +$1.10B/day. */
    fun income(millions: Double): String = (if (millions >= 0) "+" else "-") + money(abs(millions)) + "/day"

    /** Research points: 1,240 or 12.5k. */
    fun rp(x: Double): String = if (abs(x) >= 10_000) "%.1fk".format(java.util.Locale.ROOT, x / 1000) else "%,.0f".format(java.util.Locale.ROOT, x)

    /** RP per game day with its sign: +85/day or +4.5/day. */
    fun rpRate(x: Double): String = (if (x >= 0) "+" else "-") + (if (abs(x) < 10) "%.1f".format(java.util.Locale.ROOT, abs(x)) else "%,.0f".format(java.util.Locale.ROOT, abs(x))) + "/day"

    /** Real time left: "now", "35m", "9h 42m", "4d". */
    fun left(ms: Long): String {
        val hours = ms / 3_600_000.0
        return when {
            ms <= 0 -> "now"
            hours < 1 -> "${(hours * 60).roundToInt().coerceAtLeast(1)}m"
            hours < 48 -> "${hours.toInt()}h ${((hours % 1) * 60).roundToInt().coerceAtMost(59)}m"
            else -> "${(hours / 24).roundToInt()}d"
        }
    }

    /** A place or body id as plain words when no name is known: "churyumov_gerasimenko" becomes "Churyumov Gerasimenko". */
    fun tidy(id: String): String = id.replace('_', ' ').split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
}

/** The time line of the widget's urgent alert: how long ago and the clock time, with the date only when it is not today. */
object UrgentWhen {
    fun sameDay(a: Long, b: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Boolean {
        val x = java.util.Calendar.getInstance(zone).apply { timeInMillis = a }
        val y = java.util.Calendar.getInstance(zone).apply { timeInMillis = b }
        return x.get(java.util.Calendar.YEAR) == y.get(java.util.Calendar.YEAR) && x.get(java.util.Calendar.DAY_OF_YEAR) == y.get(java.util.Calendar.DAY_OF_YEAR)
    }

    /** Within 23 hours of now (either way) a time needs no date. */
    fun recent(a: Long, b: Long): Boolean = kotlin.math.abs(a - b) < 23 * 3_600_000L

    /** "2 h 10 min ago · 3:12 AM" (or "... ago · 24 Nov 3:12 AM" when it was more than 23 hours ago). [stamp] writes a time, with or without the date. */
    fun text(nowMs: Long, atMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault(), stamp: (Long, Boolean) -> String): String =
        local.solwatch.app.ui.TimeText.span(maxOf(0L, nowMs - atMs)) + " ago · " + stamp(atMs, !recent(nowMs, atMs))
}
