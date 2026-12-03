package local.solwatch.app.watch

import local.solwatch.app.ui.TimeText
import org.json.JSONArray
import org.json.JSONObject

/** A fleet in flight, from `/fleets/map` `fleetMoves`. */
data class FleetMove(
    val id: Long, val companyId: Long, val fromId: String, val toId: String, val units: Map<String, Int>,
    val departDay: Double, val arriveDay: Double, val turnedFrom: String?,
)

/** What `/fleets/map` says. Battles, engagements, sieges and wrecks stay as raw items: only battles have a known shape. */
class FleetMapData(val moves: List<FleetMove>, val battles: List<JSONObject>, val others: Map<String, List<JSONObject>>)

/** Names and facts the combat alerts need, gathered from other reads. Everything may be missing; text falls back to ids. */
class CombatContext(
    val myId: Long,
    val friends: Set<Long>,
    val ourPlaces: Set<String>,
    val warUnits: Set<String>,
    val unitNames: Map<String, String>,
    val placeNames: Map<String, String>,
    val placeBodies: Map<String, String>,
    val companyNames: Map<Long, String>,
    /** Our alliance is marked hostile by someone: then even Earth and Moon space is not safe. */
    val marked: Boolean,
    val ignore: IgnoreSettings = IgnoreSettings(),
)

object CombatParse {
    fun fleetMap(body: String): FleetMapData {
        val o = JSONObject(body)
        val moves = ArrayList<FleetMove>()
        o.optJSONArray("fleetMoves")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                if (!m.has("id") || m.isNull("id")) continue
                val diverted = m.optJSONObject("divertedFrom")?.optString("toId")?.takeIf { it.isNotEmpty() }
                moves += FleetMove(
                    m.optLong("id"), m.optLong("companyId", -1), m.optString("fromId", ""), m.optString("toId", ""), units(m.optJSONObject("units")),
                    m.optDouble("departDay", Double.NaN), m.optDouble("arriveDay", Double.NaN),
                    m.optString("turnedFrom", "").ifEmpty { diverted },
                )
            }
        }
        val others = LinkedHashMap<String, List<JSONObject>>()
        for (k in listOf("engagements", "sieges", "wrecks")) others[k] = objects(o.optJSONArray(k))
        return FleetMapData(moves, objects(o.optJSONArray("battles")), others)
    }

    fun units(o: JSONObject?): Map<String, Int> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        for (k in o.keys()) (o.opt(k) as? Number)?.let { if (it.toInt() > 0) out[k] = it.toInt() }
        return out
    }

    /** `/me`: our company id. */
    fun myId(body: String): Long? = JSONObject(body).let { if (it.has("id") && !it.isNull("id")) it.optLong("id") else null }

    /** `/reference/military`: unit id -> role ("combat", "capital", "auxiliary", "civilian") and display name. */
    fun military(body: String): Pair<Map<String, String>, Map<String, String>> {
        val m = JSONObject(body).opt("military")
        val roles = LinkedHashMap<String, String>()
        val names = LinkedHashMap<String, String>()
        fun take(id: String?, u: JSONObject?) {
            if (id.isNullOrEmpty() || u == null) return
            roles[id] = u.optString("role", "")
            names[id] = u.optString("name", "").ifEmpty { id }
        }
        when (m) {
            is JSONObject -> for (k in m.keys()) take(k, m.optJSONObject(k))
            is JSONArray -> for (i in 0 until m.length()) m.optJSONObject(i)?.let { take(it.optString("id"), it) }
        }
        return roles to names
    }

    /** `/reference/places`: place id -> name, and place id -> body id (for the Earth and Moon safe-space rule). */
    fun places(body: String): Pair<Map<String, String>, Map<String, String>> {
        val names = LinkedHashMap<String, String>()
        val bodies = LinkedHashMap<String, String>()
        JSONObject(body).optJSONArray("places")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val id = p.optString("id")
                if (id.isEmpty()) continue
                names[id] = p.optString("name", "").ifEmpty { id }
                p.optString("bodyId", "").takeIf { it.isNotEmpty() }?.let { bodies[id] = it }
            }
        }
        return names to bodies
    }

    /** `/company`: the places we hold (people or stock there) or have a station at. */
    fun ourPlaces(companyBody: String): Set<String> {
        val o = JSONObject(companyBody)
        val out = LinkedHashSet<String>()
        for (k in listOf("sustainment", "stations")) {
            o.optJSONArray(k)?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.optString("placeId", "")?.takeIf { it.isNotEmpty() }?.let { out += it }
            }
        }
        return out
    }

    class Alliance(val memberIds: Set<Long>, val names: Map<Long, String>, val hostileMarked: Boolean, val name: String = "")

    /** `/alliance`: who our allies are (members of our alliance) and whether we are marked hostile. */
    fun alliance(body: String): Alliance {
        val o = JSONObject(body)
        val ids = LinkedHashSet<Long>()
        val names = LinkedHashMap<Long, String>()
        o.optJSONObject("alliance")?.optJSONArray("members")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val id = m.optLong("companyId", -1)
                if (id >= 0) {
                    ids += id
                    names[id] = m.optString("name", "").ifEmpty { "company #$id" }
                }
            }
        }
        val allianceName = o.optJSONObject("alliance")?.optString("name", "")?.trim()?.takeIf { it != "null" }.orEmpty()
        return Alliance(ids, names, (o.optJSONArray("hostileMarks")?.length() ?: 0) > 0, allianceName)
    }

    /** `/discoveries`: true when we are marked hostile to any alliance (`hostileTo`, while the marks run). */
    fun markedHostile(body: String): Boolean = (JSONObject(body).optJSONArray("hostileTo")?.length() ?: 0) > 0

    /** `/companies`: every company's number and name, so a fleet from a company that never spoke in chat still shows by name. */
    fun companyNames(body: String): Map<Long, String> {
        val arr = JSONObject(body).optJSONArray("companies") ?: return emptyMap()
        val out = LinkedHashMap<Long, String>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val id = c.optLong("id", -1)
            val name = c.optString("name", "").trim()
            if (id >= 0 && name.isNotEmpty() && name != "null") out[id] = name
        }
        return out
    }

    /** `/fleets`: our alliance's navy (a friend in every battle): its company id and name, or null if we have none. */
    fun navy(body: String): Pair<Long, String>? {
        val n = JSONObject(body).optJSONObject("navy") ?: return null
        if (!n.has("companyId") || n.isNull("companyId")) return null
        return n.optLong("companyId") to n.optString("name", "").ifEmpty { "our navy" }
    }

    /** `/fleets`: the lists of our own combat, as raw items (their shapes are unknown until one happens), and our navy's id. */
    fun ownFleets(body: String): Pair<Map<String, List<JSONObject>>, Long?> {
        val o = JSONObject(body)
        val lists = LinkedHashMap<String, List<JSONObject>>()
        for (k in OwnFleetsWatcher.LISTS.keys) lists[k] = objects(o.optJSONArray(k))
        val navy = o.optJSONObject("navy")?.let { if (it.has("companyId") && !it.isNull("companyId")) it.optLong("companyId") else null }
        return lists to navy
    }

    private fun objects(arr: JSONArray?): List<JSONObject> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
}

