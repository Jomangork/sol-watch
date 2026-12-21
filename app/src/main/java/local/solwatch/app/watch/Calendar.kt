package local.solwatch.app.watch

import org.json.JSONObject

/**
 * One dated thing in the calendar. [day] is a game day (1 game day = 1 real hour); [atMs] the same moment in Unix ms.
 * [id] stays the same while the entry means the same thing, so a reminder can stay attached to it.
 * [kind] is "world" (the game changes), "ours" (ours to act on) or "threat".
 */
data class CalendarEntry(
    val id: String,
    val day: Double,
    val atMs: Long,
    val kind: String,
    val title: String,
    val sub: String,
    val major: Boolean,
    val about: String,
    val source: String,
)

/** A construction job from `/company` (`workBills`). */
data class WorkBill(val kind: String, val ref: String, val what: String, val where: String, val readyDay: Double)

/** The dates in a `/company` reply (field names as the old app read them; every one may be missing). */
data class CompanyDates(
    val relayBurnInDay: Double?,
    val modulePartsDay: Double?,
    /** Any `...RulesDay` number found a few levels deep: a new game rule shows up the day it appears. */
    val ruleDays: List<Pair<String, Double>>,
    val workBills: List<WorkBill>,
    /** Until this day the mechanical supplies walkthrough opens on its own (null = not set). */
    val suppliesDay: Double? = null,
    /** Until this day the UEG keeps the peace in Earth and Moon space; then fleets may fight there (null = not set). */
    val earthFightDay: Double? = null,
    val commsLimitDay: Double? = null,
) {
    companion object {
        private val RULE_DAY = Regex("(?:^|[a-z])[Rr]ules?(?:Start)?Day$")

        fun parse(body: String): CompanyDates {
            val o = JSONObject(body)
            val found = ArrayList<Pair<String, Double>>()
            walk(o, "", 0, found)
            val bills = ArrayList<WorkBill>()
            o.optJSONArray("workBills")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val b = arr.optJSONObject(i) ?: continue
                    val ready = num(b, "readyDay") ?: continue
                    // a JSON null is the text "null" in org.json's optString, so read each field through [text]
                    fun text(key: String) = if (b.isNull(key)) "" else b.optString(key, "")
                    bills += WorkBill(text("kind"), text("ref"), text("what").ifEmpty { text("kind").ifEmpty { "Construction" } }, text("where"), ready)
                }
            }
            return CompanyDates(num(o, "relayBurnInDay"), num(o, "modulePartsDay"), found, bills, num(o, "suppliesDay"), num(o, "earthFightDay"), num(o, "commsLimitDay"))
        }

        private fun walk(o: JSONObject, prefix: String, level: Int, out: MutableList<Pair<String, Double>>) {
            if (level > 3) return
            for (key in o.keys()) {
                val v = o.opt(key)
                val dotted = prefix + key
                if (v is Number && v !is Boolean && RULE_DAY.containsMatchIn(key)) {
                    out += dotted to v.toDouble()
                } else if (v is JSONObject) {
                    walk(v, "$dotted.", level + 1, out)
                }
            }
        }

        private fun num(o: JSONObject, key: String): Double? =
            if (o.has(key) && !o.isNull(key)) (o.opt(key) as? Number)?.toDouble() else null
    }
}

/**
 * Builds the calendar entries from data the app already reads. Pure logic. Past entries are included: [CalendarBook]
 * decides which ones to keep (a passed entry stays until the user dismisses it).
 */
object Calendar {
    /**
     * The landing and lift-off rules start on this game day. It is built into the game's own code, not the API
     * (about 6 Dec 2026); only a game update can move it. Source: the old app's notes (bridge chat 2026-11-17), NOT re-checked.
     */
    const val LANDING_RULES_DAY = 12590.0

    /**
     * Fighting opens in Earth and Moon space on this game day (Tue 8 Dec 2026, 20:00 Central). The UEG stood down at 20:00 Central on 1 Dec
     * and its banner counts 7 real days; the API's earthFightDay was still empty then. the owner read the banner (6d 23h left at 20:38); the hour is
     * his guess that it started on the hour, so NOT confirmed to the minute. The game's own date, once given, replaces this.
     */
    const val EARTH_FIGHT_FALLBACK_DAY = 12639.95

    private const val RELAY_START_DAYS = 15
    private const val RELAY_FULL_DAYS = 30

