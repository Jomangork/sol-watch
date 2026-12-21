package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the Dashboard needs from the `/factions` read the app already makes: standing with each faction, UEG standing and tier,
 * the terraforming record and the faction projects. Saved as one small JSON state ([STATE]) that the screen reads.
 * Numbers were matched to the game's own screens on 2026-12-06: the four space surveys are raw / 10,000 (1743 shows as 17%),
 * the three ground surveys count the zones that are not 0 (of the 30 listed), money is in millions of dollars.
 */
data class TerraformView(
    val world: String, val step: Int, val phase: String,
    val rp: Double, val rpNeeded: Double, val money: Double, val moneyNeeded: Double,
    val mapping: Double, val radar: Double, val radio: Double, val atmosphere: Double,
    val prospect: Int, val drill: Int, val seismic: Int, val zones: Int,
    val ourShare: Double?,
) {
    /** The one bar shown when collapsed: the survey research, 0..1. */
    val researchFraction: Double get() = if (rpNeeded > 0) (rp / rpNeeded).coerceIn(0.0, 1.0) else 0.0
    val moneyFraction: Double get() = if (moneyNeeded > 0) (money / moneyNeeded).coerceIn(0.0, 1.0) else 0.0
}

data class ProjectView(val id: String, val faction: String, val step: Int, val share: Double, val done: Boolean, val building: Boolean)

/**
 * A faction's Ambition: its named colony goal at a world it wants, done in stages (survey, segment, claim, kit, settlers, hold)
 * that any company may do for pay. Only open ones are kept. [endsMs] is the real time the faction gives up (null = unknown).
 */
data class AmbitionView(val id: Long, val faction: String, val name: String, val body: String, val stages: List<Pair<String, Boolean>>, val endsMs: Long?) {
    val done: Int get() = stages.count { it.second }
    /** The first stage not done yet, or null when all are done. */
    val next: String? get() = stages.firstOrNull { !it.second }?.first
}

data class DashFactionsView(
    val standing: List<Pair<String, Double>>, val uegStanding: Double?, val uegTier: String?,
    val terraform: List<TerraformView>, val projects: List<ProjectView>, val atMs: Long,
    /** Shares we hold in each faction (for Partner and Paragon). */
    val shares: Map<String, Int> = emptyMap(),
    /** When the current ballot closes (Unix ms) while it is in the voting phase. */
    val ballotCloseMs: Long? = null,
    /** Open faction Ambitions (`/factions` `ambitions`, status "open"). */
    val ambitions: List<AmbitionView> = emptyList(),
    /** d37: standing allowance used today by faction id (`standingPaceToday`), null = not read; and the real time of the reset it was read before. */
    val paceUsed: Map<String, Double>? = null,
    val paceResetMs: Long? = null,
)

/** The colour band of a standing number, as the game and the owner describe them. */
/** FRIENDLY is 10 to 49.9, TRUSTED 50 and up; TOP is the Partner and Paragon ranks (shown dark green, with a star mark). */
enum class Band { RED, ORANGE, GREY, FRIENDLY, TRUSTED, TOP }

/** One line of the standing list: [id] is a faction id or "ueg". */
data class StandingRow(val id: String, val tag: String, val value: Double, val rank: String, val band: Band, val mark: String = "", val shares: Int = 0)

object Dash {
    const val STATE = "dash_factions"
    /** A space survey is complete at this raw number (inferred from the game screen; the API has no total). */
    const val SPACE_FULL = 10_000.0
    val STEP_NAMES = listOf("Survey", "Warm", "Thicken air", "Seed life", "Open sky")
    /** The order the game lists the factions in on its Standing page. */
    val FACTION_ORDER = listOf("belt_compact", "concord", "mars_republic", "morningstar", "wsa", "zvezda")
    val TAGS = mapOf("belt_compact" to "UBN", "concord" to "C-7", "mars_republic" to "FMR", "morningstar" to "Morningstar", "wsa" to "WSA", "zvezda" to "Zvezda")

    /** The order the owner wants: UBN, FMR, UEG, C-7, Morningstar, WSA, Zvezda. */
    val ROW_ORDER = listOf("belt_compact", "mars_republic", "ueg", "concord", "morningstar", "wsa", "zvezda")

    /** Red -50 and lower, orange -10 to -49.9, white (Neutral) -9.9 to 9.9, light green 10 to 49.9, green 50 and up. */
    fun band(v: Double) = when {
        v <= -50.0 -> Band.RED
        v <= -10.0 -> Band.ORANGE
        v < 10.0 -> Band.GREY
        v < 50.0 -> Band.FRIENDLY
        else -> Band.TRUSTED
    }

