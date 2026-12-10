package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * the owner's own alerts ("My alerts"), from the old app's list, version 1: the six kinds that need no new download.
 * One rule = one line to cross. Pure logic.
 */
data class MyRule(
    val id: String,
    val kind: String,
    val on: Boolean = true,
    /** The line: $ millions for the money kinds and income, hours for stock and supplies, minutes for research. */
    val value: Double,
    val place: String = "",
    val good: String = "",
    val level: NotifyLevel = NotifyLevel.GENTLE,
) {
    companion object {
        const val MONEY_BELOW = "money_below"
        const val MONEY_ABOVE = "money_above"
        const val INCOME_BELOW = "income_below"
        const val STOCK_HOURS = "stock_hours"
        const val SUPPLIES_HOURS = "supplies_hours"
        const val RESEARCH_MINUTES = "research_minutes"
        val KINDS = listOf(MONEY_BELOW, MONEY_ABOVE, INCOME_BELOW, STOCK_HOURS, SUPPLIES_HOURS, RESEARCH_MINUTES)

        fun kindLabel(kind: String) = when (kind) {
            MONEY_BELOW -> "Money below"
            MONEY_ABOVE -> "Money above"
            INCOME_BELOW -> "Income below"
            STOCK_HOURS -> "Stock running low"
            SUPPLIES_HOURS -> "Organic supplies"
            RESEARCH_MINUTES -> "Research"
            else -> kind
        }

        /** The label of the number field for a kind. */
        fun valueLabel(kind: String) = when (kind) {
            MONEY_BELOW -> "Money falls below ($ millions)"
            MONEY_ABOVE -> "Money rises above ($ millions)"
            INCOME_BELOW -> "Income falls below ($ millions a day; 0 = turns negative)"
            STOCK_HOURS -> "Runs out within (hours)"
            SUPPLIES_HOURS -> "Supplies run out within (hours)"
            RESEARCH_MINUTES -> "Current research finishes within (minutes)"
            else -> "Value"
        }

        fun levelKind(level: NotifyLevel) = when (level) {
            NotifyLevel.LOUD -> "my_alert_loud"
            NotifyLevel.SILENT -> "my_alert_silent"
            else -> "my_alert_gentle"
        }

        fun listToJson(rules: List<MyRule>): JSONArray = JSONArray().also { a ->
            rules.forEach { r ->
                a.put(
                    JSONObject().put("id", r.id).put("kind", r.kind).put("on", r.on).put("value", r.value)
                        .put("place", r.place).put("good", r.good).put("level", r.level.name),
                )
            }
        }

        /** Bad entries are skipped; a damaged list gives an empty one. */
        fun listFromJson(a: JSONArray?): List<MyRule> {
            if (a == null) return emptyList()
            val out = ArrayList<MyRule>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val kind = o.optString("kind")
                val id = o.optString("id")
                if (kind !in KINDS || id.isEmpty() || !o.has("value")) continue
                val v = o.optDouble("value", Double.NaN)
                if (v.isNaN()) continue
                val level = runCatching { NotifyLevel.valueOf(o.optString("level", "GENTLE")) }.getOrDefault(NotifyLevel.GENTLE)
                    .let { if (it == NotifyLevel.NONE) NotifyLevel.GENTLE else it }
                out += MyRule(id, kind, o.optBoolean("on", true), v, o.optString("place"), o.optString("good"), level)
            }
            return out
        }
    }
}

/** What the rules compare against, built from reads the app makes anyway. A null or missing figure means "unknown now". */
data class MyValues(
    val money: Double? = null,
    val income: Double? = null,
    /** "place|good" to real hours until it runs out; only stocks that are falling. */
    val stockHours: Map<String, Double> = emptyMap(),
    /** Place to real hours until its organic supplies run out (places with crew). */
    val supplyHours: Map<String, Double> = emptyMap(),
    val researchMinutes: Double? = null,
    val researchName: String? = null,
)

data class MyNames(val places: Map<String, String> = emptyMap(), val goods: Map<String, String> = emptyMap())

class MyAlertsEngine {
    /** rule id -> whether the value was past the line at the last look. */
    private val past = LinkedHashMap<String, Boolean>()

    fun valueOf(r: MyRule, v: MyValues): Double? = when (r.kind) {
        MyRule.MONEY_BELOW, MyRule.MONEY_ABOVE -> v.money
        MyRule.INCOME_BELOW -> v.income
        MyRule.STOCK_HOURS -> v.stockHours["${r.place}|${r.good}"]
        MyRule.SUPPLIES_HOURS -> v.supplyHours[r.place]
        MyRule.RESEARCH_MINUTES -> v.researchMinutes
        else -> null
    }