internal fun unitsText(units: Map<String, Int>, names: Map<String, String>): String =
    units.entries.joinToString(", ") { (id, n) -> "$n ${names[id] ?: id.replace('_', ' ')}" }

internal fun placeText(id: String?, names: Map<String, String>): String =
    if (id.isNullOrEmpty()) "somewhere" else names[id] ?: openSpace(id) ?: id

/** The game's code for a point in open space ("pt:sun:2.541:79.17:0.455") as words; the numbers are not explained by the game, so they are left out. */
internal fun openSpace(id: String): String? {
    if (!id.startsWith("pt:")) return null
    val body = id.split(':').getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return null
    return "open space near " + if (body == "sun") "the Sun" else body.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** "at Mars orbit" or "in open space near the Sun". */
internal fun placeWhere(id: String?, names: Map<String, String>): String {
    val t = placeText(id, names)
    return if (t.startsWith("open space")) "in $t" else if (t == "somewhere") t else "at $t"
}

/** Who a party in a fight is: "We" or "us" for the key holder, otherwise the company's name marked "(ally)" when it is in our alliance or navy. */
internal fun partyLabel(id: Long, ctx: CombatContext, subject: Boolean): String = when {
    id == ctx.myId -> if (subject) "We" else "us"
    else -> (ctx.companyNames[id] ?: "Company #$id") + if (id in ctx.friends) " (ally)" else ""
}

/** The friends (us, allies, the navy) a raw combat item names, in a field that looks like an owner, attacker, defender or target. */
internal fun friendsIn(item: JSONObject, friends: Set<Long>): List<Long> = friends.filter { mentionsCompany(item, setOf(it)) }.sorted()

/** " The attackers lost 9 Corvette; the defenders lost 2 Asat, 1 Cruiser." from a battle's loss lists, or "" when nobody lost anything. */
internal fun lossText(b: JSONObject, ctx: CombatContext): String {
    val att = CombatParse.units(b.optJSONObject("attackerLosses"))
    val def = CombatParse.units(b.optJSONObject("defenderLosses"))
    if (att.isEmpty() && def.isEmpty()) return " No ships were lost."
    val parts = listOfNotNull(
        att.takeIf { it.isNotEmpty() }?.let { "the attackers lost ${unitsText(it, ctx.unitNames)}" },
        def.takeIf { it.isNotEmpty() }?.let { "the defenders lost ${unitsText(it, ctx.unitNames)}" },
    )
    return " " + parts.joinToString("; ").replaceFirstChar { it.uppercase() } + "."
}

/** Does a raw item name one of these companies in a field that looks like an owner, attacker, defender or target? */
internal fun mentionsCompany(item: JSONObject, companies: Set<Long>, depth: Int = 0): Boolean {
    for (k in item.keys()) {
        val v = item.opt(k)
        val looksLikeCompany = k.contains("company", true) || k.contains("attacker", true) || k.contains("defender", true) ||
            k.contains("owner", true) || k.contains("besieger", true) || k.contains("target", true) || k.endsWith("By")
        if (looksLikeCompany && v is Number && v.toLong() in companies) return true
        if (v is JSONObject && depth < 2 && mentionsCompany(v, companies, depth + 1)) return true
        if (v is JSONArray && depth < 2) {
            for (i in 0 until v.length()) if ((v.opt(i) as? JSONObject)?.let { mentionsCompany(it, companies, depth + 1) } == true) return true
        }
    }
    return false
}

/** Field names that change as time passes (a siege's daysLeft): they must never be part of an item's identity. */
private val VOLATILE_FIELD = Regex("(?i)(left|remain|progress|eta|until|expire|elapsed)")

/**
 * An id if the item has one. Otherwise the item's plain fields minus the ones that count down, so the same siege is
 * the same item every hour. (Found in the old app's report: a siege has no id and its daysLeft changes, so keying on
 * the whole content would announce it as new, and as over, at every tick.)
 */
internal fun itemKey(o: JSONObject): String {
    if (o.has("id") && !o.isNull("id")) return o.get("id").toString()
    val parts = o.keys().asSequence().sorted().filter { !VOLATILE_FIELD.containsMatchIn(it) }.mapNotNull { k ->
        val v = o.opt(k)
        if (v is JSONObject || v is JSONArray || v == JSONObject.NULL || v == null) null else "$k=$v"
    }.toList()
    return "h" + parts.joinToString("|").hashCode()
}

/**
 * A siege item as the game gives it (documented in the old bridge): `{siteId, attackerId, defenderId (0 for a faction's
 * outpost), defenderFactionId, startedDay, daysLeft}`. Returns null if the item does not look like one.
 */
internal fun siegeText(o: JSONObject, ctx: CombatContext, ended: Boolean): String? {
    if (!o.has("attackerId") && !o.has("siteId")) return null
    val attackerId = o.optLong("attackerId", -1)
    val defenderId = o.optLong("defenderId", 0)
    val attacker = if (attackerId == ctx.myId) "We" else ctx.companyNames[attackerId] ?: "Company #$attackerId"
    val faction = o.optString("defenderFactionId", "").takeIf { it.isNotEmpty() && it != "null" && defenderId == 0L }
    val defender = when {
        faction != null -> "the ${faction.replace('_', ' ')}'s"
        defenderId == ctx.myId -> "our"
        else -> (ctx.companyNames[defenderId] ?: "Company #$defenderId") + "'s"
    }
    val site = placeText(o.optString("siteId", ""), ctx.placeNames).let { it.replaceFirstChar { c -> c.uppercase() } }
    val head = "$attacker ${if (ended) "ended its siege of" else "laid siege to"} $defender outpost at $site"
    if (ended) return "$head. It most likely fell, or was broken or lifted."
    val left = if (o.has("daysLeft") && !o.isNull("daysLeft")) o.optDouble("daysLeft", Double.NaN) else Double.NaN
    return if (left.isNaN()) "$head." else "$head. Falls in about ${"%.0f".format(java.util.Locale.ROOT, left)} hours unless it is broken."
}

/**
 * Rival warships heading for our places, and battles that involve us. Pure logic. Rules from the old bridge:
 *  - an incoming fleet is a security alert: it is announced even on the very first look, but only once
 *    (a move is remembered by id and destination, so a diverted fleet is announced again);
 *  - ignored: our own and our allies' fleets, fleets with no warships (units with role combat or capital),
 *    targets that are not our places, and Earth and Moon space unless we are marked hostile;
 *  - battles and other combat items are recorded silently the first time; later ones are announced only if they name us or an ally.
 */
class CombatWatcher {
    private var moves = LinkedHashSet<String>()
    private val battles = LinkedHashSet<String>()
    private val others = HashMap<String, LinkedHashSet<String>>()
    private var seeded = false

    fun update(data: FleetMapData, ctx: CombatContext, clock: GameClock?, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val gameNow = clock?.gameDayAt(nowMs) ?: Double.NaN

        fun ignored(m: FleetMove) = ctx.ignore.companyIgnored(m.companyId, ctx.companyNames) || ctx.ignore.placeIgnored(m.toId, ctx.placeNames)
        for (m in data.moves) {
            val key = "${m.id}>${m.toId}"
            if (key in moves) continue
            if (m.companyId == ctx.myId || m.toId !in ctx.ourPlaces || ignored(m)) continue
            val ally = m.companyId in ctx.friends // our alliance's members and its navy: a quiet notice, never an alarm
            val armed = m.units.filterKeys { it in ctx.warUnits }
            if (armed.isEmpty()) continue
            val safe = ctx.ignore.earthMoon && ctx.placeBodies[m.toId] in SAFE_BODIES
            if (safe && !ctx.marked) continue
            val who = ctx.companyNames[m.companyId] ?: "Company #${m.companyId}"
            val what = unitsText(armed, ctx.unitNames)
            val arrive = if (m.arriveDay.isNaN() || clock == null) "" else {
                val delta = clock.realMsFor(m.arriveDay) - nowMs
                " Arrives ${if (delta > 0) TimeText.relative(delta) else "now"}."
            }
            val route = if (m.turnedFrom != null) {
                "has diverted $what (was heading for ${placeText(m.turnedFrom, ctx.placeNames)}) to our ${placeText(m.toId, ctx.placeNames)}."
            } else {
                "is sending $what from ${placeText(m.fromId, ctx.placeNames)} to our ${placeText(m.toId, ctx.placeNames)}."
            }
            val note = if (safe) " We are marked hostile, so we can be attacked even here." else ""
            out += if (ally) Alert(
                "ally_fleet", Priority.NORMAL, "Allied fleet", "$who $route$arrive", gameNow, nowMs,
                "ally:$key", "/fleets/map", "Combat",
            ) else Alert(
                "incoming_fleet", Priority.URGENT, "Incoming fleet", "$who $route$arrive$note", gameNow, nowMs,
                "incoming:$key", "/fleets/map", "Combat",
            )
        }
        // an ignored fleet is not remembered as announced, so un-ignoring it later announces it if it is still on its way
        moves = data.moves.filterNot { ignored(it) }.mapTo(LinkedHashSet()) { "${it.id}>${it.toId}" }

        for (b in data.battles) {
            val key = itemKey(b)
            if (!battles.add(key) || !seeded) continue
            val attacker = b.optLong("attackerId", -1)
            val defender = b.optLong("defenderId", -1)
            if (attacker !in ctx.friends && defender !in ctx.friends) continue
            val us = attacker == ctx.myId || defender == ctx.myId
            val seized = if (b.optBoolean("seized")) " The place was seized." else ""
            val text = "${partyLabel(attacker, ctx, true)} attacked ${partyLabel(defender, ctx, false)} ${placeWhere(b.optString("placeId"), ctx.placeNames)}.$seized${lossText(b, ctx)}"
            val day = b.optDouble("day", gameNow)
            val at = if (b.has("day") && clock != null) clock.realMsFor(b.optDouble("day")) else nowMs
            // a battle we are in is urgent; one that only involves our alliance is a quiet notice that names who fought
            out += if (us) Alert("battle_ours", Priority.URGENT, "Battle involving us", text, day, at, "battle:$key", "/fleets/map", "Combat")
            else Alert("battle_ally", Priority.NORMAL, "Allied battle", text, day, at, "battle:$key", "/fleets/map", "Combat")
        }

        val wreckGroups = LinkedHashMap<String, MutableList<JSONObject>>()
        for ((list, label) in OTHER_LABELS) {
            val set = others.getOrPut(list) { LinkedHashSet() }
            for (item in data.others[list].orEmpty()) {
                val key = itemKey(item)
                if (!set.add(key) || !seeded) continue
                if (!mentionsCompany(item, ctx.friends)) continue
                val where = item.optString("placeId", "").ifEmpty { item.optString("siteId", "") }
                if (list == "wrecks") { // one alert for the wrecks of one battle and owner, not one per wreck
                    wreckGroups.getOrPut("${item.optLong("battleId", -1)}|${item.optLong("ownerId", -1)}|$where") { ArrayList() } += item
                    continue
                }
                val sieged = if (list == "sieges") siegeText(item, ctx, false) else null
                val who = friendsIn(item, ctx.friends)
                val usIn = ctx.myId in who
                val named = who.joinToString(" and ") { partyLabel(it, ctx, false) }.ifEmpty { "us or an ally" }
                val text = sieged ?: ("New $label involving $named" + if (where.isNotEmpty()) " ${placeWhere(where, ctx.placeNames)}." else ".")
                out += if (usIn) Alert("combat_ours", Priority.URGENT, "Combat involving us", text, gameNow, nowMs, "combat:$list:$key", "/fleets/map", "Combat")
                else Alert("combat_ally", Priority.NORMAL, "Allied combat", text, gameNow, nowMs, "combat:$list:$key", "/fleets/map", "Combat")
            }
        }
        for ((groupKey, items) in wreckGroups) {
            val owner = items[0].optLong("ownerId", -1)
            val battle = items[0].optLong("battleId", -1)
            val where = items[0].optString("placeId", "")
            val units = LinkedHashMap<String, Int>()
            items.forEach { w -> w.optString("unitId", "").ifEmpty { "ship" }.let { u -> units[u] = (units[u] ?: 0) + 1 } }
            val ofWhom = if (owner == ctx.myId) "ours" else "of ${partyLabel(owner, ctx, false)}"
            val text = "${unitsText(units, ctx.unitNames)} $ofWhom ${if (items.size == 1) "was" else "were"} wrecked ${placeWhere(where, ctx.placeNames)}" +
                (if (battle >= 0) " (battle $battle)." else ".")
            val key = "wreck:$groupKey:" + items.map { itemKey(it) }.sorted().joinToString(",").hashCode()
            out += if (owner == ctx.myId) Alert("combat_ours", Priority.URGENT, "Our ships were wrecked", text, gameNow, nowMs, key, "/fleets/map", "Combat")
            else Alert("wreck_ally", Priority.NORMAL, "Allied ships wrecked", text, gameNow, nowMs, key, "/fleets/map", "Combat")
        }
        while (battles.size > MAX_KEPT) battles.remove(battles.first())
        seeded = true
        return out
    }

    fun snapshotJson(): String = JSONObject()
        .put("seeded", seeded).put("moves", JSONArray(moves.toList())).put("battles", JSONArray(battles.toList()))
        .put("others", JSONObject().also { o -> others.forEach { (k, v) -> o.put(k, JSONArray(v.toList())) } }).toString()

    companion object {
        val SAFE_BODIES = setOf("earth", "moon")
        const val MAX_KEPT = 500
        private val OTHER_LABELS = listOf("engagements" to "fight under way", "sieges" to "siege", "wrecks" to "wreck")

        fun restore(json: String): CombatWatcher = CombatWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                o.optJSONArray("moves")?.let { a -> for (i in 0 until a.length()) w.moves += a.optString(i) }
                o.optJSONArray("battles")?.let { a -> for (i in 0 until a.length()) w.battles += a.optString(i) }
                o.optJSONObject("others")?.let { x ->
                    for (k in x.keys()) x.optJSONArray(k)?.let { a -> w.others[k] = LinkedHashSet<String>().also { s -> for (i in 0 until a.length()) s += a.optString(i) } }
                }
            }
        }
    }
}

