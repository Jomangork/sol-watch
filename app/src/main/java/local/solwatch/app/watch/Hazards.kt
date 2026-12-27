package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

/** One forecast, under way or just past: `/defense` `hazardIncidents[]`. A flare is forecast 3 game days (3 real hours) ahead. */
data class HazardIncident(val id: Long, val hazardId: String, val forecastDay: Double?, val startDay: Double?, val endDay: Double?, val size: String)

/** A craft, station or outpost a hazard damaged that waits for repair: `/defense` `hazardDamage[]` (every company's). */
data class HazardDamageRow(
    val id: Long, val hazardId: String, val kind: String, val missionId: Long?, val companyId: Long, val placeId: String,
    val hitDay: Double?, val deadlineDay: Double?,
)

/** d43: one of OUR outposts hit by a hazard and not yet back at work (the sites there are held for "staffing" until `deadlineDay`). */
data class OutpostHit(val placeId: String, val cause: String, val deadlineDay: Double)

/** A debris field in low Earth orbit: `/defense` `debrisFields[]`. */
data class DebrisField(val id: String, val cause: String, val startDay: Double?, val endDay: Double?, val strength: Double?, val companyId: Long?)

class DefenseState(
    /** hazard id -> the game's own plain description ("a solar flare", "a dust storm"), from `hazards[]`. */
    val causes: Map<String, String>,
    val incidents: List<HazardIncident>,
    val damage: List<HazardDamageRow>,
    val debris: List<DebrisField>,
)

/** d43: our outpost hits that carry a deadline, with the game's plain cause ("a micrometeoroid swarm"). */
fun DefenseState.outpostHits(me: Long?): List<OutpostHit> {
    if (me == null) return emptyList()
    return damage.filter { it.kind == "outpost" && it.companyId == me && it.placeId.isNotEmpty() && it.deadlineDay != null }.map {
        val cause = causes[it.hazardId]?.takeIf { c -> c.isNotBlank() } ?: ("a " + HazardText.name(it.hazardId, null).lowercase())
        OutpostHit(it.placeId, cause, it.deadlineDay!!)
    }
}

object DefenseParse {
    fun parse(body: String): DefenseState {
        val o = JSONObject(body)
        val causes = LinkedHashMap<String, String>()
        objects(o.optJSONArray("hazards")).forEach { h -> val id = h.optString("id"); if (id.isNotEmpty()) causes[id] = h.optString("cause") }
        val incidents = objects(o.optJSONArray("hazardIncidents")).mapNotNull { i ->
            if (!i.has("id") || i.isNull("id")) return@mapNotNull null
            HazardIncident(i.optLong("id"), i.optString("hazardId"), day(i, "forecastDay"), day(i, "startDay"), day(i, "endDay"), i.optString("size").let { if (it == "null") "" else it })
        }
        val damage = objects(o.optJSONArray("hazardDamage")).mapNotNull { d ->
            if (!d.has("id") || d.isNull("id")) return@mapNotNull null
            HazardDamageRow(
                d.optLong("id"), d.optString("hazardId"), d.optString("kind", "mission"),
                if (d.has("missionId") && !d.isNull("missionId")) d.optLong("missionId") else null,
                d.optLong("companyId", -1), if (d.isNull("placeId")) "" else d.optString("placeId"), day(d, "hitDay"), day(d, "deadlineDay"),
            )
        }
        val debris = objects(o.optJSONArray("debrisFields")).mapNotNull { f ->
            if (!f.has("id") || f.isNull("id")) return@mapNotNull null
            DebrisField(f.optString("id"), if (f.isNull("cause")) "" else f.optString("cause"), day(f, "startDay"), day(f, "endDay"), day(f, "strength"), if (f.has("companyId") && !f.isNull("companyId")) f.optLong("companyId") else null)
        }
        return DefenseState(causes, incidents, damage, debris)
    }

    private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    private fun day(o: JSONObject, k: String): Double? = if (o.has(k) && !o.isNull(k)) o.optDouble(k, Double.NaN).takeIf { !it.isNaN() } else null
}

/** What the watcher needs to know about us, passed in each time. */
data class HazardContext(
    val me: Long?,
    val allies: Set<Long>,
    val ourPlaces: Set<String>,
    val missionNames: Map<Long, String>,
    val knownTechs: Set<String>,
    /** Our missions in safe mode: mission id -> the incident that caused it. */
    val safeMode: Map<Long, Long?>,
    val placeNames: Map<String, String>,
    val allyNames: Map<Long, String> = emptyMap(),
)

