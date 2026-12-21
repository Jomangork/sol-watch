package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * The UEG tax rate, as the game's client works it out (checked by the API chat on 7 Dec 2026 against our samples:
 * 0.50 x 0.75 = 0.375 matched `/industry` salesTaxRate / salesRate, and 0.1875 with the tax cut deal).
 *  - Base from our score: 5% up to 500, then straight lines to 25% at 2,000 and 50% at 5,000, flat after.
 *  - Times (1 - the UEG band's cut): Trusted 0, Partner 10%, Ally 20%, Guardian 25%.
 *  - A UEG tax cut agreement halves what is left, on sales at Earth's markets only (not on space income).
 * Security Council policies can move it too; the client leaves those to the server, so they are not counted here.
 */
object UegTax {
    private val TABLE = listOf(500.0 to 0.05, 2000.0 to 0.25, 5000.0 to 0.5)
    const val DEAL_CUT = 0.5

    fun base(score: Double): Double {
        if (score <= TABLE.first().first) return TABLE.first().second
        for (i in 1 until TABLE.size) {
            val (x1, y1) = TABLE[i]
            if (score <= x1) {
                val (x0, y0) = TABLE[i - 1]
                return y0 + (y1 - y0) * (score - x0) / (x1 - x0)
            }
        }
        return TABLE.last().second
    }

    /** The cut of the UEG band we are in, by tier name from `/me`, or by standing when the tier is missing. */
    fun bandCut(tier: String?, standing: Double? = null): Double = when (tier?.lowercase(Locale.ROOT)) {
        "guardian" -> 0.25
        "ally" -> 0.20
        "partner" -> 0.10
        "trusted" -> 0.0
        null -> when {
            standing == null -> 0.0
            standing >= 75 -> 0.25
            standing >= 50 -> 0.20
            standing >= 25 -> 0.10
            else -> 0.0
        }
        else -> 0.0
    }

    /** The rate on sales at Earth's markets; [deal] = a UEG tax cut agreement is running. */
    fun salesRate(score: Double, tier: String?, standing: Double?, deal: Boolean): Double =
        base(score) * (1 - bandCut(tier, standing)) * (if (deal) 1 - DEAL_CUT else 1.0)

    /** The rate on what spacecraft earn in Earth and Moon space (the deal does not touch it). */
    fun spaceRate(score: Double, tier: String?, standing: Double?): Double = salesRate(score, tier, standing, false)

    /** "37.5%", "18.75%", "50%". */
    fun pct(rate: Double): String {
        val s = String.format(Locale.ROOT, "%.2f", rate * 100).trimEnd('0').trimEnd('.')
        return "$s%"
    }
}

/** The end of our UEG tax cut agreement, for Home: [endMs] is the latest end we have seen (kept after the agreement leaves the list). */
data class TaxDealView(val endMs: Long) {
    fun running(nowMs: Long) = nowMs < endMs
    /** True for 24 hours after it ended without a renewal (Home's warning mark). */
    fun lapsedRecently(nowMs: Long) = nowMs >= endMs && nowMs - endMs < AgreementWatcher.MARK_MS
}

/** One agreement under way, from `/factions` `agreements`. Deals for the same thing stack: the API then shows one agreement with a later end. */
data class Agreement(val kind: String, val withId: String, val withName: String, val weGive: Boolean, val endDay: Double) {
    /** Same kind, same other side, same direction = the same agreement (a renewal only moves its end). */
    val key: String get() = "$kind:$withId:${if (weGive) "give" else "get"}"
    val label: String get() = Agreements.label(kind)
}

object Agreements {
    const val WHERE = "Empire \u203A Diplomacy"

    fun parse(factionsBody: String): List<Agreement> {
        val a = runCatching { JSONObject(factionsBody).optJSONArray("agreements") }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { x ->
            val end = x.optDouble("endDay", Double.NaN).takeUnless { it.isNaN() } ?: return@mapNotNull null
            val w = x.optJSONObject("with")
            Agreement(
                x.optString("kind"), w?.optString("id").orEmpty(), w?.optString("name").orEmpty().ifEmpty { w?.optString("id").orEmpty() },
                x.optBoolean("weGive", false), end,
            )
        }.filter { it.kind.isNotEmpty() }
    }

    private val LABELS = mapOf("ueg_tax" to "UEG tax cut", "passage" to "Free passage", "pact" to "Non-aggression pact", "tariff" to "Tariff waiver", "relay" to "Relay access", "payment" to "Payment a day")
    fun label(kind: String) = LABELS[kind] ?: kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

object TaxDeal {
    const val STATE = "ueg_tax_deal"
    const val WHERE = Agreements.WHERE

    /** The latest end (game day) of a `ueg_tax` agreement in `/factions`, or null when there is none. */
    fun endDay(factionsBody: String): Double? = Agreements.parse(factionsBody).filter { it.kind == "ueg_tax" }.maxOfOrNull { it.endDay }

    fun json(endMs: Long?): String = JSONObject().put("endMs", endMs ?: JSONObject.NULL).toString()

    fun parse(json: String?): TaxDealView? {
        val o = runCatching { JSONObject(json ?: return null) }.getOrNull() ?: return null
        if (o.isNull("endMs")) return null
        return TaxDealView(o.optLong("endMs"))
    }
}

/**
 * Warnings before an agreement runs out (24, 12, 6 and 1 hours, on the app's one ladder) and one when it has run out
 * without a renewal (the owner, 7 Dec 2026). Deals stack, so a renewal just moves the end later, and the warnings start
 * again from the new end. Only the ends are remembered, so an agreement may leave the API's list once it is over.
 * The UEG tax cut has its own alert kinds (it costs the most when it lapses); every other agreement shares one pair.
 */
class AgreementWatcher(private val marksHours: List<Int> = listOf(24, 12, 6, 1)) {
    private data class Seen(val label: String, val withName: String, val ueg: Boolean, val endMs: Long, val mark: Int, val ended: Boolean)
    private val seen = LinkedHashMap<String, Seen>()

    /** The latest end of the UEG tax cut (Unix ms), kept after it ends; null when we never had one. */
    val taxEndMs: Long? get() = seen.values.filter { it.ueg }.maxOfOrNull { it.endMs }

    fun update(list: List<Agreement>, clock: GameClock?, nowMs: Long): List<Alert> {
        if (clock == null) return emptyList()
        for (a in list) {
            val end = clock.realMsFor(a.endDay)
            val before = seen[a.key]
            if (before == null || end > before.endMs) {
                // new, or renewed: the marks already behind count as handled (no late warning for what just arrived)
                val hours = (end - nowMs) / 3_600_000.0
                seen[a.key] = Seen(a.label, a.withName, a.kind == "ueg_tax", end, marksHours.indexOfLast { hours <= it }, nowMs >= end)
            }
        }
        val out = ArrayList<Alert>()
        val gameNow = clock.gameDayAt(nowMs)
        for ((key, s) in seen.entries.toList()) {
            val hours = (s.endMs - nowMs) / 3_600_000.0
            val kindPrefix = if (s.ueg) "ueg_tax_cut" else "agreement"
            val name = if (s.ueg) "UEG tax cut" else "${s.label} with ${s.withName}"
            if (hours > 0) {
                val crossed = marksHours.indexOfLast { hours <= it }
                if (crossed > s.mark) {
                    seen[key] = s.copy(mark = crossed)
                    val h = marksHours[crossed]
                    out += Alert(
                        "${kindPrefix}_ending", Priority.NORMAL, "$name ends in ${if (h == 1) "1 hour" else "$h hours"}",
                        (if (s.ueg) "After that, Earth sales pay the full UEG tax. " else "") + "Renew in ${Agreements.WHERE}; a renewal adds its days to this one.",
                        gameNow, nowMs, "${kindPrefix}_ending:$key:${s.endMs}:$h", "/factions", "Company",
                    )
                }
            } else if (!s.ended) {
                seen[key] = s.copy(ended = true)
                if (nowMs - s.endMs < MARK_MS) out += Alert(
                    "${kindPrefix}_ended", Priority.NORMAL, "$name ended",
                    (if (s.ueg) "Earth sales pay the full UEG tax again. " else "") + "Renew in ${Agreements.WHERE}.",
                    gameNow, nowMs, "${kindPrefix}_ended:$key:${s.endMs}", "/factions", "Company",
                )
            }
            // long over: forget it (the tax cut is kept a day longer for Home's mark)
            if (nowMs - s.endMs > 2 * MARK_MS) seen.remove(key)
        }
        return out
    }

    /** When the next warning or end is due (Unix ms), so a read of `/factions` lands just after it; null when none is pending. */
    fun nextDueMs(nowMs: Long): Long? = seen.values.mapNotNull { s ->
        val next = marksHours.getOrNull(s.mark + 1)
        when {
            next != null -> s.endMs - next * 3_600_000L + 30_000L
            !s.ended -> s.endMs + 60_000L
            else -> null
        }
    }.minOrNull()?.coerceAtLeast(nowMs)

    fun snapshotJson(): String = JSONObject().also { o ->
        seen.forEach { (k, s) -> o.put(k, JSONArray(listOf(s.label, s.withName, s.ueg, s.endMs, s.mark, s.ended))) }
    }.toString()

    companion object {
        const val MARK_MS = 24 * 3_600_000L
        fun restore(json: String): AgreementWatcher = AgreementWatcher().also { w ->
            val o = JSONObject(json)
            o.keys().forEach { k ->
                val a = o.getJSONArray(k)
                w.seen[k] = Seen(a.getString(0), a.getString(1), a.getBoolean(2), a.getLong(3), a.getInt(4), a.getBoolean(5))
            }
        }
    }
}

/**
 * What makes up our income rate, live (the owner chose this over the ledger on 7 Dec 2026): `/industry` gives the sales rate
 * (before tax), the UEG tax on it and the upkeep rate, $M per game day. Whatever else `/me` incomeRate holds
 * (satellites, colonies, crew, overhead...) is shown as Other, so the lines always add up to the income rate.
 */
data class MoneyRatesView(val sales: Double, val salesTax: Double, val upkeep: Double, val atMs: Long) {
    /** (label, $M per game day; negative = money out), Other worked out from [incomeRate]; tiny lines are left out. */
    fun lines(incomeRate: Double?): List<Pair<String, Double>> = buildList {
        add("Sales" to sales)
        add("UEG tax on sales" to -salesTax)
        add("Upkeep" to -upkeep)
        if (incomeRate != null) add("Other" to incomeRate - (sales - salesTax - upkeep))
    }.filter { Math.abs(it.second) >= 0.5 }
}

object MoneyRates {
    const val STATE = "money_rates"

    fun json(industryBody: String, nowMs: Long): String? {
        val i = runCatching { JSONObject(industryBody).optJSONObject("industry") }.getOrNull() ?: return null
        fun n(k: String) = i.optDouble(k, Double.NaN).takeUnless { it.isNaN() }
        val sales = n("salesRate") ?: return null
        return JSONObject().put("sales", sales).put("tax", n("salesTaxRate") ?: 0.0).put("upkeep", n("upkeepRate") ?: 0.0).put("atMs", nowMs).toString()
    }

    fun parse(json: String?): MoneyRatesView? {
        val o = runCatching { JSONObject(json ?: return null) }.getOrNull() ?: return null
        return MoneyRatesView(o.optDouble("sales", 0.0), o.optDouble("tax", 0.0), o.optDouble("upkeep", 0.0), o.optLong("atMs"))
    }
}

/** Kept for later (the owner: revisit if `/ledger` is read for another reason): one ledger category: its average per game day over the last real day (24 game days), $M; negative = a cost. */
data class LedgerLine(val id: String, val perDay: Double) {
    val label: String get() = Ledger.label(id)
}

data class LedgerView(val lines: List<LedgerLine>, val days: Int, val atMs: Long) {
    val moneyIn: List<LedgerLine> get() = lines.filter { it.perDay > 0 }.sortedByDescending { it.perDay }
    val moneyOut: List<LedgerLine> get() = lines.filter { it.perDay < 0 }.sortedBy { it.perDay }
    val net: Double get() = lines.sumOf { it.perDay }
}

/**
 * `/ledger`: income and spending by category for every game day since we started (about 57 KB compressed, growing),
 * so it is read only every 2 hours. Home shows the average of the last 24 complete game days (one real day), which
 * evens out one-off costs such as construction.
 */
object Ledger {
    const val STATE = "money_ledger"
    const val SPAN_DAYS = 24
    const val EVERY_MS = 2 * 3_600_000L

    fun summarize(body: String, gameNow: Double, nowMs: Long, span: Int = SPAN_DAYS): String? {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val cats = o.optJSONArray("categories") ?: return null
        val days = o.optJSONArray("days") ?: return null
        val amounts = o.optJSONArray("amounts") ?: return null
        val done = (0 until minOf(days.length(), amounts.length())).filter { days.optDouble(it, Double.MAX_VALUE) + 1 <= gameNow + 1e-6 }.takeLast(span)
        if (done.isEmpty()) return null
        val out = JSONArray()
        for (j in 0 until cats.length()) {
            val id = cats.optString(j)
            if (id.isEmpty()) continue
            val avg = done.sumOf { amounts.optJSONArray(it)?.optDouble(j, 0.0)?.takeUnless { v -> v.isNaN() } ?: 0.0 } / done.size
            if (Math.abs(avg) >= 0.05) out.put(JSONObject().put("id", id).put("perDay", avg))
        }
        return JSONObject().put("atMs", nowMs).put("days", done.size).put("lines", out).toString()
    }

    fun parse(json: String?): LedgerView? {
        val o = runCatching { JSONObject(json ?: return null) }.getOrNull() ?: return null
        val a = o.optJSONArray("lines") ?: return null
        val lines = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { LedgerLine(it.optString("id"), it.optDouble("perDay", 0.0)) }
        return LedgerView(lines, o.optInt("days"), o.optLong("atMs"))
    }

    private val LABELS = mapOf(
        "ueg_tax" to "UEG tax", "taxes_paid" to "Other taxes", "tax_income" to "Tax income", "site_upkeep" to "Site upkeep",
        "facility_upkeep" to "Facility upkeep", "crew_salaries" to "Crew salaries", "upkeep_market" to "Market upkeep",
        "login_streak" to "Login streak", "fuel_sales" to "Fuel sales", "rail_tolls" to "Rail tolls", "debris_bills" to "Debris bills",
        "debris_cleanup" to "Debris cleanup", "pad_income" to "Launch pad rentals", "ueg" to "UEG",
    )

    fun label(id: String): String = LABELS[id] ?: id.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/**
 * d48: the game's "board day": 24 game days = 24 real hours, turning over at 10:02:50 UTC (PROVEN 7 and 8 Dec by the API chat; the standing allowance,
 * and probably the contract board, reset then). The game keeps no "today" score, so the app uses this boundary for its own "+N today" so every
 * "today" on Home turns over together. Fixed anchor: the game clock's start has not moved since 2 Nov; if it ever does, change [ANCHOR_MS].
 */
object BoardDay {
    /** 10:02:50 UTC as milliseconds into a day. */
    const val ANCHOR_MS = (10L * 3600 + 2 * 60 + 50) * 1000
    private const val DAY_MS = 24L * 3_600_000L

    /** A label that is the same for every moment of one board day. */
    fun key(nowMs: Long): String = "bd" + Math.floorDiv(nowMs - ANCHOR_MS, DAY_MS)
}

/** Our score and how much it moved since the board day began (the game shows it to us only). */
object ScoreDay {
    const val STATE = "score_day"

    /** The new state after seeing [score] at [nowMs]: the first score of each board day is the baseline. */
    @Suppress("UNUSED_PARAMETER")
    fun next(stateJson: String?, score: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val today = BoardDay.key(nowMs)
        val o = runCatching { JSONObject(stateJson ?: "") }.getOrNull()
        val base = if (o != null && o.optString("date") == today && o.has("base")) o.optLong("base") else score
        return JSONObject().put("date", today).put("base", base).toString()
    }

    /** The baseline for [nowMs]'s board day, or null when the state is from another day. */
    @Suppress("UNUSED_PARAMETER")
    fun base(stateJson: String?, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val o = runCatching { JSONObject(stateJson ?: return null) }.getOrNull() ?: return null
        val today = BoardDay.key(nowMs)
        return if (o.optString("date") == today && o.has("base")) o.optLong("base") else null
    }
}