/**
 * Our own battles, duels and sieges from `/fleets`. Their item shapes are unknown until one happens, so items are
 * tracked by id (or by content when there is none) and described generically. A new item is announced even on the
 * first look (it is about us, and fires once); one that goes away is reported as over, but not on the first look.
 */
class OwnFleetsWatcher {
    private val seen = HashMap<String, LinkedHashMap<String, String>>() // list -> key -> the item as JSON text
    private var seeded = false

    fun update(lists: Map<String, List<JSONObject>>, ctx: CombatContext, clock: GameClock?, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val gameNow = clock?.gameDayAt(nowMs) ?: Double.NaN
        for ((list, labels) in LISTS) {
            val items = lists[list].orEmpty().associate { itemKey(it) to it }
            val before = seen.getOrPut(list) { LinkedHashMap() }
            for ((key, item) in items) if (key !in before) {
                val text = if (list == "ourSieges") siegeText(item, ctx, false) else null
                out += Alert("our_combat", Priority.URGENT, labels.first, text ?: "${labels.first}${describe(item, ctx)}", gameNow, nowMs, "own:$list:$key:start", "/fleets", "Combat")
            }
            if (seeded) for ((key, raw) in before) if (key !in items) {
                val old = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                val text = if (list == "ourSieges") siegeText(old, ctx, true) else null
                out += Alert("our_combat_over", Priority.NORMAL, labels.second, text ?: "${labels.second}${describe(old, ctx)}", gameNow, nowMs, "own:$list:$key:end", "/fleets", "Combat")
            }
            before.clear()
            items.forEach { (k, v) -> before[k] = v.toString() }
        }
        seeded = true
        return out
    }

