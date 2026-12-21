package local.solwatch.app.watch

import org.json.JSONException
import org.json.JSONObject

/*
 * d26: our seed ship's flight, from the `/fleets` read the app already makes. The API chat (2026-12-17 note, one live read) saw a
 * `fleetMoves[]` entry whose `units` held `seed_ship`: it left LEO and the first stretch (the "climb-out") lasted exactly 16 game days
 * (`arriveDay` - `departDay`). It flies as a normal fleet then, so rivals can catch it; the client sets `lockSolDay` = depart + 176.9 days,
 * after which it is out of reach. PROVEN: the move shape, the 16 days. NOT RUN: what the API shows after the climb-out, and what a lost
 * ship or escort looks like (the "lost" signal here is a guess: the move vanishing early, or its ships or escorts dropping).
 * The saved departDay lets the two time alerts fire even when the move is no longer listed.
 */

data class SeedMove(val id: String, val fromName: String, val departDay: Double, val arriveDay: Double, val seedShips: Int, val escorts: Int)

object SeedParse {
    /** Our moves that carry a seed ship. Another company's moves, or an unknown owner, give nothing. */
    @Throws(JSONException::class)
    fun moves(body: String, ourId: Long?, placeName: (String) -> String): List<SeedMove>? {
        if (ourId == null) return emptyList()
        // d56: no list at all is "no information" (null), not "no ships": the caller skips the look
        val a = JSONObject(body).optJSONArray("fleetMoves") ?: return null
        val out = ArrayList<SeedMove>()
        for (i in 0 until a.length()) {
            val m = a.optJSONObject(i) ?: continue
            if (!m.has("id") || m.isNull("id")) continue
            if (m.has("companyId") && !m.isNull("companyId") && m.optLong("companyId") != ourId) continue
            val units = m.optJSONObject("units") ?: continue
            val seeds = units.optInt("seed_ship", 0)
            if (seeds <= 0) continue
            val depart = m.optDouble("departDay", Double.NaN)
            val arrive = m.optDouble("arriveDay", Double.NaN)
            if (depart.isNaN() || arrive.isNaN()) continue
            var total = 0
            for (k in units.keys()) total += units.optInt(k, 0)
            out += SeedMove(m.opt("id").toString(), placeName(m.optString("fromId")), depart, arrive, seeds, total - seeds)
        }
        return out
    }
}

class SeedShipWatcher {
    private data class Saved(
        val from: String, val depart: Double, val arrive: Double, val seeds: Int, val escorts: Int,
        val climbSent: Boolean, val lockSent: Boolean,
        /** d55: reads in a row in which the move was not listed (the "gone" alarm needs two). */
        val missed: Int = 0,
    )

    private val saved = LinkedHashMap<String, Saved>()
    private var seeded = false

