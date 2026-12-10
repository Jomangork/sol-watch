package local.solwatch.app.watch

import org.json.JSONObject
import kotlin.math.max

/**
 * One storage area of ours, from `/industry` `storageRoom[]`:
 * `{placeId, pool ("dry" or "tank"), capacityT, usedT, freeT, rateT (tonnes a game day, negative = emptying),
 * fullDay (the game day it fills at today's rates, or null when it will not fill)}`. 1 game day = 1 real hour.
 *
 * [fullDay] here may already be corrected for keep limits (see [IndustryModel.storage]); [filling] lists the goods
 * still filling it (goodId to tonnes a day, biggest first).
 */
data class StorageRoom(
    val placeId: String,
    val pool: String,
    val capacityT: Double,
    val usedT: Double,
    val freeT: Double,
    val rateT: Double,
    val fullDay: Double, // NaN = will not fill
    val filling: List<Pair<String, Double>> = emptyList(),
) {
    val key: String get() = "$placeId|$pool"
}

/** `/reference/goods` row: `{id, name, category (raw, refined, part, propellant, supply, orbital), unit, massT}`. */
data class GoodInfo(val name: String, val category: String, val massT: Double)

/** `/industry` `industry.stock[]` row: `{regionId (a place id), goodId, qty, rate (units a game day)}`. */
data class StockLine(val placeId: String, val goodId: String, val qty: Double, val rate: Double)

object IndustryParse {
    /** The storage areas in an `/industry` reply. Rows without a place are skipped; a missing list gives an empty result. */
    fun storage(body: String): List<StorageRoom> {
        val arr = JSONObject(body).optJSONArray("storageRoom") ?: return emptyList()
        val out = ArrayList<StorageRoom>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val place = text(m, "placeId")
            if (place.isEmpty()) continue
            out += StorageRoom(
                place, text(m, "pool").ifEmpty { "dry" },
                num(m, "capacityT"), num(m, "usedT"), num(m, "freeT"), num(m, "rateT"), num(m, "fullDay"),
            )
        }
        return out
    }

    /** Our stock lines. */
    fun stock(body: String): List<StockLine> {
        val arr = JSONObject(body).optJSONObject("industry")?.optJSONArray("stock") ?: return emptyList()
        val out = ArrayList<StockLine>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val place = text(m, "regionId").ifEmpty { text(m, "placeId") }
            val good = text(m, "goodId")
            if (place.isEmpty() || good.isEmpty()) continue
            out += StockLine(place, good, num(m, "qty").let { if (it.isNaN()) 0.0 else it }, num(m, "rate").let { if (it.isNaN()) 0.0 else it })
        }
        return out
    }

    /** Our keep limits (`industry.stockRules[]`: `{placeId, goodId, keepMax}`) as "place|good" to the limit. No limit set = no entry. */
    fun keepLimits(body: String): Map<String, Double> {
        val arr = JSONObject(body).optJSONObject("industry")?.optJSONArray("stockRules") ?: return emptyMap()
        val out = HashMap<String, Double>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val limit = num(m, "keepMax")
            if (limit.isNaN()) continue
            out["${text(m, "placeId")}|${text(m, "goodId")}"] = limit
        }
        return out
    }

    /** `/reference/goods`: good id to its name, category and mass per unit. */
    fun goods(body: String): Map<String, GoodInfo> {
        val arr = JSONObject(body).optJSONArray("goods") ?: return emptyMap()
        val out = LinkedHashMap<String, GoodInfo>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val id = text(m, "id")
            if (id.isEmpty()) continue
            out[id] = GoodInfo(text(m, "name").ifEmpty { id }, text(m, "category"), num(m, "massT").let { if (it.isNaN() || it <= 0) 1.0 else it })
        }
        return out
    }

    private fun text(m: JSONObject, k: String): String = if (m.has(k) && !m.isNull(k)) m.optString(k, "").let { if (it == "null") "" else it } else ""
    private fun num(m: JSONObject, k: String): Double = if (m.has(k) && !m.isNull(k)) m.optDouble(k, Double.NaN) else Double.NaN
}

/**
 * When a store fills once keep limits are counted. Ported from the old bridge's `keep_limited_fill_days` (read, not run):
 * the game's own "full on day X" assumes every good keeps arriving forever, but a good stops arriving once it reaches
 * our keep limit (and a draining good stops at zero). Propellants live in the tank pool and everything else in the dry
 * pool, unless the place has no tank store. The fill rate is the sum of the goods' own rates (tonnes = units x massT),
 * not the store's `rateT`, which can include inflow no good accounts for.
 */
