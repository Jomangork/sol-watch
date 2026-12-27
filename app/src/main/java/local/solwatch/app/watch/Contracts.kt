package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/*
 * Contracts and deals (the owner's decisions, 2026-11-20, the design notes): option B.
 *  - the contract board: ONE alert per read for the new offers that pass the user's filter (never one alert per offer);
 *  - repair offers are not part of the digest: ours and other companies' each get their own kind;
 *  - our own contract results (money coming in);
 *  - alliance jobs: one digest at most every 12 hours;
 *  - deals: an alert only for the other side's actions (a new offer to us, a counter-offer, their answer to our proposal),
 *    never for our own accept; reminders 6 hours and 1 hour before an offer to us runs out;
 *  - ship-broker listings: Silent (History only).
 * Everything is silent at the first look after install (what is already there is only recorded).
 * Loudness comes from the alert kind and the user's levels, never from a symbol in the text.
 */

// ---------------------------------------------------------------------------------------------------------------- contracts

data class Offer(
    val id: String, val tier: String?, val kind: String, val client: String, val title: String,
    val money: Double, val rp: Double, val postedDay: Double?, val expiresDay: Double?,
    val factionId: String?, val standingGain: Double?, val standingRival: Double?, val targetCompanyId: Long?,
    val storyId: String? = null,
) {
    /** Offers to repair a craft: not part of the digest. UNVERIFIED shape (no repair offer in the saved reply). */
    val isRepair: Boolean get() = kind.contains("repair", ignoreCase = true) || title.startsWith("Repair ", ignoreCase = true)
}

data class WonContract(val id: String, val companyId: Long?, val title: String, val money: Double, val rp: Double, val day: Double?)
data class AllianceJob(val id: String, val title: String, val money: Double, val rp: Double, val expiresDay: Double?, val open: Boolean)
data class ContractsState(val offers: List<Offer>, val won: List<WonContract>, val alliance: List<AllianceJob>)

object ContractsParse {
    @Throws(JSONException::class)
    fun parse(body: String): ContractsState {
        val o = JSONObject(body)
        val offers = ArrayList<Offer>()
        o.optJSONArray("offers")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                val st = x.optJSONObject("standing")
                val r = x.optJSONObject("reward")
                offers += Offer(
                    x.optString("id"), x.optString("tier").ifEmpty { null }, x.optString("kind"), x.optString("client"), x.optString("title"),
                    r?.optDouble("money", 0.0) ?: 0.0, r?.optDouble("rp", 0.0) ?: 0.0,
                    x.num("postedDay"), x.num("expiresDay"), x.optString("factionId").ifEmpty { null },
                    st?.num("gain"), st?.num("rival"), if (x.has("targetCompanyId") && !x.isNull("targetCompanyId")) x.optLong("targetCompanyId") else null,
                    x.optString("storyId").ifEmpty { null },
                )
            }
        }
        val won = ArrayList<WonContract>()
        o.optJSONArray("won")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                val r = x.optJSONObject("reward")
                won += WonContract(
                    x.optString("contractId"), if (x.has("companyId") && !x.isNull("companyId")) x.optLong("companyId") else null,
                    x.optString("title"), r?.optDouble("money", 0.0) ?: 0.0, r?.optDouble("rp", 0.0) ?: 0.0, x.num("day"),
                )
            }
        }
        val alliance = ArrayList<AllianceJob>()
        o.optJSONArray("allianceContracts")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                val r = x.optJSONObject("reward")
                alliance += AllianceJob(
                    x.optString("id"), x.optString("title"), r?.optDouble("money", 0.0) ?: 0.0, r?.optDouble("rp", 0.0) ?: 0.0,
                    x.num("expiresDay"), x.isNull("wonBy") || !x.has("wonBy"),
                )
            }
        }
        return ContractsState(offers, won, alliance)
    }

    private fun JSONObject.num(k: String): Double? = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
}

