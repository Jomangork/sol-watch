package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil

/**
 * d5 (0.4.1d5): the crew each ship class needs. The game sends no such number in any reply (the glossary blanks it); the table is what
 * the API chat read in the game's own code on 2026-12-12 (full crews matched our real ships; the 30 percent skeleton rule is theirs).
 * Skeleton = 30 percent of full, rounded up, for a standard bridge. A custom design works out its crew from its parts, so a class
 * whose real ships differ is marked "estimated". One small table, so a game update is one file to change.
 */
object ShipCrew {
    private val FULL = mapOf(
        "escort" to 12, "q_ship" to 25, "corvette" to 30, "cruiser" to 90, "assault_carrier" to 170, "battlecruiser" to 180,
        "battleship" to 350, "dreadnought" to 600, "repair_ship" to 60, "fast_auxiliary" to 40, "mining_ship" to 20, "refinery_ship" to 20,
        "seed_ship" to 80, "long_hull" to 80, "light_hugger" to 12, "ram_tug" to 6, "cradle_ship" to 6, "tug" to 2,
        "light_freighter" to 3, "freighter" to 4, "heavy_freighter" to 6,
        "crew_pod" to 0, // d22: the API chat (14 Dec): a crew pod has no crew of its own; its crew ride as passengers
    )

    /** Classes whose real ships in our own fleets carry other crews than the default (custom designs). */
    private val VARIES = setOf("escort", "corvette", "cruiser", "assault_carrier")

    fun full(unitId: String): Int? = FULL[unitId]

    /** 30 percent of the full crew, rounded up (whole-number maths, no rounding noise). */
    fun skeleton(unitId: String): Int? = FULL[unitId]?.let { (it * 3 + 9) / 10 }

    fun estimated(unitId: String): Boolean = unitId in VARIES
}

/** The crew spare at each of our places: `/company` `sustainment[]`, crew there minus what its factories and refineries need. */
object YardCrewParse {
    fun spare(body: String): Map<String, Double>? {
        val arr = JSONObject(body).optJSONArray("sustainment") ?: return null
        val out = HashMap<String, Double>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val place = p.optString("placeId", "")
            if (place.isEmpty() || p.isNull("crew")) continue
            out[place] = (p.optDouble("crew", 0.0) - p.optDouble("needed", 0.0)).coerceAtLeast(0.0)
        }
        return out
    }
}

enum class CrewState { COVERED, TIGHT, SHORT, UNKNOWN }

/** One ship build as the home card shows it. Times are Unix ms; null = not scheduled (waiting for parts). */
data class CardBuild(val id: Long, val unitId: String, val name: String, val count: Int, val startMs: Long?, val readyMs: Long?, val waiting: Boolean, val refit: Boolean = false,
    /** d55: waiting only because the game gave no ready day at all (not the "waiting" flag or the placeholder day): shown as waiting, but no alert. */
    val unknownTime: Boolean = false)

data class CardPlace(
    val placeId: String, val name: String, val builds: List<CardBuild>,
    val crew: CrewState, val shortBy: Int, val estimated: Boolean,
) {
    val waitingCount: Int get() = builds.count { it.waiting }
    val problem: Boolean get() = crew == CrewState.SHORT || waitingCount > 0
    val firstReadyMs: Long? get() = builds.mapNotNull { it.readyMs }.minOrNull()
    val lastReadyMs: Long? get() = builds.mapNotNull { it.readyMs }.maxOrNull()

    /** 0..1 over all scheduled builds here, weighted by each build's length. Null when none has a start and a ready time. */
    fun progress(nowMs: Long): Float? {
        var total = 0.0
        var done = 0.0
        for (b in builds) {
            val s = b.startMs ?: continue
            val r = b.readyMs ?: continue
            if (r <= s) continue
            total += (r - s).toDouble()
            done += (nowMs - s).coerceIn(0L, r - s).toDouble()
        }
        return if (total <= 0.0) null else (done / total).toFloat()
    }

    /** The same ship with the same ready time becomes one row ("Seed ship x3"). */
    fun merged(): List<CardBuild> {
        val out = LinkedHashMap<String, CardBuild>()
        for (b in builds) {
            val key = "${b.unitId}:${b.readyMs?.div(60_000)}:${b.waiting}:${if (b.refit) "refit:" + b.id else ""}"
            val old = out[key]
            out[key] = if (old == null) b else old.copy(count = old.count + b.count)
        }
        return out.values.toList()
    }
}

