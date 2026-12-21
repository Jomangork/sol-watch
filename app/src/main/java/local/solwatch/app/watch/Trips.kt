package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/*
 * Our fleets in flight (`/fleets` -> fleetMoves) and our space elevator cargo (`/industry` -> elevatorTrips).
 * Both follow the same story, kept from the old app: it left or was booked (Silent), it was diverted (a new
 * destination or time), a reminder shortly before it lands or arrives, and it landed or arrived. Times are time left,
 * never a game-calendar date. Everything is silent at the first look (what is already under way is only recorded);
 * a trip that finished while the app was off is still announced once, because the saved state remembers it.
 */

data class TripItem(val key: String, val label: String, val toName: String, val fromName: String, val arriveDay: Double?)

object TripParse {
    /** Our fleets in flight. [ourId] null means we do not know who we are yet: nothing is returned. */
    @Throws(JSONException::class)
    fun fleetMoves(body: String, ourId: Long?, unitNames: Map<String, String>, placeName: (String) -> String): List<TripItem> {
        if (ourId == null) return emptyList()
        val a = JSONObject(body).optJSONArray("fleetMoves") ?: return emptyList()
        val out = ArrayList<TripItem>()
        for (i in 0 until a.length()) {
            val m = a.optJSONObject(i) ?: continue
            if (!m.has("id") || m.isNull("id")) continue
            if (m.has("companyId") && !m.isNull("companyId") && m.optLong("companyId") != ourId) continue
            val units = m.optJSONObject("units")
            val what = if (units == null) "ships" else units.keys().asSequence().mapNotNull { u ->
                val n = units.optDouble(u, Double.NaN).takeIf { !it.isNaN() } ?: return@mapNotNull null
                "${fmt(n)} ${unitNames[u] ?: GameText.tidy(u)}"
            }.joinToString(", ").ifEmpty { "ships" }
            out += TripItem(
                m.optString("id"), what, placeName(m.optString("toId")), placeName(m.optString("fromId")),
                if (m.has("arriveDay") && !m.isNull("arriveDay")) m.optDouble("arriveDay") else null,
            )
        }
        return out
    }

    /**
     * Our space elevator bookings. Shape as the old app read them (no booking was under way in any saved reply, so it is
     * UNVERIFIED here): {id, direction, elevatorId, toElevatorId, goodId, qty, tonnes, crew, stationId, arriveDay}.
     */
    @Throws(JSONException::class)
    fun elevatorTrips(body: String, goodNames: Map<String, String>, placeName: (String) -> String): List<TripItem> {
        val a = JSONObject(body).optJSONArray("elevatorTrips") ?: return emptyList()
        val out = ArrayList<TripItem>()
        for (i in 0 until a.length()) {
            val t = a.optJSONObject(i) ?: continue
            if (!t.has("id") || t.isNull("id")) continue
            out += TripItem(t.optString("id"), elevatorText(t, goodNames, placeName), "", "", num(t, "arriveDay"))
        }
        return out
    }

    private fun num(o: JSONObject, k: String): Double? = if (o.has(k) && !o.isNull(k)) o.optDouble(k).takeIf { !it.isNaN() } else null

    private fun fmt(d: Double): String = if (d == d.toLong().toDouble()) d.toLong().toString() else String.format(Locale.ROOT, "%.1f", d)

    private fun elevatorName(id: String?): String =
        if (id.isNullOrEmpty()) "the elevator" else if (id == "elevator") "Artsutanov Elevator" else GameText.tidy(id).split(' ').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

    /** "50 Rocket engines (100 t) up Artsutanov Elevator to LEO station"; ring freight goes "from X to Y by the ring". */
    fun elevatorText(t: JSONObject, goodNames: Map<String, String>, placeName: (String) -> String): String {
        val people = listOf("crew", "people", "passengers").firstNotNullOfOrNull { num(t, it) }
        val goodId = t.optString("goodId").ifEmpty { null }
        val good = goodId?.let { goodNames[it] ?: GameText.tidy(it) } ?: "cargo"
        val qty = num(t, "qty"); val tonnes = num(t, "tonnes")
        val what = when {
            people != null && people > 0 -> "${fmt(people)} crew"
            qty != null -> "${fmt(qty)} $good" + (tonnes?.let { " (${fmt(it)} t)" } ?: "")
            tonnes != null -> "${fmt(tonnes)} t of $good"
            else -> good
        }
        val elevator = elevatorName(t.optString("elevatorId").ifEmpty { null })
        if (t.has("toElevatorId") && !t.isNull("toElevatorId")) return "$what from $elevator to ${elevatorName(t.optString("toElevatorId"))} by the ring"
        val station = listOf("stationId", "toStationId", "fromStationId", "placeId").firstNotNullOfOrNull { k -> t.optString(k).ifEmpty { null } }
        val where = station?.let { " ${if (t.optString("direction") == "up") "to" else "from"} ${placeName(it)}" } ?: ""
        return "$what ${t.optString("direction").ifEmpty { "on" }} $elevator$where"
    }
}

class TripWatcher(private val fleet: Boolean, private val soonMinutes: Int = 30) {
    private data class Saved(val label: String, val to: String, val arrive: Double?, val soonDue: Boolean, val soonSent: Boolean)
    private val saved = LinkedHashMap<String, Saved>()
    private var seeded = false

    private val soonMs get() = soonMinutes * 60_000L