/**
 * What the user wants on the board digest. Every ticked filter must pass (ticking more narrows the digest);
 * nothing ticked = every offer passes.
 */
data class ContractFilter(
    val minRewardM: Double? = null,
    val requireRp: Boolean = false,
    val tiers: Set<String> = emptySet(),
    val wonKindsOnly: Boolean = false,
) {
    val isOff: Boolean get() = minRewardM == null && !requireRp && tiers.isEmpty() && !wonKindsOnly

    /** [wonWords]: the first words of the titles of contracts we have won ("Deliver", "Launch", ...), our stand-in for the kind. */
    fun passes(o: Offer, wonWords: Set<String>): Boolean {
        if (minRewardM != null && o.money < minRewardM) return false
        if (requireRp && o.rp <= 0) return false
        if (tiers.isNotEmpty() && (o.tier ?: NO_TIER) !in tiers) return false
        if (wonKindsOnly && leadWord(o.title) !in wonWords) return false
        return true
    }

    fun toJson(): JSONObject = JSONObject().put("minRewardM", minRewardM ?: JSONObject.NULL).put("requireRp", requireRp)
        .put("tiers", JSONArray(tiers.toList())).put("wonKindsOnly", wonKindsOnly)

    companion object {
        const val NO_TIER = "no tier"
        val TIER_CHOICES = listOf("newcomer", "mid", "leader", NO_TIER)

        fun leadWord(title: String): String = title.trim().substringBefore(' ').lowercase(Locale.ROOT)

        fun fromJson(o: JSONObject?): ContractFilter {
            if (o == null) return ContractFilter()
            val tiers = HashSet<String>()
            o.optJSONArray("tiers")?.let { a -> for (i in 0 until a.length()) tiers += a.optString(i) }
            return ContractFilter(
                if (o.has("minRewardM") && !o.isNull("minRewardM")) o.optDouble("minRewardM") else null,
                o.optBoolean("requireRp", false), tiers, o.optBoolean("wonKindsOnly", false),
            )
        }
    }
}

object GameText {
    /** d36: money in millions as on Home ("$123B", "$1.23B", "$153M"); under $10M keeps one decimal ("$2.5M") so small rewards are not rounded away. */
    fun money(m: Double): String = when {
        m < 0 -> "-" + money(-m)
        m < 10.0 -> "$" + String.format(Locale.ROOT, "%.1f", m) + "M"
        else -> MoneyText.rate(m)
    }
    fun reward(money: Double, rp: Double): String =
        money(money) + if (rp > 0) " + ${String.format(Locale.ROOT, "%,.0f", rp)} RP" else ""
    fun tidy(id: String): String = id.replace('_', ' ').replace('/', ' ').trim().replaceFirstChar { it.uppercase() }
    fun tonnes(q: Double): String = String.format(Locale.ROOT, "%,.0f", q) + " t"
}

class ContractWatcher {
    private var seeded = false
    private val seenOffers = LinkedHashSet<String>()
    private val seenWon = LinkedHashSet<String>()
    private val seenAlliance = LinkedHashSet<String>()
    private val pendingAlliance = LinkedHashMap<String, AllianceJob>()
    private var lastAllianceMs = 0L

