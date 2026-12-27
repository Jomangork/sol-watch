package local.solwatch.app.watch

import org.json.JSONObject

/**
 * How an alert reaches the user, loudest first (so `compareTo` puts Loud before Gentle before Silent before None):
 *  - Loud: loud sound, vibration, pop-up;
 *  - Gentle: a soft sound, no vibration, no pop-up;
 *  - Silent: a text notification with no sound;
 *  - None: no notification at all (the alert is still kept in the history).
 */
enum class NotifyLevel(val label: String) { LOUD("Loud"), GENTLE("Gentle"), SILENT("Silent"), NONE("None") }

/**
 * The level for each alert. The most specific choice wins: the kind's own choice, then its category's choice, then the
 * built-in default ([AlertKinds.defaultLevel]). An alert whose kind is not in the table follows its priority.
 */
data class NotifyPolicy(
    val overrides: Map<String, NotifyLevel> = emptyMap(),
    val categories: Map<String, NotifyLevel> = emptyMap(),
) {
    fun levelFor(alert: Alert): NotifyLevel = levelOfKind(alert.kind) ?: defaultFor(alert.priority)

    /** For kinds that are not alerts themselves, such as the catch-up summary. */
    fun levelForKind(kind: String): NotifyLevel = levelOfKind(kind) ?: NotifyLevel.GENTLE

    private fun levelOfKind(kind: String): NotifyLevel? {
        overrides[kind]?.let { return it }
        val info = AlertKinds.info(kind) ?: return null
        return categories[info.category] ?: AlertKinds.defaultLevel(kind)
    }

    /** True when the kind has its own choice (otherwise it follows its category or its built-in level). */
    fun isOwnChoice(kind: String): Boolean = kind in overrides

    fun categoryLevel(category: String): NotifyLevel = categories[category] ?: AlertKinds.categoryDefault(category)

    fun with(kind: String, level: NotifyLevel?): NotifyPolicy =
        copy(overrides = if (level == null) overrides - kind else overrides + (kind to level))

    fun withCategory(category: String, level: NotifyLevel?): NotifyPolicy =
        copy(categories = if (level == null) categories - category else categories + (category to level))

    fun toJson(): String = JSONObject().put("v", VERSION)
        .put("kinds", JSONObject().also { o -> overrides.forEach { (k, v) -> o.put(k, v.name) } })
        .put("categories", JSONObject().also { o -> categories.forEach { (k, v) -> o.put(k, v.name) } })
        .toString()

    companion object {
        const val VERSION = 2

        fun defaultFor(p: Priority): NotifyLevel = when (p) {
            Priority.URGENT -> NotifyLevel.LOUD
            Priority.NORMAL -> NotifyLevel.GENTLE
            Priority.LOW -> NotifyLevel.NONE
        }

        private fun readMap(o: JSONObject?, migrate: Boolean): Map<String, NotifyLevel> {
            o ?: return emptyMap()
            return o.keys().asSequence().mapNotNull { k ->
                val lv = runCatching { NotifyLevel.valueOf(o.getString(k)) }.getOrNull() ?: return@mapNotNull null
                // Version 1 had Loud, Gentle (no sound) and Silent (no notification): the two quiet ones moved down a step.
                val moved = if (!migrate) lv else when (lv) {
                    NotifyLevel.GENTLE -> NotifyLevel.SILENT
                    NotifyLevel.SILENT -> NotifyLevel.NONE
                    else -> lv
                }
                k to moved
            }.toMap()
        }

        /** A damaged or empty saved policy falls back to the defaults. A saved version-1 policy (no "v") is migrated once. */
        fun fromJson(json: String?): NotifyPolicy = runCatching {
            val o = JSONObject(json ?: return NotifyPolicy())
            if (o.has("v")) NotifyPolicy(readMap(o.optJSONObject("kinds"), false), readMap(o.optJSONObject("categories"), false))
            else NotifyPolicy(readMap(o, true))
        }.getOrDefault(NotifyPolicy())
    }
}

/** One notification, ready to show. [lines] holds one line per alert when several are bundled. */
data class PlannedNotification(
    val id: Int,
    val level: NotifyLevel,
    val title: String,
    val text: String,
    val lines: List<String>,
    val whenMs: Long,
    val catchUp: Boolean,
    /** True when every alert in it is a chat message: audible chat uses the chat tone, whatever Loud or Gentle tone is picked. */
    val chat: Boolean = false,
    /** d36: the [Alert.key]s inside it, so a tap can open their full text (empty for tests and notifications brought back after an update). */
    val keys: List<String> = emptyList(),
)