/** A repair deadline of ours that is being counted down (and shown on the Calendar). */
data class RepairDue(val id: Long, val name: String, val deadlineDay: Double, val hazardId: String)

/** Plain words for the game's hazards. The effects come from the game's own text (tech and glossary notes), see the design notes. */
object HazardText {
    fun name(hazardId: String, cause: String?): String = when (hazardId) {
        "flare" -> "Solar flare"
        "jovian" -> "Jupiter radiation storm"
        "belt" -> "Micrometeoroid swarm"
        "rings" -> "Ring particle storm"
        "dust" -> "Dust storm"
        "cascade" -> "Debris cascade"
        "debris" -> "Debris"
        else -> cause?.replaceFirstChar { it.uppercase() }?.takeIf { it.isNotBlank() } ?: hazardId.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    /** What it does, in a sentence. Null for a hazard we know nothing about. */
    fun effect(hazardId: String): String? = when (hazardId) {
        "flare" -> "Craft without enough radiation shielding lose their sensors for a while and can be damaged. Craft with an autonomous safe-mode computer go into safe mode by themselves. Ships docked at your station are sheltered; stations and outposts are never blinded."
        "jovian" -> "Radiation belts at Jupiter: craft there without radiation shields can be damaged."
        "belt" -> "Micrometeoroids in the asteroid belt: craft there without Whipple shields can be damaged."
        "rings" -> "Particles in Saturn's rings: craft there without Whipple shields can be damaged."
        "dust" -> "Mars surface outposts that are not dust-sealed make less while it lasts."
        "cascade", "debris" -> "Debris in low Earth orbit: craft and stations there can be hit. Whipple shields help."
        else -> null
    }

    fun storm(size: String): String = when (size.lowercase()) {
        "minor" -> "S1 minor"
        "strong" -> "S3 strong"
        "severe" -> "S4 severe"
        "" -> ""
        else -> size
    }

    /** A game-day span as real time (1 game day is 1 real hour at the usual time scale): "40 min", "about 2 hours". */
    fun span(days: Double, scale: Double): String {
        val hours = days / scale * 24.0
        return when {
            hours < 1.0 -> "${maxOf(1L, (hours * 60).roundToLong())} min"
            hours < 48.0 -> "about ${hours.roundToLong()} ${if (hours.roundToLong() == 1L) "hour" else "hours"}"
            else -> "about ${(hours / 24).roundToLong()} days"
        }
    }

    fun until(ms: Long): String = GlanceText.left(ms)

    /** d36: the bodies a hazard hurts our outposts on (places are "body/name"). Only dust is known to; others are left out on purpose. */
    fun outpostBodies(hazardId: String): Set<String> = when (hazardId) {
        "dust" -> setOf("mars")
        else -> emptySet()
    }

    /** d36: the incidents under way now (started, not yet ended). */
    fun active(incidents: List<HazardIncident>, clock: GameClock, nowMs: Long): List<HazardIncident> {
        val day = clock.gameDayAt(nowMs)
        return incidents.filter { i -> i.startDay != null && i.startDay <= day && (i.endDay == null || i.endDay > day) }
    }
}

/**
 * Hazard alerts from the `/defense` read (and the safe-mode list of `/craft`). Pure logic. Built from the choices the owner made on
 * 2026-11-20 (option B, see the design notes): only what concerns us, in plain words, never a siren for someone else's trouble.
 *  - a forecast (flare, Jupiter storm, belt, rings, dust) is the first notice, a flare about 3 hours before it lands; one that
 *    has already started when the app first looks is only recorded; a dust storm is announced only if we have Mars outposts;
 *  - when the start time passes: a quiet "it is here" note, with how many of our craft are in safe mode for it;
 *  - our craft, station or outpost damaged: one alert per event, with the repair deadline in real time; then reminders at
 *    72, 48, 24, 12, 6 and 1 hours before a deadline (12 h and below loud, the rest Gentle);
 *  - an ally damaged: one quiet line per event; other companies: nothing;
 *  - a new debris field in low Earth orbit, when we have a presence there.
 * Rock strikes and ruins (asteroids hitting sites) have never been non-empty in any reply, so their shape is unknown: not built yet.
 * The first look records what is there and says nothing, except a forecast that has not landed yet.
 */
class HazardWatcher(private val marksHours: List<Int> = CountdownWatcher.LEGACY_MARKS) {
    private var seeded = false
    private val announced = LinkedHashSet<Long>()
    private val arrived = LinkedHashSet<Long>()
    private var newestDamage = 0L
    private val debrisSeen = LinkedHashSet<String>()
    private val repairs = LinkedHashMap<Long, Triple<Int, Double, String>>() // damage id -> (last mark index, deadline day, name)
    private val repairHazard = HashMap<Long, String>()