    fun isPast(r: MyRule, x: Double): Boolean = when (r.kind) {
        MyRule.MONEY_ABOVE -> x > r.value
        MyRule.MONEY_BELOW, MyRule.INCOME_BELOW -> x < r.value
        else -> x <= r.value // within N hours or minutes
    }

    /**
     * One look at all rules. A rule crossing its line fires once; it fires again only after the value has gone back past the
     * line. A new rule (or one just switched on) only records where it stands: if it is already past, it stays quiet until
     * it crosses again. A figure that is unknown now changes nothing.
     */
    fun update(rules: List<MyRule>, v: MyValues, names: MyNames, gameDay: Double, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val live = rules.filter { it.on }.map { it.id }.toSet()
        past.keys.retainAll(live)
        for (r in rules) {
            if (!r.on) continue
            val x = valueOf(r, v)
            if (x == null) {
                // a stock that is no longer falling is no longer "past" a running-out line
                if (r.kind == MyRule.STOCK_HOURS && past[r.id] == true && v.stockHours.isNotEmpty()) past[r.id] = false
                continue
            }
            val now = isPast(r, x)
            val before = past[r.id]
            past[r.id] = now
            if (before == false && now) out += alert(r, x, v, names, gameDay, nowMs)
        }
        return out
    }

    /** The live line for the list: "Now $92.8B, $987M/day" and whether it is past the line. Null when nothing is known. */
    fun status(r: MyRule, v: MyValues, names: MyNames): String {
        val x = valueOf(r, v)
        val now = when (r.kind) {
            MyRule.MONEY_BELOW, MyRule.MONEY_ABOVE -> v.money?.let { "Now ${GlanceText.moneyPrecise(it)}" }
            MyRule.INCOME_BELOW -> v.income?.let { "Now ${GlanceText.income(it)}" }
            MyRule.STOCK_HOURS -> x?.let { "Runs out in ${hours(it)}" } ?: "Not running down now"
            MyRule.SUPPLIES_HOURS -> x?.let { "Supplies last ${hours(it)}" } ?: "No figure now"
            MyRule.RESEARCH_MINUTES -> x?.let { "${v.researchName ?: "Research"}: ${minutes(it)} left" } ?: "No research running"
            else -> null
        } ?: return "Waiting for the first read"
        return if (x != null && isPast(r, x)) "$now (past its line)" else now
    }

    /** One line saying what the rule is, for the list. */
    fun describe(r: MyRule, names: MyNames): String {
        val place = names.places[r.place] ?: r.place
        val good = names.goods[r.good] ?: r.good
        return when (r.kind) {
            MyRule.MONEY_BELOW -> "Money below ${GlanceText.moneyPrecise(r.value)}"
            MyRule.MONEY_ABOVE -> "Money above ${GlanceText.moneyPrecise(r.value)}"
            MyRule.INCOME_BELOW -> if (r.value == 0.0) "Income turns negative" else "Income below ${GlanceText.moneyPrecise(r.value)}/day"
            MyRule.STOCK_HOURS -> "$good at $place runs out within ${num(r.value)} h"
            MyRule.SUPPLIES_HOURS -> "Organic supplies at $place run out within ${num(r.value)} h"
            MyRule.RESEARCH_MINUTES -> "Current research finishes within ${num(r.value)} min"
            else -> r.kind
        }
    }