/**
 * The time shown on a notification. Android dropped one stamped 1970 (found on the emulator), so a missing or absurd time
 * (zero, years old, or in the future) is replaced by something sane: never older than a week, never later than an hour ahead.
 */
object NotificationTime {
    const val MAX_AGE_MS = 7 * 24 * 3_600_000L
    const val MAX_AHEAD_MS = 3_600_000L

    fun clamp(whenMs: Long, nowMs: Long): Long = whenMs.coerceIn(nowMs - MAX_AGE_MS, nowMs + MAX_AHEAD_MS)
}

fun interface NotificationSink {
    /** Returns false when it could not be shown (for example the user switched notifications off). */
    fun show(n: PlannedNotification): Boolean
}

/**
 * Turns the alerts from one runner step into at most ONE notification:
 *  - None alerts are dropped (they stay in the history);
 *  - one alert = its own notification; several = one bundle at the loudest member's level;
 *  - after a long gap (the app was off) with several alerts: one "While you were away" summary, which has its own
 *    level (kind `catch_up`, Silent by default) so it can be turned None.
 * Repeats cannot happen here: every alert already fires once by its key.
 */
class Notifier(
    var policy: NotifyPolicy,
    private val sink: NotificationSink,
    private val catchUpGapMs: Long = 600_000,
    private val catchUpMinAlerts: Int = 2,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val zone: java.util.TimeZone = java.util.TimeZone.getDefault(),
) {
    /** The no-sound window; the service sets it each turn. */
    @Volatile var quiet: QuietHours = QuietHours()

    /** Until this time (Unix ms) Loud and Gentle notifications arrive as Silent, set by the widget's Mute button. 0 = not muted. */
    @Volatile var muteUntilMs: Long = 0L

    fun deliver(step: Runner.Step): PlannedNotification? = deliver(step.alerts, step.gapMs)

    fun deliver(alerts: List<Alert>, gapMs: Long): PlannedNotification? =
        plan(alerts, gapMs)?.also { sink.show(it) }

    fun plan(alerts: List<Alert>, gapMs: Long): PlannedNotification? {
        if (alerts.isEmpty()) return null
        val latest = alerts.maxOf { it.realMs }

        if (gapMs >= catchUpGapMs && alerts.size >= catchUpMinAlerts) {
            val level = adjusted(policy.levelForKind(CATCH_UP))
            if (level == NotifyLevel.NONE) return null
            return PlannedNotification(
                idFor(alerts), level, "While you were away", "${alerts.size} things happened",
                alerts.map { line(it) }, latest, catchUp = true, keys = alerts.map { it.key },
            )
        }

        val shown = alerts.map { it to adjusted(policy.levelFor(it), it.critical) }.filter { it.second != NotifyLevel.NONE }
        if (shown.isEmpty()) return null
        val level = shown.minOf { it.second } // loudest wins (enum order)
        val allChat = shown.all { it.first.kind.startsWith("chat_") }
        if (shown.size == 1) {
            val a = shown[0].first
            return PlannedNotification(idFor(listOf(a)), level, a.title, a.text, listOf(a.text), a.realMs, catchUp = false, chat = allChat, keys = listOf(a.key))
        }
        return PlannedNotification(
            idFor(shown.map { it.first }), level, "${shown.size} SOL alerts", shown[0].first.title,
            shown.map { line(it.first) }, shown.maxOf { it.first.realMs }, catchUp = false, chat = allChat, keys = shown.map { it.first.key },
        )
    }

    private fun adjusted(level: NotifyLevel, critical: Boolean = false): NotifyLevel {
        val l = quiet.apply(level, nowMs(), zone, critical)
        return if (nowMs() < muteUntilMs && (l == NotifyLevel.LOUD || l == NotifyLevel.GENTLE)) NotifyLevel.SILENT else l
    }

    private fun line(a: Alert) = "${a.title}: ${a.text}"

    private fun idFor(alerts: List<Alert>): Int = alerts.joinToString("|") { it.key }.hashCode()

    companion object {
        const val CATCH_UP = "catch_up"
    }
}