    /**
     * 0.5.1d3: for the "Needs you now" card: a repair deadline of ours within a week (real time). Amber until the last 24 hours, then red.
     * A deadline that has passed is not listed (the craft is already lost).
     */
    fun attentionLines(clock: GameClock?, nowMs: Long): List<AttentionLine> {
        if (clock == null) return emptyList()
        val out = ArrayList<AttentionLine>()
        for ((id, v) in repairs) {
            val left = clock.realMsFor(v.second) - nowMs
            val hours = left / 3_600_000.0
            if (hours <= 0 || hours > 24 * 7) continue
            out += AttentionLine(
                "repairs", "Repair deadline for ${v.third}", "The repair deadline for ${v.third} is in ${HazardText.until(left)}. Repair it or it is lost.",
                amber = hours > 24, key = "repair:$id",
            )
        }
        return out
    }
    /** Incident start days for the ones not yet marked as arrived (for [nextDueMs]). */
    private val startDays = HashMap<Long, Double>()

    fun repairsDue(): List<RepairDue> = repairs.map { (id, v) -> RepairDue(id, v.third, v.second, repairHazard[id] ?: "") }

    fun update(s: DefenseState, ctx: HazardContext, clock: GameClock?, nowMs: Long): List<Alert> {
        if (clock == null) return emptyList()
        val gameNow = clock.gameDayAt(nowMs)
        val first = !seeded
        val out = ArrayList<Alert>()
        fun alert(kind: String, pri: Priority, title: String, text: String, key: String) =
            Alert(kind, pri, title, text, gameNow, nowMs, key, "/defense", "Hazards")

        // ---- forecasts and arrivals
        val ids = HashSet<Long>()
        for (i in s.incidents) {
            ids += i.id
            val start = i.startDay
            if (start != null) startDays[i.id] = start
            val startMs = start?.let { clock.realMsFor(it) }
            val future = startMs != null && startMs > nowMs
            if (i.id !in announced) {
                announced += i.id
                // the first look records what is there; only a forecast that has not landed yet is still worth announcing
                if (future || (!first && startMs == null)) forecastAlert(i, s, ctx, clock, nowMs)?.let { out += it }
                if (!future) arrived += i.id // already under way when first seen: no "it is here" note
            }
            if (i.id !in arrived && startMs != null && startMs <= nowMs) {
                arrived += i.id
                out += arrivedAlert(i, s, ctx, clock, nowMs, ::alert)
            }
        }
        announced.retainAll(ids); arrived.retainAll(ids); startDays.keys.retainAll(ids)

        // ---- damage
        val me = ctx.me
        val fresh = s.damage.filter { it.id > newestDamage }
        if (!first && fresh.isNotEmpty()) {
            val ours = fresh.filter { me != null && it.companyId == me }
            for ((key, rows) in ours.groupBy { it.hazardId to (it.hitDay ?: 0.0) }) {
                damageAlert(key.first, rows, s, ctx, clock, nowMs, ::alert)?.let { out += it }
            }
            val allies = fresh.filter { it.companyId != me && it.companyId in ctx.allies }
            for ((key, rows) in allies.groupBy { it.hazardId to (it.hitDay ?: 0.0) }) {
                val by = rows.groupBy { it.companyId }.entries.joinToString(", ") { (c, r) -> "${ctx.allyNames[c] ?: "An ally"}${if (r.size > 1) " x${r.size}" else ""}" }
                val what = HazardText.name(key.first, s.causes[key.first]).lowercase()
                out += alert("hazard_damage_ally", Priority.LOW, "Ally hit by ${what}", "$by: damaged by ${what}.", "ally:${key.first}:${key.second}:${rows.minOf { it.id }}")
            }
        }
        newestDamage = maxOf(newestDamage, s.damage.maxOfOrNull { it.id } ?: 0L)

        // ---- repair deadlines of ours (craft and stations), counted down
        val oursNow = s.damage.filter { me != null && it.companyId == me && it.kind != "outpost" && it.deadlineDay != null }
        val liveIds = HashSet<Long>()
        for (d in oursNow) {
            liveIds += d.id
            val name = if (d.kind == "station") "our station" else (d.missionId?.let { ctx.missionNames[it] } ?: "mission #${d.missionId}")
            repairHazard[d.id] = d.hazardId
            val hours = (clock.realMsFor(d.deadlineDay!!) - nowMs) / 3_600_000.0
            val crossed = if (hours <= 0) marksHours.lastIndex else marksHours.indexOfLast { hours <= it }
            val before = repairs[d.id]
            // the name is refreshed each look (the craft list may arrive after the first sighting); the mark only moves forward
            repairs[d.id] = Triple(if (before == null) crossed else maxOf(before.first, crossed), d.deadlineDay, name)
            if (before != null && crossed > before.first && hours > 0) {
                val mark = marksHours[crossed]
                out += alert(
                    if (mark <= 12) "hazard_repair_due_soon" else "hazard_repair_due", if (mark <= 12) Priority.URGENT else Priority.NORMAL,
                    "Repair deadline for $name",
                    "The repair deadline for $name is in ${HazardText.until((hours * 3_600_000).toLong())} ($mark h warning). Repair it or it is lost.",
                    "repair:${d.id}:$mark",
                )
            }
        }
        repairs.keys.retainAll(liveIds); repairHazard.keys.retainAll(liveIds)

        // ---- debris fields in low Earth orbit
        val leo = ctx.ourPlaces.any { it.equals("LEO", ignoreCase = true) }
        for (f in s.debris) {
            if (debrisSeen.add(f.id) && !first && leo) {
                val ends = f.endDay?.let { " It lasts about ${HazardText.span(it - gameNow, clock.timeScale)} more." } ?: ""
                out += alert(
                    "debris_field", Priority.NORMAL, "Debris field in low Earth orbit",
                    "${f.cause.replaceFirstChar { it.uppercase() }.ifBlank { "New debris" }}.$ends Your station and craft in low Earth orbit can be hit; Whipple shields help.",
                    "debris:${f.id}",
                )
            }
        }
        debrisSeen.retainAll(s.debris.map { it.id }.toSet())
        seeded = true
        return out
    }