    private fun alert(r: MyRule, x: Double, v: MyValues, names: MyNames, gameDay: Double, nowMs: Long): Alert {
        val place = names.places[r.place] ?: r.place
        val good = names.goods[r.good] ?: r.good
        val title: String
        val text: String
        when (r.kind) {
            MyRule.MONEY_BELOW -> { title = "Money below ${GlanceText.moneyPrecise(r.value)}"; text = "Money is ${exact(x, r.value)}, under your line of ${GlanceText.moneyPrecise(r.value)}." }
            MyRule.MONEY_ABOVE -> { title = "Money above ${GlanceText.moneyPrecise(r.value)}"; text = "Money is ${exact(x, r.value)}, over your line of ${GlanceText.moneyPrecise(r.value)}." }
            MyRule.INCOME_BELOW -> {
                title = if (r.value == 0.0) "Income turned negative" else "Income below ${GlanceText.moneyPrecise(r.value)}/day"
                text = "Income is ${GlanceText.income(x)}, under your line of ${if (r.value == 0.0) "zero" else GlanceText.moneyPrecise(r.value) + "/day"}."
            }
            MyRule.STOCK_HOURS -> { title = "$good running low at $place"; text = "$good at $place runs out in ${hours(x)} at the current use (your line: within ${num(r.value)} h)." }
            MyRule.SUPPLIES_HOURS -> { title = "Organic supplies low at $place"; text = "Organic supplies at $place run out in ${hours(x)} (your line: within ${num(r.value)} h)." }
            else -> { title = "Research finishing soon"; text = "${v.researchName ?: "The current research"} finishes in ${minutes(x)} (your line: within ${num(r.value)} min)." }
        }
        return Alert(
            MyRule.levelKind(r.level), if (r.level == NotifyLevel.LOUD) Priority.URGENT else Priority.NORMAL, title, text,
            gameDay, nowMs, "myalert:${r.id}:${nowMs / 1000}", "my alerts", "My alerts",
        )
    }

    fun snapshotJson(): String = JSONObject().also { o -> past.forEach { (k, v) -> o.put(k, v) } }.toString()

    /** The money figure; with more digits when it would otherwise read the same as the line ("$93.72B" over "$93.72B"). */
    private fun exact(x: Double, line: Double): String {
        val plain = GlanceText.moneyPrecise(x)
        if (plain != GlanceText.moneyPrecise(line)) return plain
        return if (abs(x) >= 1000) "$" + "%.3f".format(java.util.Locale.ROOT, x / 1000) + "B" else "$" + "%.1f".format(java.util.Locale.ROOT, x) + "M"
    }

    private fun hours(h: Double): String = when {
        h < 1.0 -> "under an hour"
        h < 48.0 -> "about ${maxOf(1L, h.roundToLong())} ${if (h.roundToLong() == 1L) "hour" else "hours"}"
        else -> "about ${(h / 24).roundToLong()} days"
    }

    private fun minutes(m: Double): String = when {
        m < 1.0 -> "under a minute"
        m < 120.0 -> "about ${m.roundToLong()} min"
        else -> hours(m / 60.0)
    }

    private fun num(d: Double): String = if (abs(d - d.roundToLong()) < 1e-9) d.roundToLong().toString() else "%.1f".format(java.util.Locale.ROOT, d)

    companion object {
        fun restore(json: String): MyAlertsEngine = MyAlertsEngine().also { e ->
            runCatching {
                val o = JSONObject(json)
                for (k in o.keys()) e.past[k] = o.getBoolean(k)
            }.onFailure { e.past.clear() }
        }
    }
}

/** What the pickers on the My alerts page offer, from what the app has read. */
data class MyChoices(
    val places: Map<String, String> = emptyMap(),
    val goods: Map<String, String> = emptyMap(),
    /** good id -> places where we hold it. */
    val stockPlaces: Map<String, List<String>> = emptyMap(),
    /** Our crewed places with a supplies figure. */
    val crewPlaces: List<String> = emptyList(),
)

/** Turns reads the app makes anyway into the figures the rules compare against. */
object MyValuesParse {
    /** Real hours until organic supplies run out, per place with crew, from `/company` `sustainment[]`. */
    fun supplies(body: String, clock: GameClock?): Map<String, Double> {
        if (clock == null) return emptyMap()
        val arr = JSONObject(body).optJSONArray("sustainment") ?: return emptyMap()
        val out = LinkedHashMap<String, Double>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val place = p.optString("placeId", "")
            val s = p.optJSONObject("supplies")
            if (place.isEmpty() || p.optDouble("crew", 0.0) <= 0.0 || s == null || s.isNull("netDaysLeft")) continue
            val days = (s.opt("netDaysLeft") as? Number)?.toDouble() ?: continue
            out[place] = days / clock.timeScale * 24.0
        }
        return out
    }

    /** "place|good" to real hours until it runs out, for stocks that are falling. An empty falling stock is 0 hours. */
    fun stockHours(lines: List<StockLine>, clock: GameClock?): Map<String, Double> {
        if (clock == null) return emptyMap()
        val out = LinkedHashMap<String, Double>()
        for (l in lines) {
            if (l.rate >= 0.0) continue
            out["${l.placeId}|${l.goodId}"] = if (l.qty <= 0.0) 0.0 else l.qty / -l.rate / clock.timeScale * 24.0
        }
        return out
    }
}