    /** [maxedNotes]: faction id to "WSA standing is maxed until 4:03 AM" for factions whose daily standing is used up (d47); empty when unknown. */
    fun update(s: ContractsState, ourId: Long?, filter: ContractFilter, clock: GameClock?, nowMs: Long, maxedNotes: Map<String, String> = emptyMap()): List<Alert> {
        val out = ArrayList<Alert>()
        val gameNow = clock?.gameDayAt(nowMs) ?: 0.0
        fun alert(kind: String, title: String, text: String, key: String) =
            Alert(kind, Priority.NORMAL, title, text, gameNow, nowMs, key, "/contracts", "Contracts")
        fun left(day: Double?): String = if (day == null || clock == null) "" else {
            val ms = clock.realMsFor(day) - nowMs
            if (ms > 0) ", ${TimeSpan.words(ms)} left" else ""
        }

        val first = !seeded
        val ourWins = if (ourId == null) emptyList() else s.won.filter { it.companyId == ourId }
        val wonWords = ourWins.map { ContractFilter.leadWord(it.title) }.toSet()

        // ---- the board
        val fresh = s.offers.filter { it.id !in seenOffers }
        seenOffers += fresh.map { it.id }
        seenOffers.retainAll(s.offers.map { it.id }.toSet().plus(fresh.map { it.id }))
        if (!first) {
            val (repairs, board) = fresh.partition { it.isRepair }
            for (r in repairs) {
                val ours = ourId != null && r.targetCompanyId == ourId
                out += alert(
                    if (ours) "contract_repair_ours" else "contract_repair_other",
                    if (ours) "Repair offer for your craft" else "Repair offer on the board",
                    "${r.title}: ${GameText.reward(r.money, r.rp)}${left(r.expiresDay)}." + standingText(r, maxedNotes),
                    "contract_repair:${r.id}",
                )
            }
            val passing = board.filter { filter.passes(it, wonWords) }.sortedByDescending { it.money }
            if (passing.isNotEmpty()) {
                val best = passing.take(3).joinToString(" ") { o ->
                    "${o.title}: ${GameText.reward(o.money, o.rp)}${left(o.expiresDay)}." + standingText(o, maxedNotes)
                }
                val more = if (passing.size > 3) " ${passing.size - 3} more." else ""
                out += alert(
                    "contract_digest",
                    if (passing.size == 1) "New contract on the board" else "${passing.size} new contracts on the board",
                    best + more, "contract_digest:" + passing.joinToString(",") { it.id },
                )
            }
        }

        // ---- our own results
        val freshWins = ourWins.filter { it.id !in seenWon }
        seenWon += ourWins.map { it.id }
        if (!first) for (w in freshWins) {
            out += alert("contract_result", "Contract complete", "${w.title}: ${GameText.reward(w.money, w.rp).let { "+$it" }}.", "contract_result:${w.id}")
        }

        // ---- alliance jobs: one digest at most every 12 hours
        val open = s.alliance.filter { it.open }
        for (j in open) if (j.id !in seenAlliance) {
            seenAlliance += j.id
            if (!first) pendingAlliance[j.id] = j
        }
        pendingAlliance.keys.retainAll(open.map { it.id }.toSet())
        if (!first && pendingAlliance.isNotEmpty() && nowMs - lastAllianceMs >= ALLIANCE_GAP_MS) {
            val jobs = pendingAlliance.values.sortedByDescending { it.money }
            val best = jobs.take(3).joinToString(" ") { "${it.title}: ${GameText.reward(it.money, it.rp)}${left(it.expiresDay)}." }
            out += alert(
                "alliance_jobs",
                if (jobs.size == 1) "New alliance job" else "${jobs.size} new alliance jobs",
                best + if (jobs.size > 3) " ${jobs.size - 3} more." else "", "alliance_jobs:" + jobs.joinToString(",") { it.id },
            )
            pendingAlliance.clear()
            lastAllianceMs = nowMs
        }
        seeded = true
        return out
    }

    private fun standingText(o: Offer, maxedNotes: Map<String, String> = emptyMap()): String {
        val g = o.standingGain ?: return ""
        val who = o.factionId?.let { " with ${GameText.tidy(it)}" } ?: ""
        val r = o.standingRival?.let { ", rivals -${String.format(Locale.ROOT, "%,.0f", kotlin.math.abs(it))}" } ?: ""
        val maxed = o.factionId?.let { maxedNotes[it] }?.let { " $it." } ?: ""
        return " Standing +${String.format(Locale.ROOT, "%,.0f", g)}$who$r.$maxed"
    }