    private fun forecastAlert(i: HazardIncident, s: DefenseState, ctx: HazardContext, clock: GameClock, nowMs: Long): Alert? {
        val name = HazardText.name(i.hazardId, s.causes[i.hazardId])
        val gameNow = clock.gameDayAt(nowMs)
        val sites = ArrayList<String>()
        if (i.hazardId == "dust") {
            val mars = ctx.ourPlaces.filter { it.startsWith("mars/", ignoreCase = true) }
            if (mars.isEmpty()) return null // a dust storm only matters to Mars surface outposts, and we have none
            // d36: sealing is per outpost and only the plot owner can do it, so never claim all of ours are sealed
            if ("dust_sealing" in ctx.knownTechs) sites += "We know dust sealing: outposts we have sealed on our own plots keep their output; unsealed ones (and any on an ally's plot) run at about half: " + mars.joinToString(", ") { ctx.placeNames[it] ?: it } + "."
            else sites += "Your Mars outposts that are not dust-sealed make less: " + mars.joinToString(", ") { ctx.placeNames[it] ?: it } + "."
        }
        val parts = ArrayList<String>()
        val startMs = i.startDay?.let { clock.realMsFor(it) }
        parts += if (startMs != null && startMs > nowMs) "Lands in ${HazardText.until(startMs - nowMs)}." else "Landing time unknown."
        if (i.startDay != null && i.endDay != null) parts += "Lasts ${HazardText.span(i.endDay - i.startDay, clock.timeScale)}."
        if (i.hazardId == "flare" && i.size.isNotEmpty()) parts += "Proton storm rating: ${HazardText.storm(i.size)}."
        if (i.hazardId != "dust") HazardText.effect(i.hazardId)?.let { parts += it }
        parts += sites
        return Alert(
            if (i.hazardId == "flare") "hazard_flare_forecast" else "hazard_forecast", Priority.NORMAL, "$name forecast", parts.joinToString(" "),
            gameNow, nowMs, "forecast:${i.id}", "/defense", "Hazards",
        )
    }

    private fun arrivedAlert(i: HazardIncident, s: DefenseState, ctx: HazardContext, clock: GameClock, nowMs: Long, mk: (String, Priority, String, String, String) -> Alert): Alert {
        val name = HazardText.name(i.hazardId, s.causes[i.hazardId])
        val safe = ctx.safeMode.count { it.value == i.id }
        val left = i.endDay?.let { clock.realMsFor(it) - nowMs }?.takeIf { it > 0 }?.let { " It lasts another ${HazardText.until(it)}." } ?: ""
        val sm = if (safe > 0) " $safe of your craft ${if (safe == 1) "is" else "are"} in safe mode for it." else ""
        return mk("hazard_arrived", Priority.LOW, "$name is here", "The ${name.lowercase()} has arrived.$left$sm", "arrived:${i.id}")
    }