object FillMath {
    /** (game days until the store is full or null if it never fills, the goods still filling it biggest first). */
    fun daysToFull(
        room: StorageRoom,
        stock: List<StockLine>,
        keeps: Map<String, Double>,
        goods: Map<String, GoodInfo>,
        placeHasTank: Boolean,
    ): Pair<Double?, List<Pair<String, Double>>> {
        val tank = room.pool == "tank"
        val free = if (room.freeT.isNaN()) 0.0 else room.freeT
        var rate = 0.0
        val stops = ArrayList<Pair<Double, Double>>() // (game days until this good stops changing, tonnes a day it stops adding)
        val filling = ArrayList<Pair<String, Double>>()
        for (s in stock) {
            if (s.placeId != room.placeId) continue
            val info = goods[s.goodId] ?: GoodInfo(s.goodId, "", 1.0) // an unknown good counts as 1 t a unit, like the old bridge
            if (placeHasTank && (info.category == "propellant") != tank) continue
            val goodRate = s.rate * info.massT
            val limit = keeps["${s.placeId}|${s.goodId}"]
            rate += goodRate
            if (goodRate > 0 && limit != null) stops += (max(limit - s.qty, 0.0) * info.massT / goodRate) to goodRate
            else if (goodRate < 0) stops += (s.qty * info.massT / -goodRate) to goodRate
            if (goodRate > 0 && (limit == null || s.qty < limit)) filling += s.goodId to goodRate
        }
        filling.sortByDescending { it.second }
        return afterStops(free, rate, stops) to filling
    }

    /** Game days until [freeIn] room runs out at [rateIn], as each (stop day, tonnes a day) contribution ends; else null. */
    fun afterStops(freeIn: Double, rateIn: Double, stops: List<Pair<Double, Double>>): Double? {
        var free = freeIn
        var rate = rateIn
        var elapsed = 0.0
        for ((stop, goodRate) in stops.sortedWith(compareBy({ it.first }, { it.second }))) {
            if (rate > 0 && elapsed + free / rate <= stop) return elapsed + free / rate
            free -= rate * (stop - elapsed)
            elapsed = stop
            rate -= goodRate
        }
        return if (rate > 0 && free > 0) elapsed + free / rate else null
    }
}

object IndustryModel {
    /**
     * The storage areas of an `/industry` reply with the time to full corrected for keep limits. A store the game itself says
     * will not fill stays "will not fill" (as in the old bridge). [gameNow] is the game day of the read.
     */
    fun storage(body: String, goods: Map<String, GoodInfo>, gameNow: Double): List<StorageRoom> {
        val rooms = IndustryParse.storage(body)
        val stock = IndustryParse.stock(body)
        val keeps = IndustryParse.keepLimits(body)
        val tankPlaces = rooms.filter { it.pool == "tank" }.map { it.placeId }.toSet()
        return rooms.map { room ->
            if (room.fullDay.isNaN()) return@map room
            val (days, filling) = FillMath.daysToFull(room, stock, keeps, goods, room.placeId in tankPlaces)
            room.copy(fullDay = if (days == null) Double.NaN else gameNow + days, filling = filling)
        }
    }
}

/**
 * Storage filling up. Pure logic. Rules (kept from the old bridge, chosen with the owner 2026-11-19):
 *  - marks are 72, 48, 24, 12, 6 and 1 real hours before a store is full; 72, 48 and 24 arrive as normal alerts,
 *    12 and below as urgent (d37); a mark is skipped when the next one is under an hour away (d36 rule);
 *  - the first time a store is seen, the marks already behind it count as seen: nothing fires (no flood on install);
 *  - one reading is not a trend (a freight delivery unloading looks like a flood): a deeper mark fires only when
 *    the store has looked that way on [confirmReads] reads in a row;
 *  - crossing several marks at once fires ONE alert, naming the latest;
 *  - a store that wobbles between marks does not repeat a warning; only a real recovery above the highest mark
 *    re-arms it (a new "episode", so the alert key is new);
 *  - nothing fires once the time has passed or for a store that will not fill.
 * The times fed in are expected to be corrected for keep limits already ([IndustryModel.storage]).
 */