    fun snapshotJson(): String = JSONObject()
        .put("seeded", seeded).put("offers", JSONArray(seenOffers.toList())).put("won", JSONArray(seenWon.toList()))
        .put("alliance", JSONArray(seenAlliance.toList())).put("lastAllianceMs", lastAllianceMs)
        .put("pending", JSONArray().also { a -> pendingAlliance.values.forEach { j ->
            a.put(JSONObject().put("id", j.id).put("title", j.title).put("money", j.money).put("rp", j.rp).put("exp", j.expiresDay ?: JSONObject.NULL))
        } })
        .toString()

    companion object {
        const val ALLIANCE_GAP_MS = 12 * 3_600_000L

        fun restore(json: String): ContractWatcher = ContractWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                o.optJSONArray("offers")?.let { a -> for (i in 0 until a.length()) w.seenOffers += a.getString(i) }
                o.optJSONArray("won")?.let { a -> for (i in 0 until a.length()) w.seenWon += a.getString(i) }
                o.optJSONArray("alliance")?.let { a -> for (i in 0 until a.length()) w.seenAlliance += a.getString(i) }
                w.lastAllianceMs = o.optLong("lastAllianceMs")
                o.optJSONArray("pending")?.let { a ->
                    for (i in 0 until a.length()) {
                        val x = a.getJSONObject(i)
                        w.pendingAlliance[x.getString("id")] = AllianceJob(x.getString("id"), x.getString("title"), x.optDouble("money"), x.optDouble("rp"),
                            if (x.isNull("exp")) null else x.optDouble("exp"), true)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------- deals

data class DealTerm(val kind: String, val siteId: String?, val placeId: String?, val goodId: String?, val qty: Double?, val amount: Double?)

data class Deal(
    val id: Long, val status: String, val withName: String, val withParty: String,
    val give: List<DealTerm>, val get: List<DealTerm>, val ourMove: Boolean, val fromParty: Boolean,
    val round: Int, val expiresDay: Double?,
)

data class Listing(val sid: Long, val name: String, val unitId: String, val price: Double)
data class FactionsState(val deals: List<Deal>, val listings: List<Listing>)

object FactionsParse {
    @Throws(JSONException::class)
    fun parse(body: String): FactionsState {
        val o = JSONObject(body)
        val deals = ArrayList<Deal>()
        o.optJSONArray("deals")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                val us = x.optString("us", "a").ifEmpty { "a" }
                val them = if (us == "a") "b" else "a"
                val w = x.optJSONObject("with")
                val terms = x.optJSONObject("terms")
                deals += Deal(
                    x.optLong("id"), x.optString("status"), w?.optString("name").orEmpty().ifEmpty { w?.optString("id").orEmpty() },
                    w?.optString("party").orEmpty(), terms(terms?.optJSONArray(us)), terms(terms?.optJSONArray(them)),
                    x.optString("turn") == us, x.optBoolean("fromParty", false), x.optInt("round", 1),
                    if (x.has("expiresDay") && !x.isNull("expiresDay")) x.optDouble("expiresDay") else null,
                )
            }
        }
        val listings = ArrayList<Listing>()
        o.optJSONArray("shipbroker")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                listings += Listing(x.optLong("sid"), x.optString("name"), x.optString("unitId"), x.optDouble("price", 0.0))
            }
        }
        return FactionsState(deals, listings)
    }

    private fun terms(a: JSONArray?): List<DealTerm> {
        val out = ArrayList<DealTerm>()
        if (a != null) for (i in 0 until a.length()) {
            val t = a.optJSONObject(i) ?: continue
            out += DealTerm(
                t.optString("kind"), t.optString("siteId").ifEmpty { null }, t.optString("placeId").ifEmpty { null },
                t.optString("goodId").ifEmpty { null }, if (t.has("qty")) t.optDouble("qty") else null, if (t.has("amount")) t.optDouble("amount") else null,
            )
        }
        return out
    }
}

class DealWatcher(private val marksHours: List<Int> = listOf(6, 1)) {
    private var seeded = false
    private data class Seen(val status: String, val ourMove: Boolean, val round: Int, val mark: Int)
    private val seen = LinkedHashMap<Long, Seen>()
    private val listingsSeen = LinkedHashSet<Long>()