    fun update(trips: List<TripItem>, clock: GameClock?, nowMs: Long): List<Alert> {
        if (clock == null) return emptyList()
        val out = ArrayList<Alert>()
        val gameNow = clock.gameDayAt(nowMs)
        val first = !seeded
        fun alert(kind: String, title: String, text: String, key: String) =
            Alert(kind, Priority.NORMAL, title, text, gameNow, nowMs, key, if (fleet) "/fleets" else "/industry", "Craft")
        fun left(arrive: Double?): String = arrive?.let { val ms = clock.realMsFor(it) - nowMs; if (ms > 0) " Lands in ${TimeSpan.words(ms)}." else "" } ?: ""
        val noun = if (fleet) "Our fleet" else "Elevator cargo"

        val present = HashSet<String>()
        for (t in trips) {
            present += t.key
            val old = saved[t.key]
            val msLeft = t.arriveDay?.let { clock.realMsFor(it) - nowMs }
            var soonDue = old?.soonDue ?: (msLeft != null && msLeft > soonMs) // a trip first seen already close gets no reminder
            var soonSent = old?.soonSent ?: false
            if (old == null) {
                if (!first) out += if (fleet)
                    alert("fleet_left", "Our fleet left ${t.fromName} for ${t.toName}", "${t.label}.${left(t.arriveDay)}", "fleet:${t.key}:left")
                else alert("elevator_booked", "Elevator cargo booked", "${t.label}.${left(t.arriveDay).replace("Lands", "Arrives")}", "elevator:${t.key}:booked")
            } else if (fleet && (old.to != t.toName || changed(old.arrive, t.arriveDay))) {
                out += alert("fleet_rerouted", "Our fleet now heads for ${t.toName}", "${t.label}. It was heading for ${old.to}.${left(t.arriveDay)}", "fleet:${t.key}:to:${t.toName}:${t.arriveDay?.toLong()}")
                soonDue = msLeft != null && msLeft > soonMs
                soonSent = false
            } else if (!fleet && changed(old.arrive, t.arriveDay)) {
                soonDue = msLeft != null && msLeft > soonMs
                soonSent = false
            }
            if (soonDue && !soonSent && msLeft != null && msLeft in 1..soonMs) {
                soonSent = true
                out += if (fleet) alert("fleet_soon", "Our fleet ${if (openSpaceName(t.toName)) "reaches" else "lands at"} ${t.toName} soon${climbEnd(t.label, t.toName)}", "${t.label}. About ${TimeSpan.words(msLeft)} to go.", "fleet:${t.key}:soon:${t.arriveDay?.toLong()}")
                else alert("elevator_soon", "Elevator cargo arrives soon", "${t.label}. About ${TimeSpan.words(msLeft)} to go.", "elevator:${t.key}:soon:${t.arriveDay?.toLong()}")
            }
            saved[t.key] = Saved(t.label, t.toName, t.arriveDay, soonDue, soonSent)
        }
        // gone from the list: landed if its time has come (a little slack), otherwise called off or lost (no alert here)
        val it = saved.entries.iterator()
        while (it.hasNext()) {
            val (key, s) = it.next()
            if (key in present) continue
            val arrive = s.arrive
            if (arrive != null && arrive <= gameNow + 0.05) {
                out += if (fleet) alert("fleet_landed", "Our fleet ${if (openSpaceName(s.to)) "reached" else "landed at"} ${s.to}${climbEnd(s.label, s.to)}", "${s.label}.", "fleet:$key:landed")
                else alert("elevator_arrived", "Elevator cargo arrived", "${s.label}.", "elevator:$key:arrived")
            }
            it.remove()
        }
        seeded = true
        return out
    }

    /** d27: a destination in open space ("open space near the Sun") is reached, not landed at. */
    private fun openSpaceName(n: String) = n.startsWith("open space")

    /** d27: the seed ship's first stretch ends at a point in open space; say that it is the end of the climb-out. */
    private fun climbEnd(label: String, to: String) = if (openSpaceName(to) && label.contains("seed ship", ignoreCase = true)) " (end of the climb-out)" else ""

    private fun changed(a: Double?, b: Double?): Boolean = a != null && b != null && kotlin.math.abs(a - b) > 0.05

    /** The next moment worth reading again (Unix ms): the reminder mark, or just after landing. Only future times. */
    fun nextDueMs(clock: GameClock?, nowMs: Long): Long? {
        if (clock == null) return null
        return saved.values.asSequence().mapNotNull { s ->
            val arrive = s.arrive ?: return@mapNotNull null
            val arriveMs = clock.realMsFor(arrive)
            val soon = if (s.soonDue && !s.soonSent) arriveMs - soonMs else Long.MAX_VALUE
            val land = arriveMs + 15_000L
            listOf(soon, land).filter { it > nowMs && it != Long.MAX_VALUE }.minOrNull()
        }.minOrNull()
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put("trips", JSONObject().also { o ->
        saved.forEach { (k, s) ->
            o.put(k, JSONObject().put("label", s.label).put("to", s.to).put("arrive", s.arrive ?: JSONObject.NULL).put("soonDue", s.soonDue).put("soonSent", s.soonSent))
        }
    }).toString()

    companion object {
        fun restore(json: String, fleet: Boolean, soonMinutes: Int = 30): TripWatcher = TripWatcher(fleet, soonMinutes).also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                val t = o.optJSONObject("trips") ?: JSONObject()
                for (k in t.keys()) {
                    val x = t.getJSONObject(k)
                    w.saved[k] = Saved(x.getString("label"), x.getString("to"), if (x.isNull("arrive")) null else x.getDouble("arrive"), x.optBoolean("soonDue"), x.optBoolean("soonSent"))
                }
            }
        }
    }
}