    fun update(moves: List<SeedMove>, clock: GameClock?, nowMs: Long): List<Alert> {
        if (clock == null) return emptyList()
        val out = ArrayList<Alert>()
        val gameNow = clock.gameDayAt(nowMs)
        fun alert(kind: String, pr: Priority, title: String, text: String, key: String) =
            Alert(kind, pr, title, text, gameNow, nowMs, key, "/fleets", "Craft")
        val present = HashSet<String>()
        for (m in moves) {
            present += m.id
            val old = saved[m.id]
            val lock = m.departDay + LOCK_DAYS
            var climbSent = old?.climbSent ?: (gameNow >= m.arriveDay) // a time already past when first seen is not announced
            var lockSent = old?.lockSent ?: (gameNow >= lock)
            if (old != null && seeded && gameNow < m.arriveDay - SLACK_DAYS) {
                if (m.seedShips < old.seeds) out += alert(
                    "seed_lost", Priority.URGENT, "Seed ship: fewer seed ships in the fleet",
                    "The move from ${m.fromName} now holds ${m.seedShips} seed ship(s), it held ${old.seeds}. It may have been hit or intercepted during the climb-out.",
                    "seed:${m.id}:ship:${m.seedShips}",
                )
                else if (m.escorts < old.escorts) out += alert(
                    "seed_lost", Priority.URGENT, "Seed ship: escort ships lost",
                    "The fleet carrying the seed ship from ${m.fromName} dropped from ${old.escorts} escort ships to ${m.escorts} during the climb-out. It may be under attack.",
                    "seed:${m.id}:escort:${m.escorts}",
                )
            }
            if (!climbSent && gameNow >= m.arriveDay) { climbSent = true; out += climbEnd(m.fromName, ::alert, m.id) }
            if (!lockSent && gameNow >= lock) { lockSent = true; out += lockAlert(m.fromName, ::alert, m.id) }
            saved[m.id] = Saved(m.fromName, m.departDay, m.arriveDay, m.seedShips, m.escorts, climbSent, lockSent)
        }
        val it = saved.entries.iterator()
        while (it.hasNext()) {
            val (id, s) = it.next()
            if (id in present) continue
            if (seeded && !s.climbSent && gameNow < s.arrive - SLACK_DAYS) {
                // d55: one read without the move is not enough for a loud alarm (the game may send an odd list); the second one in a row is
                if (s.missed < 1) { saved[id] = s.copy(missed = s.missed + 1); continue }
                out += alert(
                    "seed_lost", Priority.URGENT, "Seed ship: its flight is gone from the list",
                    "The move from ${s.from} left the fleet list ${TimeSpan.words(clock.realMsFor(s.arrive) - nowMs)} before the climb-out should have ended. It may have been destroyed or called back.",
                    "seed:$id:gone",
                )
                it.remove(); continue
            }
            // the move has ended (or is not listed any more): keep the saved times so the two time alerts can still come
            var climbSent = s.climbSent
            var lockSent = s.lockSent
            val lock = s.depart + LOCK_DAYS
            if (!climbSent && gameNow >= s.arrive) { climbSent = true; out += climbEnd(s.from, ::alert, id) }
            if (!lockSent && gameNow >= lock) { lockSent = true; out += lockAlert(s.from, ::alert, id) }
            if (lockSent || gameNow > lock + 30) it.remove() else saved[id] = s.copy(climbSent = climbSent, lockSent = lockSent)
        }
        seeded = true
        return out
    }

    private fun climbEnd(from: String, mk: (String, Priority, String, String, String) -> Alert, id: String) = mk(
        "seed_climb_end", Priority.LOW, "Seed ship: the climb-out is over",
        "The 16-day climb-out from $from has ended. The glossary says a fleet under way can only be caught during the climb-out; whether it can still be caught afterwards is not known.",
        "seed:$id:climb",
    )

    private fun lockAlert(from: String, mk: (String, Priority, String, String, String) -> Alert, id: String) = mk(
        "seed_out_of_reach", Priority.LOW, "Seed ship: out of reach",
        "About 177 game days after leaving $from the game says the seed ship lights its full burn alone and is out of reach.",
        "seed:$id:lock",
    )

    /** The next moment worth reading again (Unix ms): just after the climb-out ends or the ship is out of reach. Future times only. */
    fun nextDueMs(clock: GameClock?, nowMs: Long): Long? {
        if (clock == null) return null
        return saved.values.asSequence().flatMap { s ->
            sequenceOf(
                if (s.climbSent) null else clock.realMsFor(s.arrive) + 15_000L,
                if (s.lockSent) null else clock.realMsFor(s.depart + LOCK_DAYS) + 15_000L,
            )
        }.filterNotNull().filter { it > nowMs }.minOrNull()
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).put("moves", JSONObject().also { o ->
        saved.forEach { (k, s) ->
            o.put(k, JSONObject().put("from", s.from).put("d", s.depart).put("a", s.arrive).put("s", s.seeds).put("e", s.escorts).put("c", s.climbSent).put("l", s.lockSent).put("m", s.missed))
        }
    }).toString()

    companion object {
        /** From the game client (`lockSolDay`): departure + 176.9 game days. */
        const val LOCK_DAYS = 176.9
        private const val SLACK_DAYS = 0.05

        fun restore(json: String): SeedShipWatcher = SeedShipWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                val m = o.optJSONObject("moves")
                if (m != null) for (k in m.keys()) {
                    val x = m.getJSONObject(k)
                    w.saved[k] = Saved(x.optString("from"), x.optDouble("d"), x.optDouble("a"), x.optInt("s"), x.optInt("e"), x.optBoolean("c"), x.optBoolean("l"), x.optInt("m"))
                }
            }
        }
    }
}