    fun build(
        clock: GameClock, nowMs: Long, company: CompanyDates?, research: ResearchJob?, names: TechNames,
        yard: List<YardItem> = emptyList(), unitNames: Map<String, String> = emptyMap(), placeNames: Map<String, String> = emptyMap(),
        powerRulesDay: Double? = null,
        repairs: List<RepairDue> = emptyList(),
        ballot: BallotState? = null,
        research2: ResearchJob? = null,
        own: List<OwnDate> = emptyList(),
        breakIns: BreakIns? = null,
        nextBreakInTry: Double? = null,
        /** d37: add the daily "new contracts and standing reset" entry (the next game-day boundary that is a multiple of 24). */
        standingReset: Boolean = false,
    ): List<CalendarEntry> {
        val out = ArrayList<CalendarEntry>()
        fun add(id: String, day: Double?, kind: String, title: String, sub: String = "", major: Boolean = false, about: String = "", source: String = "") {
            if (day == null || day.isNaN() || day.isInfinite()) return
            val at = clock.realMsFor(day)
            out += CalendarEntry(id, day, at, kind, title, sub, major, about, source)
        }

        if (standingReset) {
            add(
                "standing_reset", StandingPace.nextResetDay(clock, nowMs), "world", "New contracts and standing reset",
                "Every faction's daily standing allowance starts over", false,
                about = "Once a game day that is a multiple of 24 (every real day, at the same time), the contract board gets a new batch and each faction's daily standing allowance resets.",
                source = "Game rule (standingPaceToday)",
            )
        }

        add(
            "landing_rules", LANDING_RULES_DAY, "world", "Landing and lift-off rules",
            "Ships too weak for a world's gravity hold orbit instead", major = true,
            about = "A ship lands on a world, or lifts off from it, on its own drive only when its lift beats the world's gravity. " +
                "From this date that applies to every surface place, our own outposts included, and tugs and freighters too. " +
                "A fleet lands only if its weakest ship can; one that can't holds orbit. Earth and Venus's cloud cities don't count.",
            source = "The game's own rules (a fixed date, not in the API)",
        )

        add(
            "power_rules", powerRulesDay, "world", "Power shortfall rules start",
            "Places that cannot cover their power draw start to fall short", major = true,
            about = "From this date a place whose plants cannot cover what its people, mines, refineries, factories and station modules draw gets less than it needs, " +
                "and its production and life support can slow. Add plants or fuel before then.",
            source = "Industry check (power.rulesDay)",
        )

        // The game's own date (field earthFightDay) wins when it is given; until then the date worked out from the UEG's red banner is used.
        val fightFromGame = company?.earthFightDay
        add(
            "earth_fight", fightFromGame ?: EARTH_FIGHT_FALLBACK_DAY, "world", "Earth and Moon space: fighting is allowed",
            "Each attack there costs 25 UEG standing", true,
            about = "Until this date the UEG keeps the peace in Earth and Moon space. From then fleets may fight there, but each attack costs the attacker 25 UEG standing, " +
                "unless the target is a terrorist, an outlaw or raiders. Fighting back costs nothing.",
            source = if (fightFromGame != null) "Company check (field earthFightDay)" else "The UEG's red banner: 7 real days from the stand-down (the API gives no date)",
        )

        if (company != null) {
            val scale = clock.timeScale
            company.relayBurnInDay?.let {
                add("relay_rules_start", it + RELAY_START_DAYS * scale, "world", "Relay rules start phasing in", "In full 15 real days later", true, source = "Company check")
                add("relay_rules_full", it + RELAY_FULL_DAYS * scale, "world", "Relay rules in full", "", true, source = "Company check")
            }
            add(
                "supplies_walkthrough", company.suppliesDay, "world", "Mechanical supplies: the walkthrough ends",
                "Maintenance equipment and industrial consumables became mechanical supplies", true,
                about = "Until this date the mechanical supplies walkthrough opens on its own (maintenance equipment and industrial consumables became mechanical supplies). The game does not say what changes after it.",
                source = "Company check (field suppliesDay)",
            )
            add("module_parts", company.modulePartsDay, "world", "New ship module parts", "Modules over the Standard take new parts", true, source = "Company check")
            for ((key, day) in company.ruleDays) {
                add("rules:$key", day, "world", "New game rule: ${tidyField(key)}", "Rule change found in the game's data", true, source = "Company check (field $key)")
            }
            for (b in company.workBills) {
                // the same job can also be listed as a yard job ("Ship build done"): keep that one, not a second "Ready" at the same time and place
                if (yard.any { y -> Math.abs(y.readyDay - b.readyDay) < 0.01 && (placeNames[y.placeId] ?: "").let { n -> n.isNotEmpty() && b.where.contains(n, ignoreCase = true) } }) continue
                val what = b.what.replaceFirstChar { it.uppercase() }
                add("build:${b.kind}:${b.ref}:${"%.3f".format(java.util.Locale.ROOT, b.readyDay)}", b.readyDay, "ours", "Ready: $what", b.where, source = "Company check")
            }
        }

        if (ballot != null) {
            val about = "Earth's ballot: proposals are nominated, then voted on. Taking part earns standing with Earth's government."
            add("ballot_nominations", ballot.nextOpensDay, "world", "Earth's ballot: nominations open", "", about = about, source = "Factions check")
            add("ballot_voting_opens", ballot.votingDay, "world", "Earth's ballot: voting opens", "", about = about, source = "Factions check")
            add("ballot_voting_closes", ballot.closesDay, "world", "Earth's ballot: voting closes", if (ballot.canVote && !ballot.voted) "You have not voted yet" else "", about = about, source = "Factions check")
        }

        for (r in repairs) {
            add(
                "repair:${r.id}", r.deadlineDay, "ours", "Repair deadline: ${r.name}",
                "Damaged by ${HazardText.name(r.hazardId, null).lowercase()}; repair it or it is lost", source = "Hazards check",
            )
        }

        if (research != null) {
            val what1 = if (research.techId.startsWith("investigation")) "Failure investigation done" else "Research done: ${names.name(research.techId)}"
            add("research:${research.techId}", research.completeDay, "ours", what1, "Research", source = "Research check")
        }

        if (research2 != null) {
            // the second slot can also hold a failure investigation ("investigation:140"), which is not a technology
            val what = if (research2.techId.startsWith("investigation")) "Failure investigation done" else "Research done (second slot): ${names.name(research2.techId)}"
            add("research2:${research2.techId}", research2.completeDay, "ours", what, "Research", source = "Research check (research2)")
        }

        add(
            "comms_limit", company?.commsLimitDay, "world", "Comms satellite limit",
            "Satellites past a company's limit began losing their income", major = false,
            about = "From this day comms satellites beyond the company limit stopped earning, over 30 real days.",
            source = "Company check (field commsLimitDay)",
        )

        // break-in lockouts (`/research` breakIns): the day a station can be tried again
        breakIns?.lockouts?.forEach { l ->
            add("breakin:${l.stationId}", l.untilDay, "ours", "${BreakInNames.station(l.stationId)} break-in lockout ends", "Research", source = "Research check (breakIns)")
        }

        // the next break-in try comes back one game day after the last one was used (seen 3 Dec); id starts with "breakin:" so it files under Research
        nextBreakInTry?.let { add("breakin:try", it, "ours", "Break-in try available again", "Research", source = "Research check (breakIns)") }

        for (o in own) {
            add("own:${o.id}", o.day, "ours", o.label, "Your own date", source = "Typed by you (game date ${GameDate.format(o.day)})")
        }

        for (y in yard) {
            // d55: a build waiting for parts has no real ready day (the game's placeholder is far in the future): no "done" entry
            if (y.waiting || y.readyDay.isNaN() || y.readyDay > 1_000_000.0) continue
            add(
                "ship${y.kind}:${y.id}", y.readyDay, "ours", "${YardText.noun(y.kind)} done: ${YardText.what(y, unitNames)}",
                "at ${YardText.where(y, placeNames)}", source = "Fleets check",
            )
        }

        return out.sortedBy { it.atMs }
    }

    /** 'berthRulesDay' -> 'Berth', 'landing.rulesDay' -> 'Landing'. */
    fun tidyField(key: String): String {
        val parts = key.split(".")
        var name = parts.last().replace(Regex("[Rr]ules?(?:Start)?Day$"), "")
        if (name.isEmpty()) name = if (parts.size > 1) parts[parts.size - 2] else "rules"
        val words = name.replace(Regex("(?<!^)(?=[A-Z])"), " ").replace('_', ' ').trim()
        return if (words.isEmpty()) "Rules" else words.substring(0, 1).uppercase() + words.substring(1).lowercase()
    }
}