    /**
     * The rank word. Names for -50 and lower, below 0, 0 to 9.9 and 10 up are Hostile, Unfriendly, Neutral, Friendly (the owner, from the game).
     * Trusted from 50 (the glossary: "at 50 standing it trusts us"); Partner at 75 or more holding its shares; Paragon with 1,000 shares or
     * more at 90. Any rank above Friendly that the game also names is not known to us.
     */
    fun rank(v: Double, shares: Int = 0) = when {
        v >= 90 && shares >= 1000 -> "Paragon"
        v >= 75 && shares >= 1 -> "Partner"
        v >= 50 -> "Trusted"
        v >= 10 -> "Friendly"
        v > -10 -> "Neutral"
        v > -50 -> "Unfriendly"
        else -> "Hostile"
    }

    /** Partner and Paragon get a dark green and a star instead of a colour of their own: hollow for Partner, solid for Paragon. */
    fun markOf(rank: String) = when (rank) { "Paragon" -> "✦︎"; "Partner" -> "✧︎"; else -> "" }
    private fun bandOf(v: Double, rank: String) = if (rank == "Paragon" || rank == "Partner") Band.TOP else band(v)

    /**
     * d30 (the owner): factions sorted by live standing, highest first, on the whole number shown (so a tenth never reshuffles),
     * ties alphabetical by tag; UEG always last (its 0-100 scale is not comparable).
     */
    fun standingRows(v: DashFactionsView): List<StandingRow> {
        val factions = v.standing.filter { it.first != "ueg" }.map { (id, value) ->
            if (id in TAGS) { val r = rank(value, v.shares[id] ?: 0); StandingRow(id, TAGS[id] ?: id, value, r, bandOf(value, r), markOf(r), v.shares[id] ?: 0) }
            else StandingRow(id, id, value, rank(value), band(value))
        }.sortedWith(compareByDescending<StandingRow> { Math.round(it.value) }.thenBy { it.tag.lowercase() })
        val ueg = v.uegStanding?.let { StandingRow("ueg", "UEG", it, v.uegTier?.replaceFirstChar { c -> c.uppercase() } ?: rank(it), band(it)) }
        return factions + listOfNotNull(ueg)
    }

    /** Each faction's current project: its lowest step not yet done. The game lists only these ("0 of 3 done"). */
    fun currentProjects(all: List<ProjectView>): List<ProjectView> =
        all.groupBy { it.faction }.values.mapNotNull { l -> l.filter { !it.done }.minByOrNull { it.step } }

    const val EVENTS_STATE = "dash_events"

    /** The game's own "fighting opens near Earth" date (`/company` `earthFightDay`) as real time, saved for the Dashboard banner. */
    fun eventsJson(earthFightDay: Double?, clock: GameClock?): String =
        JSONObject().also { if (earthFightDay != null && clock != null) it.put("fightMs", clock.realMsFor(earthFightDay)) }.toString()

    fun fightMs(json: String?): Long? = runCatching { JSONObject(json ?: return null).takeIf { it.has("fightMs") }?.optLong("fightMs") }.getOrNull()

    fun fraction(raw: Double) = (raw / SPACE_FULL).coerceIn(0.0, 1.0)
    fun stepName(step: Int) = STEP_NAMES.getOrElse(step) { "Step ${step + 1}" }
    fun projectName(id: String) = id.replace('_', ' ').replaceFirstChar { it.uppercase() }

    fun json(body: String, nowMs: Long, myId: Long? = null, clock: GameClock? = null): String? {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val out = JSONObject().put("at", nowMs)
        if (myId != null) out.put("myId", myId)
        o.optJSONObject("standing")?.let { out.put("standing", it) }
        if (!o.isNull("uegStanding") && o.has("uegStanding")) out.put("uegStanding", o.optDouble("uegStanding"))
        o.optString("uegTier", "").takeIf { it.isNotEmpty() && it != "null" }?.let { out.put("uegTier", it) }
        o.optJSONObject("ourShares")?.let { os ->
            val m = JSONObject()
            for (k in os.keys()) m.put(k, os.optJSONObject(k)?.optInt("shares", 0) ?: 0)
            out.put("ourShares", m)
        }
        o.optJSONObject("ballot")?.let { b ->
            if (b.optString("phase") == "voting" && clock != null && !b.isNull("closesDay")) out.put("ballotCloseMs", clock.realMsFor(b.optDouble("closesDay")))
        }
        if (clock != null) o.optJSONObject("standingPaceToday")?.let { out.put("pace", it).put("paceResetMs", StandingPace.nextResetMs(clock, nowMs)) }
        out.put("terraform", o.optJSONArray("terraform") ?: JSONArray())
        out.put("projects", o.optJSONArray("projects") ?: JSONArray())
        // open Ambitions only, with the give-up day turned into real time
        val amb = JSONArray()
        o.optJSONArray("ambitions")?.let { a ->
            for (i in 0 until a.length()) {
                val x = a.optJSONObject(i) ?: continue
                if (x.optString("status") != "open") continue
                val st = JSONArray()
                x.optJSONArray("stages")?.let { s -> for (j in 0 until s.length()) s.optJSONObject(j)?.let { st.put(JSONObject().put("stage", it.optString("stage")).put("done", it.optBoolean("done"))) } }
                val y = JSONObject().put("id", x.optLong("id")).put("factionId", x.optString("factionId")).put("name", x.optString("name"))
                    .put("bodyId", x.optString("bodyId")).put("stages", st)
                if (clock != null && x.has("endsDay") && !x.isNull("endsDay")) y.put("endsMs", clock.realMsFor(x.optDouble("endsDay")))
                amb.put(y)
            }
        }
        out.put("ambitions", amb)
        return out.toString()
    }