    /** [holdings]: what we hold of a good at a place (good id, place id), or null when unknown; used to say whether we can cover a deal. */
    fun update(
        s: FactionsState, placeNames: Map<String, String>, goodNames: Map<String, String>, clock: GameClock?, nowMs: Long,
        holdings: (String, String) -> Double? = { _, _ -> null },
    ): List<Alert> {
        val out = ArrayList<Alert>()
        val gameNow = clock?.gameDayAt(nowMs) ?: 0.0
        fun alert(kind: String, title: String, text: String, key: String) =
            Alert(kind, Priority.NORMAL, title, text, gameNow, nowMs, key, "/factions", "Contracts")
        val first = !seeded

        for (d in s.deals) {
            val before = seen[d.id]
            val hours = d.expiresDay?.let { day -> clock?.let { (it.realMsFor(day) - nowMs) / 3_600_000.0 } }
            val offerToUs = d.status == "open" && d.ourMove
            // the expiry marks already behind a deal first seen count as handled (no late warning for something just arrived)
            var mark = before?.mark ?: (if (hours == null) -1 else marksHours.indexOfLast { hours <= it })
            if (!first) {
                if (before == null) {
                    if (offerToUs && d.fromParty) out += offer(d, "New deal offer", placeNames, goodNames, hours, holdings, ::alert)
                } else {
                    if (offerToUs && d.fromParty && d.round > before.round) out += offer(d, "Updated deal offer", placeNames, goodNames, hours, holdings, ::alert)
                    if (!d.fromParty) { // we proposed it: the other side's answer is news
                        if (before.status != d.status && d.status in ANSWERS) out += answer(d, placeNames, goodNames, ::alert)
                        else if (d.status == "open" && d.ourMove && !before.ourMove) out += offer(d, "Counter-offer", placeNames, goodNames, hours, holdings, ::alert)
                    }
                }
                if (offerToUs && hours != null && hours > 0) {
                    val crossed = marksHours.indexOfLast { hours <= it }
                    if (crossed > mark) {
                        mark = crossed
                        val soon = marksHours[crossed] <= 1
                        out += alert(
                            if (soon) "deal_expiring_soon" else "deal_expiring",
                            "Deal offer runs out soon",
                            "The offer from ${d.withName} runs out in ${TimeSpan.words((hours * 3_600_000).toLong())}: ${terms(d, placeNames, goodNames)}.",
                            "deal_expiring:${d.id}:${marksHours[crossed]}",
                        )
                    }
                }
            }
            seen[d.id] = Seen(d.status, d.ourMove, d.round, mark)
        }
        seen.keys.retainAll(s.deals.map { it.id }.toSet())

        val fresh = s.listings.filter { it.sid !in listingsSeen }
        listingsSeen += fresh.map { it.sid }
        listingsSeen.retainAll(s.listings.map { it.sid }.toSet())
        if (!first && fresh.isNotEmpty()) {
            val text = fresh.take(3).joinToString(", ") { "${GameText.tidy(it.unitId)} ${it.name} at ${GameText.money(it.price)}" } +
                if (fresh.size > 3) " and ${fresh.size - 3} more" else ""
            out += alert("shipbroker_listed", if (fresh.size == 1) "Ship listed on the broker" else "${fresh.size} ships listed on the broker", "$text.", "broker:" + fresh.joinToString(",") { it.sid.toString() })
        }
        seeded = true
        return out
    }

    private fun offer(d: Deal, title: String, places: Map<String, String>, goods: Map<String, String>, hours: Double?, holdings: (String, String) -> Double?, alert: (String, String, String, String) -> Alert): Alert {
        val left = if (hours != null && hours > 0) " About ${TimeSpan.words((hours * 3_600_000).toLong())} left." else ""
        return alert("deal_offer", "$title from ${d.withName}", terms(d, places, goods) + "." + holdingText(d, goods, holdings) + left, "deal_offer:${d.id}:${d.round}")
    }