class StorageWatcher(
    private val marksHours: List<Int> = CountdownWatcher.LEGACY_MARKS,
    private val confirmReads: Int = 2,
) {
    private class St(var handled: Int, var episode: Int = 0, var low: Int = 0)

    private val state = LinkedHashMap<String, St>()

    /** When each filling store is predicted to be full, from the last read (for the Today timeline). Soonest first. */
    @Volatile var forecasts: List<Forecast> = emptyList()
        private set

    fun update(rooms: List<StorageRoom>, placeNames: Map<String, String>, clock: GameClock?, nowMs: Long, goodNames: Map<String, String> = emptyMap()): List<Alert> {
        if (clock == null) return emptyList()
        val gameNow = clock.gameDayAt(nowMs)
        val out = ArrayList<Alert>()
        val present = HashSet<String>()
        forecasts = rooms.mapNotNull { room ->
            val h = if (room.fullDay.isNaN()) null else room.fullDay - gameNow
            if (h == null || h <= 0) null
            else Forecast(
                nowMs + (h * 3_600_000).toLong(), "Storage full at ${placeText(room.placeId, placeNames)}",
                "${if (room.pool == "tank") "Tank" else "Dry"} storage, at today's rates" + if (room.freeT.isNaN()) "" else ", ${tonnes(room.freeT)} free",
            )
        }.sortedBy { it.atMs }
        for (room in rooms) {
            present += room.key
            val hours = if (room.fullDay.isNaN()) null else room.fullDay - gameNow // 1 game day = 1 real hour
            val crossed = level(hours)
            val st = state[room.key]
            if (st == null) {
                state[room.key] = St(crossed) // first sighting: counts as seen, silently
                continue
            }
            if (crossed > st.handled) {
                st.low += 1
                if (st.low >= confirmReads) {
                    st.handled = crossed
                    st.low = 0
                    // d37 (the d36 rule): if the next smaller mark is under an hour away, skip this one (the smaller one will say it)
                    val next = marksHours.getOrNull(crossed + 1)
                    val skip = hours != null && next != null && hours - next < 1.0
                    if (hours != null && hours > 0 && !skip) out += alert(room, marksHours[crossed], hours, placeNames, goodNames, gameNow, nowMs, st.episode)
                }
            } else {
                st.low = 0
                if (crossed == -1 && st.handled != -1) {
                    st.handled = -1
                    st.episode += 1
                }
            }
        }
        state.keys.retainAll(present)
        return out
    }

    /** Index of the deepest mark crossed, or -1 (not filling, or further away than the first mark). */
    private fun level(hours: Double?): Int =
        if (hours == null || hours > marksHours.first()) -1 else if (hours <= 0) marksHours.lastIndex else marksHours.indexOfLast { hours <= it }

    private fun alert(room: StorageRoom, mark: Int, hours: Double, placeNames: Map<String, String>, goodNames: Map<String, String>, gameNow: Double, nowMs: Long, episode: Int): Alert {
        val where = placeText(room.placeId, placeNames)
        val pool = if (room.pool == "tank") "Tank storage" else "Dry storage"
        val text = StringBuilder("$pool at $where is full in ${ResearchWatcher.durationText(hours)} ($mark h warning).")
        if (!room.freeT.isNaN()) text.append(" ${tonnes(room.freeT)} free.")
        if (room.filling.any { it.second != 0.0 }) {
            val top = room.filling.filter { it.second != 0.0 }.take(3).joinToString(", ") { (g, t) -> "${goodNames[g] ?: g} +${tonnes(t)} a game day".replace(" t a game day", " t/game day") }
            text.append(" Filling: $top (keep limits counted).")
        } else if (!room.rateT.isNaN() && room.rateT > 0) {
            text.append(" Filling ${tonnes(room.rateT)} a game day.")
        }
        return Alert(
            // two kinds so the Alerts screen can set them apart: 72, 48 and 24 h (Gentle by default), 12 h and below (Loud)
            if (mark <= 12) "storage_filling_soon" else "storage_filling", if (mark <= 12) Priority.URGENT else Priority.NORMAL,
            "Storage filling at $where", text.toString(),
            gameNow, nowMs, "storage:${room.key}:$episode:$mark", "/industry", "Industry",
        )
    }

    private fun tonnes(t: Double) = (if (Math.abs(t) < 1) "%,.2f t" else if (Math.abs(t) < 10) "%,.1f t" else "%,.0f t").format(java.util.Locale.ROOT, t)

    fun snapshotJson(): String = JSONObject().also { o ->
        state.forEach { (k, v) -> o.put(k, JSONObject().put("h", v.handled).put("e", v.episode)) }
    }.toString()

    companion object {
        /** A damaged saved state starts fresh (every store is then a first sighting: silent). */
        fun restore(json: String, marks: List<Int> = CountdownWatcher.LEGACY_MARKS): StorageWatcher = StorageWatcher(marks).also { w ->
            runCatching {
                val o = JSONObject(json)
                for (k in o.keys()) {
                    val m = o.getJSONObject(k)
                    w.state[k] = St(m.getInt("h").coerceIn(-1, marks.lastIndex), m.optInt("e", 0))
                }
            }
        }
    }
}