    fun parse(json: String?, myIdArg: Long? = null): DashFactionsView? {
        val o = runCatching { JSONObject(json ?: return null) }.getOrNull() ?: return null
        val myId = myIdArg ?: o.optLong("myId", -1L).takeIf { it >= 0 }
        fun nz(a: JSONArray?) = (0 until (a?.length() ?: 0)).count { a!!.optDouble(it, 0.0) != 0.0 }
        val st = o.optJSONObject("standing")
        val standing = FACTION_ORDER.mapNotNull { id -> st?.takeIf { it.has(id) }?.let { id to it.optDouble(id) } } +
            (st?.keys()?.asSequence()?.filter { it !in FACTION_ORDER }?.map { it to st.optDouble(it) }?.toList() ?: emptyList())
        val tf = ArrayList<TerraformView>()
        o.optJSONArray("terraform")?.let { a ->
            for (i in 0 until a.length()) {
                val t = a.optJSONObject(i) ?: continue
                val sp = t.optJSONObject("survey")?.optJSONObject("space")
                val gr = t.optJSONObject("survey")?.optJSONObject("ground")
                val needs = t.optJSONObject("needs"); val tot = t.optJSONObject("totals")
                val mine = t.optJSONArray("shares")?.let { s -> (0 until s.length()).mapNotNull { s.optJSONObject(it) } }
                tf += TerraformView(
                    t.optString("worldId"), t.optInt("step", 0), t.optString("phase", ""),
                    tot?.optDouble("rp", 0.0) ?: 0.0, needs?.optDouble("rp", 0.0) ?: 0.0,
                    tot?.optDouble("money", 0.0) ?: 0.0, needs?.optDouble("money", 0.0) ?: 0.0,
                    sp?.optDouble("mapping", 0.0) ?: 0.0, sp?.optDouble("radar", 0.0) ?: 0.0, sp?.optDouble("radio", 0.0) ?: 0.0, sp?.optDouble("atmosphere", 0.0) ?: 0.0,
                    nz(gr?.optJSONArray("prospect")), nz(gr?.optJSONArray("drill")), nz(gr?.optJSONArray("seismic")),
                    gr?.optJSONArray("prospect")?.length() ?: 0,
                    mine?.firstOrNull { it.optLong("companyId", -1) == myId }?.optDouble("share"),
                )
            }
        }
        val pr = ArrayList<ProjectView>()
        o.optJSONArray("projects")?.let { a ->
            for (i in 0 until a.length()) {
                val p = a.optJSONObject(i) ?: continue
                pr += ProjectView(p.optString("id"), p.optString("faction"), p.optInt("step", 0), p.optDouble("share", 0.0), !p.isNull("doneDay"), p.optBoolean("building"))
            }
        }
        return DashFactionsView(
            standing, if (o.has("uegStanding")) o.optDouble("uegStanding") else null,
            o.optString("uegTier", "").ifEmpty { null }, tf, pr, o.optLong("at", 0L),
            o.optJSONObject("ourShares")?.let { os -> os.keys().asSequence().associateWith { os.optInt(it, 0) } } ?: emptyMap(),
            if (o.has("ballotCloseMs")) o.optLong("ballotCloseMs") else null,
            ambitionsOf(o.optJSONArray("ambitions")),
            o.optJSONObject("pace")?.let { p -> p.keys().asSequence().associateWith { p.optDouble(it, 0.0) } },
            if (o.has("paceResetMs")) o.optLong("paceResetMs") else null,
        )
    }

    private fun ambitionsOf(a: JSONArray?): List<AmbitionView> {
        if (a == null) return emptyList()
        val out = ArrayList<AmbitionView>()
        for (i in 0 until a.length()) {
            val x = a.optJSONObject(i) ?: continue
            val st = x.optJSONArray("stages")?.let { s -> (0 until s.length()).mapNotNull { s.optJSONObject(it) }.map { it.optString("stage") to it.optBoolean("done") } } ?: emptyList()
            out += AmbitionView(x.optLong("id"), x.optString("factionId"), x.optString("name"), x.optString("bodyId"), st, if (x.has("endsMs")) x.optLong("endsMs") else null)
        }
        return out
    }
}