    /** "You hold 92,621 t Steel there, enough." or "You hold only 3,000 t Steel there: 2,832 t short." for each good we would give; nothing when unknown. */
    fun holdingText(d: Deal, goods: Map<String, String>, holdings: (String, String) -> Double?): String {
        val parts = d.give.filter { it.kind == "goods" && it.goodId != null && it.placeId != null && it.qty != null }.mapNotNull { t ->
            val held = holdings(t.goodId!!, t.placeId!!) ?: return@mapNotNull null
            val name = goods[t.goodId] ?: GameText.tidy(t.goodId)
            if (held >= t.qty!!) "You hold ${GameText.tonnes(held)} $name there, enough."
            else "You hold only ${GameText.tonnes(held)} $name there: ${GameText.tonnes(t.qty - held)} short."
        }
        return if (parts.isEmpty()) "" else " " + parts.joinToString(" ")
    }

    private fun answer(d: Deal, places: Map<String, String>, goods: Map<String, String>, alert: (String, String, String, String) -> Alert): Alert {
        val what = when (d.status) { "accepted" -> "accepted"; "declined" -> "declined"; else -> d.status }
        return alert("deal_answer", "${d.withName} $what your deal", terms(d, places, goods) + ".", "deal_answer:${d.id}:${d.status}")
    }

    /** "you give 5,833 t Steel at Arkhangelsk, they give $7.3M" */
    fun terms(d: Deal, places: Map<String, String>, goods: Map<String, String>): String =
        "you give ${list(d.give, places, goods)}, they give ${list(d.get, places, goods)}"

    private fun list(t: List<DealTerm>, places: Map<String, String>, goods: Map<String, String>): String =
        if (t.isEmpty()) "nothing" else t.joinToString(" and ") { x ->
            when (x.kind) {
                "money" -> GameText.money(x.amount ?: 0.0)
                "goods" -> "${GameText.tonnes(x.qty ?: 0.0)} ${goods[x.goodId] ?: GameText.tidy(x.goodId.orEmpty())}" +
                    (x.placeId?.let { " at ${places[it] ?: GameText.tidy(it)}" } ?: "")
                "plot" -> "a plot" + (x.siteId?.let { " at ${places[it] ?: GameText.tidy(it)}" } ?: "")
                else -> GameText.tidy(x.kind)
            }
        }

    /** When the next expiry mark of an open offer to us is due (Unix ms), or null. */
    fun nextDueMs(s: FactionsState?, clock: GameClock?): Long? {
        if (s == null || clock == null) return null
        return s.deals.asSequence().filter { it.status == "open" && it.ourMove && it.expiresDay != null }.mapNotNull { d ->
            val mark = seen[d.id]?.mark ?: -1
            val next = marksHours.getOrNull(mark + 1) ?: return@mapNotNull null
            clock.realMsFor(d.expiresDay!!) - next * 3_600_000L
        }.minOrNull()
    }

    fun snapshotJson(): String = JSONObject().put("seeded", seeded)
        .put("deals", JSONObject().also { o -> seen.forEach { (k, v) -> o.put(k.toString(), JSONArray(listOf(v.status, v.ourMove, v.round, v.mark))) } })
        .put("listings", JSONArray(listingsSeen.toList())).toString()

    companion object {
        private val ANSWERS = setOf("accepted", "declined")

        fun restore(json: String): DealWatcher = DealWatcher().also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                o.optJSONObject("deals")?.let { d -> for (k in d.keys()) { val a = d.getJSONArray(k); w.seen[k.toLong()] = Seen(a.getString(0), a.getBoolean(1), a.getInt(2), a.getInt(3)) } }
                o.optJSONArray("listings")?.let { a -> for (i in 0 until a.length()) w.listingsSeen += a.getLong(i) }
            }
        }
    }
}
