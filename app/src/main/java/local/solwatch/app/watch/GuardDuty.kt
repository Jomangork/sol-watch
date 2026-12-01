package local.solwatch.app.watch

import org.json.JSONException
import org.json.JSONObject

/*
 * Guard duties (from the `/fleets` read the app already makes). An element in `fleetElements` may carry a `duty`:
 * {"duty": {"kind": "guard", "placeId": "LEO", "station": 22, "minTanks": 0.5, "after": "return"}, "status": "post" or "chasing",
 * "homeId": "LEO", "intercepts": 2, "note": "why a chase could not start"}. A fleet on guard chases hostile fleets that come near its
 * post, on its own, while its tanks are above `minTanks`. This is what sent the owner's fleet out to fight on 25 Nov 2026: the status read
 * "chasing" about 40 minutes before the battle, and its move (listed in `fleetMoves`, linked by the group's `moveId`) carried an `interceptId`.
 * The first look only remembers, so a chase already running when the app starts is not announced.
 */

data class GuardItem(
    val elementId: Long,
    val name: String,
    /** "Guard station", "Guard orbit", "Escort" or the raw kind. */
    val label: String,
    val status: String,
    val homeId: String?,
    val intercepts: Int,
    val note: String?,
    val minTanks: Double?,
    val after: String?,
    val ships: Int,
    /** The move this element is flying, when it has one. */
    val toId: String?,
    val arriveDay: Double?,
)

object GuardParse {
    @Throws(JSONException::class)
    fun parse(body: String): List<GuardItem> {
        val o = JSONObject(body)
        val elements = o.optJSONArray("fleetElements") ?: return emptyList()
        val moves = HashMap<String, JSONObject>()
        o.optJSONArray("fleetMoves")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { m -> moves[m.opt("id").toString()] = m } }
        val out = ArrayList<GuardItem>()
        for (i in 0 until elements.length()) {
            val e = elements.optJSONObject(i) ?: continue
            val outer = e.optJSONObject("duty") ?: continue
            val inner = outer.optJSONObject("duty")
            val kind = inner?.optString("kind").orEmpty()
            val label = when {
                kind == "guard" && inner?.has("station") == true -> "Guard station"
                kind == "guard" -> "Guard orbit"
                kind == "escort" -> "Escort"
                kind.isEmpty() -> "Duty"
                else -> kind.replaceFirstChar { it.uppercase() }
            }
            val groups = e.optJSONArray("groups")
            var ships = 0
            var moveKey: String? = null
            if (groups != null) for (g in 0 until groups.length()) {
                val gr = groups.optJSONObject(g) ?: continue
                ships += gr.optJSONArray("ships")?.length() ?: 0
                if (moveKey == null && gr.has("moveId") && !gr.isNull("moveId")) moveKey = gr.opt("moveId").toString()
            }
            val move = moveKey?.let { moves[it] }
            out += GuardItem(
                e.optLong("id"), e.optString("name"), label, outer.optString("status"), outer.optString("homeId").takeIf { it.isNotEmpty() },
                outer.optInt("intercepts", 0), outer.optString("note").takeIf { it.isNotBlank() },
                inner?.optDouble("minTanks", Double.NaN)?.takeIf { !it.isNaN() }, inner?.optString("after")?.takeIf { it.isNotEmpty() }, ships,
                move?.optString("toId")?.takeIf { it.isNotEmpty() }, move?.optDouble("arriveDay", Double.NaN)?.takeIf { !it.isNaN() },
            )
        }
        return out
    }
}

class GuardWatcher {
    private data class Saved(val status: String, val note: String)

    private val saved = HashMap<Long, Saved>()
    private var seeded = false

    fun update(items: List<GuardItem>, placeName: (String) -> String, clock: GameClock?, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val gameNow = clock?.gameDayAt(nowMs) ?: Double.NaN
        val seen = HashSet<Long>()
        for (g in items) {
            seen += g.elementId
            val old = saved[g.elementId]
            val noteNow = g.note.orEmpty()
            if (seeded) {
                val wasChasing = old?.status == "chasing"
                val nowChasing = g.status == "chasing"
                if (nowChasing && !wasChasing) out += chase(g, placeName, clock, nowMs, gameNow)
                else if (wasChasing && !nowChasing) out += Alert(
                    "guard_post", Priority.LOW, "${g.label}: ${g.name} is done chasing",
                    "Status is now \"${g.status}\"" + (g.homeId?.let { ", home is ${placeName(it)}" } ?: "") + ". Chases so far: ${g.intercepts}.",
                    gameNow, nowMs, "guard:end:${g.elementId}:${g.intercepts}", "/fleets", "Combat",
                )
                if (noteNow.isNotEmpty() && noteNow != old?.note) out += Alert(
                    "guard_note", Priority.NORMAL, "${g.label}: ${g.name}", noteNow, gameNow, nowMs, "guard:note:${g.elementId}:${noteNow.hashCode()}", "/fleets", "Combat",
                )
            }
            saved[g.elementId] = Saved(g.status, noteNow)
        }
        saved.keys.retainAll(seen)
        seeded = true
        return out
    }

    private fun chase(g: GuardItem, placeName: (String) -> String, clock: GameClock?, nowMs: Long, gameNow: Double): Alert {
        val where = g.toId?.let { " It is heading for ${placeName(it)}." }.orEmpty()
        val left = if (clock != null && g.arriveDay != null) clock.realMsFor(g.arriveDay) - nowMs else null
        val lands = if (left != null && left > 0) " Lands in ${TimeSpan.words(left)}." else ""
        val rule = buildString {
            append("It went out on its own: ${g.label} duty")
            g.minTanks?.let { append(", chase with tanks at least ${(it * 100).toInt()}%") }
            g.after?.let { append(", after a chase: $it") }
            append(". You gave no order.")
        }
        val ships = if (g.ships > 0) "${g.ships} ship${if (g.ships == 1) "" else "s"} of ${g.name}" else g.name
        return Alert(
            "guard_chase", Priority.NORMAL, "${g.label}: ${g.name} is chasing a fleet", "$ships left its post to intercept a fleet.$where$lands $rule",
            gameNow, nowMs, "guard:chase:${g.elementId}:${g.intercepts}", "/fleets", "Combat",
        )
    }

    fun snapshotJson(): String {
        val o = JSONObject().put("seeded", seeded)
        val m = JSONObject()
        saved.forEach { (k, v) -> m.put(k.toString(), JSONObject().put("s", v.status).put("n", v.note)) }
        return o.put("items", m).toString()
    }

    companion object {
        fun restore(json: String): GuardWatcher = GuardWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                val m = o.optJSONObject("items")
                if (m != null) for (k in m.keys()) {
                    val x = m.getJSONObject(k)
                    w.saved[k.toLong()] = Saved(x.optString("s"), x.optString("n"))
                }
            }
        }
    }
}