/**
 * Every kind of notification the app can send, in the words the Alerts screen shows. The default level follows the
 * alert's priority (provisional, chosen with the owner later); the user can change any of them.
 */
object AlertKinds {
    /** [fixed] is the built-in level of kinds that do not just follow their category (urgent = Loud, low priority = None). */
    data class Info(val id: String, val label: String, val about: String, val category: String, val fixed: NotifyLevel?)

    val categories = listOf("Research", "Calendar", "Combat", "Craft", "Company", "Industry", "Power", "Hazards", "Contracts", "Politics", "My alerts", "Chat", "Allies", "Server")

    /** The built-in level of a whole category (Gentle is the owner's pick; chat and allies start quiet). */
    fun categoryDefault(category: String): NotifyLevel = if (category == "Chat" || category == "Allies") NotifyLevel.SILENT else NotifyLevel.GENTLE

    fun info(id: String): Info? = all.firstOrNull { it.id == id }

    val all: List<Info> = listOf(
        Info("research_finished", "Research finished", "A research project is done. If the next one started right then, the same alert says so.", "Research", null),
        Info("research_idle", "Research lab idle", "Nothing is researching and nothing started.", "Research", null),
        Info("research_ending_soon", "Research ending soon", "About 15 minutes before the current project completes.", "Research", null),
        Info("research_stopped", "Research stopped", "A project stopped without finishing and nothing replaced it (sent after a short wait, in case the next one starts).", "Research", null),
        Info("research_switched", "Research switched", "You replaced the running project with another: one alert says which stopped and which started.", "Research", null),
        Info("research_started", "Research started", "A new project began on its own (when one finished right before, it is part of the finished alert instead).", "Research", NotifyLevel.NONE),
        Info("calendar_reminder", "Calendar reminder", "A reminder you set yourself on a dated thing (Alerts, open an entry, Remind me).", "Calendar", null),
        Info("own_date", "My own date", "A date you typed in under Alerts (My own dates) has come.", "Calendar", null),
        Info("comms_limit", "Comms satellite limit", "You fly 36 or more of the 40 comms satellites a company may have; the ones past 40 lose their income.", "Craft", null),
        Info("expertise_level", "Expertise level earned", "Your work in an expertise track passed the line for a new level (pick it in HQ > Expertise).", "Company", null),
        Info("breakin_lockout_end", "Break-in lockout over", "A lockout after a failed break-in (Curie, Cameron) has ended and you can try again.", "Research", null),
        Info("ueg_tier", "UEG tier changed", "Your UEG tier (trusted, partner, ally, guardian) rose or fell.", "Politics", null),
        Info("crew_walkoff", "Organic supplies out", "A place with crew has run out of supplies; frontier crews without supplies start to leave (settlers go back to Earth). Also sent for each drop in a short place's crew count, including a drop just after supplies return.", "Company", NotifyLevel.LOUD),
        Info("research2_done", "Second research slot", "The project in the second research slot ended, or the slot is idle.", "Research", null),
        Info("facility_seized", "Alliance facility seized", "Another company seized a shipyard, navy base, depot or works of YOUR alliance, with the time left to decide what happens next. Other alliances' facilities stay silent.", "Politics", NotifyLevel.LOUD),
        Info("crew_organics", "Crew without organics", "Crew are on their way to a place that has no organic supplies and none on the way.", "Craft", null),
        Info("supplies_incoming", "Supplies falling, delivery coming", "Organic supplies at a place with crew run out within 72 hours but a big enough delivery lands in time (quiet).", "Company", NotifyLevel.SILENT),
        Info("supplies_gap", "Organic supplies running out (12 h and less)", "Organic supplies at a place with crew run out within 12 hours and nothing is on the way, it lands too late, or it is too small.", "Company", NotifyLevel.LOUD),
        Info("supplies_gap_early", "Organic supplies running out (72, 48 and 24 h)", "Organic supplies at a place with crew run out in 3, 2 or 1 days and nothing is on the way, it lands too late, or it is too small.", "Company", null),
        Info("codex_find", "New codex find", "A site of ours with a codex find that is not recovered yet: says whether it is waiting or when the recovery ends. Checked every half hour; the first look stays silent.", "Craft", null),
        Info("codex_waiting", "Codex find still waiting", "A find has waited 6 hours and nobody is recovering it (one reminder, then an amber line on Home).", "Craft", NotifyLevel.GENTLE),
        Info("codex_tip", "Faction points at a codex site", "A faction offers a codex recovery at a site we have not found. It cannot be completed as a contract; it is only a tip about where a site is. Quiet by default.", "Contracts", NotifyLevel.SILENT),
        Info("ship_organics", "Ships low on organics", "Ships (yours or the alliance Navy) with crew aboard are running out of organic supplies: 72 and 48 hours (amber), 24 and 6 hours and out (red). Skips ships with no crew.", "Craft", null),
        Info("supplies_critical", "Organic supplies: 15 minutes left", "Critical: organic supplies at a place with crew run out in about 15 minutes and nothing lands in time. Can break through quiet hours (Settings).", "Company", NotifyLevel.LOUD),
        Info("supplies_restored", "Organic supplies back", "A place that ran out of organic supplies has supplies again; says how many crew were lost and how many remain.", "Company", null),
        Info("breakin_used", "Break-in try used", "You used a break-in try; says when the next one comes back (a try returns one game day after it is used). Quiet by default.", "Research", NotifyLevel.SILENT),
        Info("breakin_tries", "Break-in tries back", "A break-in try is available again after you used one. Gentle by default.", "Research", NotifyLevel.GENTLE),
        Info("calendar_countdown", "Calendar countdown", "72, 24, 12, 6 and 1 hours before big dated changes, such as the landing rules.", "Calendar", null),
        Info("incoming_fleet", "Incoming fleet", "A warship fleet that is not on our side is heading for one of our places: unmarked, marked Rival by our alliance, or running dark (transponder off). Earth and Moon space only once fighting is open there, and never the UEG Navy unless we are branded terrorists or marked hostile. Sent even for what is already under way when the app starts.", "Combat", NotifyLevel.LOUD),
        Info("seed_lost", "Seed ship in trouble", "Urgent: our seed ship's flight vanished from the fleet list early, or the seed ship or its escorts dropped in number during the climb-out (hit or intercepted). The signal is a guess: nobody has seen it happen yet.", "Craft", NotifyLevel.LOUD),
        Info("seed_climb_end", "Seed ship: climb-out over", "The 16-day climb-out of our seed ship has ended (the stretch where rivals can catch it). Off by default.", "Craft", NotifyLevel.NONE),
        Info("seed_out_of_reach", "Seed ship: out of reach", "About 177 game days after departure the game says the seed ship is out of reach. Off by default.", "Craft", NotifyLevel.NONE),
        Info("standing_paused", "Standing launch paused", "A standing launch skipped 3 launches in a row (its last launch was still waiting, from weather or a busy pad) and paused. It never restarts by itself: press Start again in the game.", "Craft", NotifyLevel.LOUD),
        Info("standing_skips", "Standing launch skipped twice", "A standing launch has skipped 2 launches in a row; a third skip pauses it. A warning only.", "Craft", null),
        Info("guard_chase", "Guard duty chase", "A fleet on Guard station or Guard orbit duty left its post on its own to intercept a fleet (it names the fleet, where it is heading and when it lands). This is how a fight can start without an order.", "Combat", null),
        Info("guard_post", "Guard duty chase over", "A fleet that was chasing on guard duty is no longer chasing (back at its post or stopped).", "Combat", NotifyLevel.SILENT),
        Info("guard_note", "Guard duty note", "The game's own note about a guard duty, for example why a chase could not start.", "Combat", NotifyLevel.SILENT),
        Info("halcyon_theft", "Halcyon break-in", "Pirates broke into the Halcyon Arms Exchange and stole ships; its prices rise 10% for a while. One alert per theft.", "Politics", null),
        Info("battle_ally", "Allied battle", "A battle in which a member of your alliance (or its navy) fought, and you did not. Names who fought and what each side lost. Quiet by default.", "Allies", null),
        Info("wreck_ally", "Allied ships wrecked", "Ships of your alliance (or its navy) were wrecked: one alert per battle, with the ship types.", "Allies", null),
        Info("combat_ally", "Allied combat", "A fight under way or a siege that involves your alliance but not you.", "Allies", null),
        Info("ally_fleet", "Allied fleet heading for us", "A warship fleet of your alliance (or its navy) is heading for one of our places. Quiet by default: no sound.", "Allies", null),
        Info("friendly_fleet", "Friendly fleet heading for us", "A warship fleet of a company our alliance marks Friendly or Ally is heading for one of our places. Quiet by default: no sound.", "Allies", null),
        Info("battle_ours", "Battle involving us", "A battle where we or an ally fought.", "Combat", NotifyLevel.LOUD),
        Info("combat_ours", "Siege or fight involving us", "A new siege, fight or wreck that names us or an ally.", "Combat", NotifyLevel.LOUD),
        Info("our_combat", "Our fleet in combat", "One of our own fleets is in a battle, duel or siege.", "Combat", NotifyLevel.LOUD),
        Info("our_combat_over", "Our combat is over", "A battle, duel or siege of ours ended.", "Combat", null),
        Info("chat_global", "Global chat", "A new message in global chat (your own are never sent).", "Chat", null),
        Info("chat_alliance", "Alliance chat", "A new message in alliance chat (your own are never sent).", "Chat", null),
        Info("craft_arrived", "Craft arrived", "One of our craft reached its destination and is operating.", "Craft", null),
        Info("craft_completed", "Craft mission complete", "A craft finished its mission (not one you decommissioned).", "Craft", null),
        Info("craft_failed", "Craft failed", "A craft failed.", "Craft", NotifyLevel.LOUD),
        Info("craft_lost", "Craft lost", "A craft was lost, with its crew and value.", "Craft", NotifyLevel.LOUD),
        Info("craft_safe_mode", "Craft in safe mode", "Craft entered safe mode (one line per hazard when a hazard did it).", "Craft", null),
        Info("craft_status", "Craft status changed", "A craft changed to some other status.", "Craft", null),
        Info("fleet_left", "Our fleet left", "One of our fleets left for another place, with when it lands. History only by default.", "Craft", NotifyLevel.SILENT),
        Info("fleet_rerouted", "Our fleet diverted", "A fleet in flight now heads for a new place or lands at a new time.", "Craft", null),
        Info("fleet_soon", "Our fleet lands soon", "About 15 minutes before one of our fleets lands.", "Craft", null),
        Info("fleet_landed", "Our fleet landed", "One of our fleets landed.", "Craft", null),
        Info("elevator_booked", "Elevator cargo booked", "A space elevator booking of yours, with when it arrives. History only by default.", "Craft", NotifyLevel.SILENT),
        Info("elevator_soon", "Elevator cargo arrives soon", "About 30 minutes before elevator cargo of yours arrives.", "Craft", null),
        Info("elevator_arrived", "Elevator cargo arrived", "Elevator cargo of yours arrived.", "Craft", null),
        Info("craft_launched", "Craft launched", "One of our craft left for its destination.", "Craft", NotifyLevel.NONE),
        Info("craft_on_pad", "Craft on the pad", "A queued craft reached the pad.", "Craft", NotifyLevel.NONE),
        Info("escape_capsule", "Escape capsules or captives", "Escape capsules or captive crews are listed in the craft data.", "Craft", NotifyLevel.LOUD),
        Info("escape_capsule_gone", "Capsules no longer listed", "Capsules picked up, handed over or lost.", "Craft", null),
        Info("refit_finished", "Refit finished", "A ship refit at our yards is done.", "Company", null),
        Info("build_finished", "Ship build finished", "A new ship at our yards is ready.", "Company", null),
        Info("refit_cancelled", "Refit left the queue", "A refit left the yard list before its ready time.", "Company", null),
        Info("build_cancelled", "Ship build left the queue", "A ship build left the yard list before its ready time.", "Company", null),
        Info("refit_started", "Refit started", "A refit began, with its ready time.", "Company", NotifyLevel.NONE),
        Info("build_started", "Ship build started", "A ship build began, with its ready time.", "Company", NotifyLevel.NONE),
        Info("yard_crew_short", "Ship build short of crew", "The ships being built at a place would be short of even their skeleton crews there.", "Company", null),
        Info("yard_parts_wait", "Ship build waiting for parts", "A ship build is waiting for parts before it can start.", "Company", null),
        Info("storage_filling", "Storage filling (72, 48 and 24 h)", "A store of ours will be full in about 3, 2 or 1 days at today's rates.", "Industry", null),
        Info("storage_filling_soon", "Storage filling (12 h and less)", "A store of ours will be full within half a day (12, 6 and 1 hour warnings).", "Industry", NotifyLevel.LOUD),
        Info("stock_running_out", "Stock running out (72, 48 and 24 h)", "A good our sites use will run out in about 3, 2 or 1 days at the current use. One message per place.", "Industry", null),
        Info("stock_delivery_expected", "Stock falling, a route serves it", "A good our sites use is falling, and a train or other route that carries it stops there but cannot be timed (quiet).", "Industry", NotifyLevel.SILENT),
        Info("stock_running_out_soon", "Stock running out (12 h and less)", "A good our sites use will run out within half a day (12, 6 and 1 hour warnings).", "Industry", NotifyLevel.LOUD),
        Info("stock_critical", "Mechanical supplies or Helium-3: 15 minutes left", "Critical: mechanical supplies or Helium-3 at a place run out in about 15 minutes; sites there will stop. Can break through quiet hours (Settings).", "Industry", NotifyLevel.LOUD),
        Info("construction_finished", "Construction finished", "A building job from your construction list is done: a shipyard, a habitat or site upgrade, a new facility. Several at once are one message.", "Company", null),
        Info("facility_upgraded", "Facility upgraded", "A company facility (HQ, lab, launch complex, ...) went up a level.", "Company", null),
        Info("queue_blocked", "Queued action blocked", "The game says a queued launch or build cannot go ahead yet, with its reason. Research queues are left out.", "Company", null),
        Info("supplies_low", "Organic supplies low (72, 48 and 24 h)", "Organic supplies at a place with crew will run out in about 3, 2 or 1 days.", "Company", null),
        Info("supplies_low_soon", "Organic supplies low (12 h and less)", "Organic supplies at a place with crew will run out within half a day (12, 6 and 1 hour warnings).", "Company", NotifyLevel.LOUD),
        Info("power_short", "Power short", "A place gets less power than it needs (first any shortfall, then below 90, 75, 50 and 25%). Rules start around 29 Nov.", "Power", null),
        Info("power_life_short", "Life support short", "A place's life support gets less power than it needs: the crew is at risk.", "Power", NotifyLevel.LOUD),
        Info("power_fuel", "Power fuel low (72, 48 and 24 h)", "Enriched uranium or Helium-3 (H3) for the plants at a place runs out in about 3, 2 or 1 days at full burn.", "Power", null),
        Info("power_fuel_soon", "Power fuel low (12 h and less)", "Plant fuel at a place runs out within half a day (12, 6 and 1 hour warnings).", "Power", NotifyLevel.LOUD),
        Info("power_fuel_critical", "Power fuel: 15 minutes left", "Critical: plant fuel (Helium-3 or enriched uranium) at a place runs out in about 15 minutes; the plants will halt. Can break through quiet hours (Settings).", "Power", NotifyLevel.LOUD),
        Info("driver_will_drain", "Mass driver about to drain a place", "A mass driver's next launch would take mechanical supplies, organic supplies, nuclear fuel or another good the place keeps stocked below its stock target, or take the last of it.", "Industry", NotifyLevel.LOUD),
        Info("driver_emptied", "Mass driver emptied a place", "A launch left one of those goods at nothing, or below the place's stock target. Says what that does (sites stop, crew ration).", "Industry", NotifyLevel.LOUD),
        Info("driver_repeat", "Mass driver still launching?", "The same driver sent a similar load to the same place twice, and its standing orders don't explain it (a booking left on). Once per run of launches.", "Industry", null),
        Info("driver_no_keep", "Mass driver order with Keep 0", "A standing order ships one of those goods with Keep 0, so it can take all of it. Once per order.", "Industry", null),
        Info("driver_setup", "Mass driver check at the start", "Once, the first time: the driver orders and bookings found that can empty a place.", "Industry", null),
        Info("site_stopped_again", "Site stopped again", "The same sites stopped again within 24 hours of a stop already told (says which time). Quiet by default.", "Industry", NotifyLevel.SILENT),
        Info("site_stopped", "Site stopped", "Mines, refineries or factories at a place that make nothing now, with the reason and the evidence (stock, crew). One message per place.", "Industry", null),
        Info("site_slowed", "Site slowed", "Sites running below 90% of full output, with the reason. History only by default.", "Industry", NotifyLevel.NONE),
        Info("my_alert_loud", "My alert (Loud)", "One of your own My alerts rules crossed its line; the rule is set to Loud.", "My alerts", NotifyLevel.LOUD),
        Info("my_alert_gentle", "My alert (Gentle)", "One of your own My alerts rules crossed its line; the rule is set to Gentle.", "My alerts", NotifyLevel.GENTLE),
        Info("my_alert_silent", "My alert (Silent)", "One of your own My alerts rules crossed its line; the rule is set to Silent.", "My alerts", NotifyLevel.SILENT),
        Info("app_update", "App update available", "A newer version of Sol Watch has been published. Nothing is installed by itself.", "Server", null),
        Info("game_update", "New game version", "The game's rules were updated (its rules version changed).", "Server", null),
        Info("new_places", "New places in the game", "Places that were not in the game's list before.", "Server", null),
        Info("ballot_open", "Earth's ballot is open", "Nominations or voting on Earth's ballot opened and you can take part.", "Politics", null),
        Info("ballot_closing", "Voting closes soon", "24 and 4 hours before voting closes, only while you have not voted.", "Politics", null),
        Info("standing_drop", "Faction standing fell", "Any drop in your standing with a faction (or UEG colony standing) since the last look. The game does not say why; it is listed with the old and new number.", "Politics", null),
        Info("badge_earned", "Badge earned", "We earned a badge (bigger title when we are the first company in Sol to earn it). Every badge also earns a merit to spend.", "Company", null),
        Info("badge_rival_first", "Rival first on a badge", "Another company became the first in Sol to earn a badge: one you can still race for if you do not hold it.", "Company", null),
        Info("news_hit", "News about us", "A Solar News line that names us: sabotage, a raid, crew lost, a colony evacuated or a failed launch. Fights and craft have their own alerts.", "Company", null),
        Info("company_dark", "A company went dark", "Any company going dark (14 days without activity), with whether it was in an alliance (its assets passed to the leader) or not (its craft became derelicts up for salvage, with their total value). Seen in Solar News, or else in the company list.", "Company", null),
        Info("company_return", "A company is back from dark", "A company that went dark returned to business. Quiet by default: it only appears in Alerts.", "Company", NotifyLevel.NONE),
        Info("news_honor", "Project honour", "A Solar News line that says we earned an honour for a UEG project, such as Pillar of a Skyhook.", "Company", null),
        Info("daily_gift", "Daily gift not claimed", "Once a day when the daily login gift is not claimed.", "Company", null),
        Info("daily_gift_last", "Daily gift: last call", "3 hours before the day ends, when the gift is still not claimed (a missed day ends the streak).", "Company", null),
        Info("contract_digest", "New contracts on the board", "One alert per look for new board offers that pass your filter (Settings, Notify, Contracts), best first, with reward, time left and standing.", "Contracts", null),
        Info("contract_repair_ours", "Repair offer for your craft", "A repair offer on the board for one of your own craft.", "Contracts", null),
        Info("contract_repair_other", "Repair offer for another company's craft", "A repair offer for someone else's craft: a job you could take.", "Contracts", null),
        Info("contract_result", "Your contract is complete", "A contract you won is complete and paid.", "Contracts", null),
        Info("alliance_jobs", "New alliance jobs", "A digest of new alliance jobs, at most one every 12 hours.", "Contracts", null),
        Info("deal_offer", "Deal offer needs your move", "Another party offers you a deal or counters yours: what you give, what they give and how long is left. Never sent for your own accept.", "Contracts", null),
        Info("deal_answer", "Answer to your deal", "The other side accepted or declined a deal you proposed.", "Contracts", null),
        Info("deal_expiring", "Deal offer runs out (6 h)", "An offer to you runs out in about 6 hours.", "Contracts", null),
        Info("deal_expiring_soon", "Deal offer runs out (1 h)", "An offer to you runs out in about an hour.", "Contracts", NotifyLevel.LOUD),
        Info("ueg_tax_cut_ending", "UEG tax cut ending", "24, 12, 6 and 1 hours before your UEG tax cut agreement runs out. A renewal adds its days, and the warnings start again from the new end.", "Company", null),
        Info("ueg_tax_cut_ended", "UEG tax cut ended", "Your UEG tax cut agreement ran out and was not renewed: Earth sales pay the full UEG tax again. Says where to renew it.", "Company", null),
        Info("agreement_ending", "Agreement ending", "24, 12, 6 and 1 hours before another agreement runs out (free passage, a pact, a tariff waiver...). Set it to Silent if you don't renew them.", "Company", null),
        Info("policy_started", "Earth policy passed", "One of Earth's policies (chosen at the yearly ballot) came into force. Up to 3 are in force; the oldest lapses when another passes.", "Politics", null),
        Info("policy_ended", "Earth policy lapsed", "One of Earth's policies is no longer in force, with how long it ran.", "Politics", null),
        Info("agreement_ended", "Agreement ended", "Another agreement (free passage, a pact, a tariff waiver...) ran out and was not renewed.", "Company", null),
        Info("shipbroker_listed", "Ships on the broker", "New ships listed on the ship broker. History only by default.", "Contracts", NotifyLevel.SILENT),
        Info("daily_status", "Daily status", "An optional once-a-day line that says the watcher is working (Settings, Notify, Daily status). History only by default.", "Server", NotifyLevel.SILENT),
        Info("hazard_flare_forecast", "Solar flare forecast", "A solar flare is coming, about 3 hours before it lands: sensors of unshielded craft are blinded, craft can be damaged. The first notice of a flare.", "Hazards", null),
        Info("hazard_forecast", "Other hazard forecast", "A Jupiter radiation storm, micrometeoroid swarm or ring particle storm is forecast, in plain words with the time. A dust storm only when you have Mars outposts.", "Hazards", null),
        Info("hazard_arrived", "Hazard is here", "A forecast hazard has arrived, with how many of your craft are in safe mode for it.", "Hazards", NotifyLevel.SILENT),
        Info("hazard_damage", "Damaged by a hazard", "One of your craft, your station or an outpost was damaged, with the repair deadline in real time.", "Hazards", null),
        Info("hazard_repair_due", "Repair deadline (72, 48 and 24 h)", "A repair deadline of yours is about 3, 2 or 1 days away.", "Hazards", null),
        Info("hazard_repair_due_soon", "Repair deadline (12 h and less)", "A repair deadline of yours is within half a day (12, 6 and 1 hour warnings): repair it or it is lost.", "Hazards", NotifyLevel.LOUD),
        Info("hazard_damage_ally", "Ally hit by a hazard", "An ally's craft were damaged. History only by default.", "Hazards", NotifyLevel.SILENT),
        Info("debris_field", "Debris field in low Earth orbit", "A new debris field, for example from a failed launch, when you have a presence in low Earth orbit.", "Hazards", null),
        Info("key_lockout", "Game paused your key", "The game says too many bad keys were tried and paused this key for a few minutes.", "Server", NotifyLevel.LOUD),
        Info("key_rejected", "Game key rejected", "The game refused your key (revoked, changed, or unused for 90 days). Watching is paused until you save a new key.", "Server", NotifyLevel.LOUD),
        Info("key_section_missing", "Key missing a section", "Your key cannot read a part of the game the app uses, so some alerts will never come. Said once for each part.", "Server", null),
        Info("server_unreachable", "Game server unreachable (old)", "No longer sent: the 15-minute \"down for a while\" alert replaces it. Kept so old history rows still read.", "Server", NotifyLevel.SILENT),
        Info("server_recovered", "Game server back (old)", "No longer sent: the \"back after a long outage\" alert replaces it. Kept so old history rows still read.", "Server", NotifyLevel.SILENT),
        Info("server_down_long", "Game server down for a while", "The game has not answered for 15 minutes or more (your phone is online). Said once per outage.", "Server", NotifyLevel.GENTLE),
        Info("server_back_long", "Game server back after a long outage", "The game answers again, with how long it was down.", "Server", NotifyLevel.GENTLE),
        Info(Notifier.CATCH_UP, "While you were away", "One summary when the app was off a while and several things happened.", "Server", NotifyLevel.SILENT),
    )

    /** What a kind gets with nothing chosen by the user: its own built-in level, else its category's built-in level. */
    fun defaultLevel(id: String): NotifyLevel = info(id)?.let { it.fixed ?: categoryDefault(it.category) } ?: NotifyLevel.GENTLE
}