    private fun damageAlert(hazardId: String, rows: List<HazardDamageRow>, s: DefenseState, ctx: HazardContext, clock: GameClock, nowMs: Long, mk: (String, Priority, String, String, String) -> Alert): Alert? {
        if (rows.isEmpty()) return null
        val what = HazardText.name(hazardId, s.causes[hazardId]).lowercase()
        fun where(r: HazardDamageRow) = ctx.placeNames[r.placeId] ?: r.placeId.replace('_', ' ').replaceFirstChar { it.uppercase() }
        fun deadline(r: HazardDamageRow) = r.deadlineDay?.let { " Repair it within ${HazardText.until((clock.realMsFor(it) - nowMs).coerceAtLeast(0))} or it is lost." } ?: ""
        val lines = rows.map { r ->
            when (r.kind) {
                "outpost" -> "Your outpost at ${where(r)} was hit by a $what: its mines and plants make nothing" +
                    (r.deadlineDay?.let { " for ${HazardText.until((clock.realMsFor(it) - nowMs).coerceAtLeast(0))}" } ?: "") + ", then work again on their own."
                "station" -> "Your station${if (r.placeId.isNotEmpty()) " at ${where(r)}" else ""} was damaged by a $what.${deadline(r)}"
                else -> "Your craft ${r.missionId?.let { ctx.missionNames[it] } ?: "#${r.missionId}"} at ${where(r)} was damaged by a $what.${deadline(r)}"
            }
        }
        val title = if (rows.size == 1) "Damaged by a $what" else "${rows.size} of yours damaged by a $what"
        return mk("hazard_damage", Priority.NORMAL, title, if (lines.size == 1) lines[0] else lines.joinToString("\n") { "• $it" }, "damage:$hazardId:${rows.minOf { it.id }}")
    }

    /** The next moment something is due without a new read: a forecast landing, or a repair deadline mark (Unix ms), or null. */
    fun nextDueMs(clock: GameClock?, nowMs: Long): Long? {
        if (clock == null) return null
        var best: Long? = null
        fun consider(t: Long) { if (best == null || t < best!!) best = t }
        for ((id, day) in startDays) if (id !in arrived) consider(clock.realMsFor(day) + 2_000)
        for ((_, v) in repairs) {
            val next = v.first + 1
            if (next in marksHours.indices) consider(clock.realMsFor(v.second) - marksHours[next] * 3_600_000L + 2_000)
        }
        return best?.coerceAtLeast(nowMs)
    }

    fun snapshotJson(): String = JSONObject()
        .put("seeded", seeded)
        .put("announced", JSONArray(announced.toList()))
        .put("arrived", JSONArray(arrived.toList()))
        .put("newestDamage", newestDamage)
        .put("debris", JSONArray(debrisSeen.toList()))
        .put("repairs", JSONArray().also { a ->
            repairs.forEach { (id, v) -> a.put(JSONObject().put("id", id).put("mark", v.first).put("day", v.second).put("name", v.third).put("hz", repairHazard[id] ?: "")) }
        })
        .put("starts", JSONObject().also { o -> startDays.forEach { (id, d) -> o.put(id.toString(), d) } })
        .toString()

    companion object {
        fun restore(json: String): HazardWatcher = HazardWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                o.getJSONArray("announced").let { a -> for (i in 0 until a.length()) w.announced += a.getLong(i) }
                o.getJSONArray("arrived").let { a -> for (i in 0 until a.length()) w.arrived += a.getLong(i) }
                o.getJSONArray("debris").let { a -> for (i in 0 until a.length()) w.debrisSeen += a.getString(i) }
                o.getJSONArray("repairs").let { a ->
                    for (i in 0 until a.length()) a.getJSONObject(i).let { r ->
                        w.repairs[r.getLong("id")] = Triple(r.getInt("mark"), r.getDouble("day"), r.getString("name"))
                        w.repairHazard[r.getLong("id")] = r.optString("hz")
                    }
                }
                o.getJSONObject("starts").let { s -> for (k in s.keys()) w.startDays[k.toLong()] = s.getDouble(k) }
                w.newestDamage = o.optLong("newestDamage")
                w.seeded = o.optBoolean("seeded")
            }.onFailure { w.announced.clear(); w.arrived.clear(); w.debrisSeen.clear(); w.repairs.clear(); w.repairHazard.clear(); w.startDays.clear(); w.newestDamage = 0L; w.seeded = false }
        }
    }
}