object YardCard {
    const val STATE = "yard_card"
    private const val MARGIN = 1.25

    /** Our ship builds grouped by place: problems first, then the place that finishes first. Refits are not ship builds and are left out. */
    fun places(
        items: List<YardItem>, spare: Map<String, Double>?, unitNames: Map<String, String>, placeNames: Map<String, String>, clock: GameClock?,
    ): List<CardPlace> {
        val byPlace = LinkedHashMap<String, MutableList<YardItem>>()
        // d23: refits too (the owner: the card should cover them); they need no new crew, so the crew line counts builds only
        for (it in items) if (it.kind == "build" || it.kind == "refit") byPlace.getOrPut(it.placeId) { ArrayList() } += it
        val out = ArrayList<CardPlace>()
        for ((place, list) in byPlace) {
            val builds = list.map { y ->
                val refit = y.kind == "refit"
                val waiting = !refit && (y.waiting || y.readyDay.isNaN() || y.readyDay > 1_000_000.0)
                CardBuild(
                    y.id, y.unitId, if (refit) "Refit: " + YardText.what(y, unitNames) else YardText.unit(y, unitNames), y.count,
                    if (waiting || y.startDay.isNaN() || clock == null) null else clock.realMsFor(y.startDay),
                    if (waiting || clock == null || y.readyDay.isNaN()) null else clock.realMsFor(y.readyDay),
                    waiting, refit, !refit && !y.waiting && y.readyDay.isNaN(),
                )
            }.sortedWith(compareBy({ it.readyMs ?: Long.MAX_VALUE }, { it.id }))
            val s = spare?.get(place)
            val all = list
            @Suppress("NAME_SHADOWING") val list = all.filter { it.kind == "build" }
            val known = list.isNotEmpty() && list.all { ShipCrew.full(it.unitId) != null }
            var state = CrewState.UNKNOWN
            var shortBy = 0
            if (s != null && known) {
                val full = list.sumOf { it.count * (ShipCrew.full(it.unitId) ?: 0) }
                val skel = list.sumOf { it.count * (ShipCrew.skeleton(it.unitId) ?: 0) }
                state = when {
                    s >= full * MARGIN -> CrewState.COVERED
                    s >= skel -> CrewState.TIGHT
                    else -> CrewState.SHORT.also { shortBy = ceil(skel - s).toInt() }
                }
            }
            out += CardPlace(place, placeText(place, placeNames), builds, state, shortBy, list.any { ShipCrew.estimated(it.unitId) })
        }
        return out.sortedWith(compareBy({ if (it.problem) 0 else 1 }, { it.firstReadyMs ?: Long.MAX_VALUE }))
    }

    fun toJson(places: List<CardPlace>): String = JSONObject().put(
        "places",
        JSONArray().also { arr ->
            for (p in places) arr.put(
                JSONObject().put("id", p.placeId).put("name", p.name).put("crew", p.crew.name).put("shortBy", p.shortBy).put("est", p.estimated)
                    .put(
                        "builds",
                        JSONArray().also { b ->
                            for (x in p.builds) b.put(
                                JSONObject().put("id", x.id).put("unit", x.unitId).put("name", x.name).put("count", x.count)
                                    .put("start", x.startMs ?: JSONObject.NULL).put("ready", x.readyMs ?: JSONObject.NULL).put("waiting", x.waiting).put("refit", x.refit).put("nt", x.unknownTime),
                            )
                        },
                    ),
            )
        },
    ).toString()