    private fun describe(o: JSONObject, ctx: CombatContext): String {
        val place = listOf("placeId", "siteId", "where").firstNotNullOfOrNull { k -> o.optString(k, "").takeIf { it.isNotEmpty() } }
        return if (place != null) " at ${placeText(place, ctx.placeNames)}." else "."
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).also { o ->
        seen.forEach { (list, m) -> o.put(list, JSONObject().also { x -> m.forEach { (k, v) -> x.put(k, v) } }) }
    }.toString()

    companion object {
        /** list name -> (title when it appears, title when it ends) */
        val LISTS = linkedMapOf(
            "engagementOrders" to ("Our fleet is in battle" to "Battle over"),
            "duels" to ("Duel started" to "Duel finished"),
            "ourSieges" to ("Siege we are part of" to "Siege ended"),
        )

        fun restore(json: String): OwnFleetsWatcher = OwnFleetsWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                for (list in LISTS.keys) o.optJSONObject(list)?.let { x ->
                    w.seen[list] = LinkedHashMap<String, String>().also { m -> for (k in x.keys()) m[k] = x.optString(k) }
                }
            }
        }
    }
}


/**
 * Rival armed fleets heading for our places right now, for the "Needs attention" card. Same filters as the incoming-fleet alert
 * (not ours, not allied, armed, our place, not ignored, Earth and Moon space only when we are marked), with no memory of what was announced.
 */