    fun parse(json: String?): List<CardPlace>? {
        val o = runCatching { JSONObject(json ?: return null) }.getOrNull() ?: return null
        val arr = o.optJSONArray("places") ?: return null
        val out = ArrayList<CardPlace>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val bs = m.optJSONArray("builds") ?: continue
            val builds = (0 until bs.length()).mapNotNull { j ->
                val b = bs.optJSONObject(j) ?: return@mapNotNull null
                CardBuild(
                    b.optLong("id"), b.optString("unit"), b.optString("name"), b.optInt("count", 1),
                    if (b.isNull("start")) null else b.optLong("start"), if (b.isNull("ready")) null else b.optLong("ready"), b.optBoolean("waiting"), b.optBoolean("refit"), b.optBoolean("nt"),
                )
            }
            out += CardPlace(
                m.optString("id"), m.optString("name"), builds, runCatching { CrewState.valueOf(m.optString("crew")) }.getOrDefault(CrewState.UNKNOWN),
                m.optInt("shortBy"), m.optBoolean("est"),
            )
        }
        return out
    }
}

/**
 * Alerts for the ship-build card: a place that cannot crew even the skeletons of what is on its stocks, and a build waiting for parts.
 * Each fires once per set of builds (the key carries the build ids; refits are not part of it, they need no crew), so a crew count
 * flickering around the line does not repeat itself. d55: what it has told is saved (so a restart does not tell it again), and the very
 * first look after the app has no saved memory is quiet: whatever is already waiting or short is noted, not announced (it is on the card).
 */
class YardCardWatcher {
    private val fired = LinkedHashSet<String>()
    private var seeded = false

    /** [crewKnown]: the crew spare has been read. The quiet first look only counts once it has (until then every place's crew state is unknown). */
    fun update(places: List<CardPlace>, clock: GameClock?, nowMs: Long, crewKnown: Boolean = true): List<Alert> {
        val gameDay = clock?.gameDayAt(nowMs) ?: 0.0
        val out = ArrayList<Alert>()
        for (p in places) {
            if (p.crew == CrewState.SHORT) {
                // d56: warship builds only (craft builds load later after a restart and would change the key)
                val key = "yardcrew:${p.placeId}:${p.builds.filter { !it.refit && it.id < YardParse.CRAFT_ID_OFFSET }.map { it.id }.sorted().joinToString(",")}"
                if (fired.add(key) && seeded) out += Alert(
                    "yard_crew_short", Priority.NORMAL, "Ship build short of crew at ${p.name}",
                    "The ships being built at ${p.name} would be ${p.shortBy} crew short of even their skeleton crews. Launch crew there.",
                    gameDay, nowMs, key, "/company", "Company",
                )
            }
            for (b in p.builds) if (b.waiting && !b.unknownTime) {
                val key = "yardparts:${b.id}"
                val one = b.count == 1
                if (fired.add(key) && seeded) out += Alert(
                    "yard_parts_wait", Priority.NORMAL, "Ship build waiting for parts",
                    "${if (one) b.name else "${b.count} × ${b.name}"} at ${p.name} ${if (one) "is" else "are"} waiting for parts before ${if (one) "it" else "they"} can start.",
                    gameDay, nowMs, key, "/fleets", "Fleets",
                )
            }
        }
        if (crewKnown) seeded = true
        while (fired.size > MAX_KEYS) fired.remove(fired.first())
        return out
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put("fired", JSONArray().also { a -> fired.forEach { a.put(it) } }).toString()

    companion object {
        const val STATE = "yard_card_alerts"
        private const val MAX_KEYS = 300

        fun restore(json: String): YardCardWatcher = YardCardWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                o.optJSONArray("fired")?.let { a -> for (i in 0 until a.length()) w.fired += a.optString(i) }
            }
        }
    }
}