fun incomingFleetLines(data: FleetMapData, ctx: CombatContext, clock: GameClock?, nowMs: Long): List<AttentionLine> {
    val out = ArrayList<AttentionLine>()
    for (m in data.moves) {
        if (m.companyId == ctx.myId || m.companyId in ctx.friends || m.toId !in ctx.ourPlaces) continue
        if (ctx.ignore.companyIgnored(m.companyId, ctx.companyNames) || ctx.ignore.placeIgnored(m.toId, ctx.placeNames)) continue
        val armed = m.units.filterKeys { it in ctx.warUnits }
        if (armed.isEmpty()) continue
        if (ctx.ignore.earthMoon && ctx.placeBodies[m.toId] in CombatWatcher.SAFE_BODIES && !ctx.marked) continue
        val who = ctx.companyNames[m.companyId] ?: "Company #${m.companyId}"
        val arrive = if (m.arriveDay.isNaN() || clock == null) "" else {
            val delta = clock.realMsFor(m.arriveDay) - nowMs
            if (delta > 0) " Arrives ${TimeText.relative(delta)}." else ""
        }
        out += AttentionLine(
            "fleet", "Incoming fleet at ${placeText(m.toId, ctx.placeNames)}",
            "$who: ${unitsText(armed, ctx.unitNames)} from ${placeText(m.fromId, ctx.placeNames)}.$arrive",
        )
    }
    return out
}
