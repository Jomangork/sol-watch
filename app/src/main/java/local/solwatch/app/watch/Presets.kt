package local.solwatch.app.watch

/**
 * The checks the app can run, with what each read costs and how fast it may be polled.
 * Sizes are the measured gzip sizes (the design notes section 1). Presets are plain data, so tuning them is a table edit.
 */
enum class Check(
    val label: String,
    val path: String,
    val changedKib: Double,
    /** `/clock /me /company /industry` never answer 304, so every read downloads in full. */
    val canBe304: Boolean,
    /** Big download: setting an interval below [warnBelowSec] shows [warning] (a warning, not a block). */
    val warnBelowSec: Int = 0,
    val warning: String? = null,
    /** Fast tier first: combat and chat. Lower number = served first when several are due. */
    val tier: Int,
) {
    FLEETS_MAP("Incoming fleets and battles", "/fleets/map", 6.7, true, tier = 0),
    FLEETS("Our battles and sieges", "/fleets", 9.1, true, tier = 0),
    CHAT("Chat", "/chat", 6.9, true, tier = 0),
    RESEARCH("Research", "/research", 2.4, true, tier = 1),
    DEFENSE("Hazards and debris", "/defense", 3.9, true, tier = 1),
    CRAFT("Craft safety read", "/craft", 16.2, true, tier = 2),
    COMPANY("Company", "/company", 12.3, false, tier = 2),
    INDUSTRY("Industry", "/industry", 60.0, false, tier = 3, warnBelowSec = 900, warning = "Big download: about 60 KiB every read, and it is never skipped. Faster than 15 min costs a lot of data."),
    ME("Money and income", "/me", 0.3, false, tier = 2),
    /** Reads only `/clock` (about 130 bytes). Off turns the calendar and landing-date countdowns off. */
    CALENDAR("Calendar and landing date", "/clock", 0.13, false, tier = 2),
    CONTRACTS("Contract board", "/contracts", 1.6, true, tier = 2),
    FACTIONS("Deals, ballot and ship broker", "/factions", 5.0, true, tier = 2),
    ACCOUNT("Daily gift", "/account", 0.4, false, tier = 2),
    RULES("Game version", "/reference", 1.5, true, tier = 2),
    /** About 18 KiB gzipped and growing; 304 when no badge was earned. */
    RECORDS("Badges and firsts", "/records", 18.0, true, tier = 2),
    NEWS("Solar News about us", "/news", 1.2, true, tier = 2),
}

/** Seconds per check; a missing entry means Off. */
data class IntervalSet(val seconds: Map<Check, Int>) {
    fun intervalSec(c: Check): Int? = seconds[c]
    fun with(c: Check, sec: Int?): IntervalSet =
        IntervalSet(if (sec == null) seconds - c else seconds + (c to Presets.clamp(c, sec)))
}

enum class Preset { BALANCED, SAVER, FAST }

object Presets {
    /** Draft numbers the owner accepted as a starting point (the design notes section 3c). */
    private val table: Map<Preset, Map<Check, Int>> = mapOf(
        Preset.BALANCED to mapOf(
            Check.FLEETS_MAP to 30, Check.FLEETS to 60, Check.CHAT to 30, Check.RESEARCH to 60, Check.DEFENSE to 120,
            Check.CRAFT to 600, Check.COMPANY to 300, Check.INDUSTRY to 300, Check.ME to 600, Check.CALENDAR to 3600, Check.CONTRACTS to 600, Check.FACTIONS to 600, Check.ACCOUNT to 1800, Check.RULES to 3600, Check.RECORDS to 1800, Check.NEWS to 600, // Industry 5 min on Wi-Fi to start (the owner, 2026-11-19)
        ),
        Preset.SAVER to mapOf(
            Check.FLEETS_MAP to 120, Check.FLEETS to 120, Check.CHAT to 300, Check.RESEARCH to 300, Check.DEFENSE to 300,
            Check.CRAFT to 1800, Check.COMPANY to 900, Check.INDUSTRY to 3600, Check.ME to 1800, Check.CALENDAR to 21_600, Check.CONTRACTS to 1800, Check.FACTIONS to 1800, Check.ACCOUNT to 3600, Check.RULES to 21_600, Check.RECORDS to 3600, Check.NEWS to 1800,
        ),
        Preset.FAST to mapOf(
            Check.FLEETS_MAP to 15, Check.FLEETS to 30, Check.CHAT to 15, Check.RESEARCH to 30, Check.DEFENSE to 60,
            Check.CRAFT to 300, Check.COMPANY to 120, Check.INDUSTRY to 300, Check.ME to 120, Check.CALENDAR to 900, Check.CONTRACTS to 300, Check.FACTIONS to 300, Check.ACCOUNT to 900, Check.RULES to 1800, Check.RECORDS to 900, Check.NEWS to 300,
        ),
    )

    fun set(p: Preset): IntervalSet = IntervalSet(table.getValue(p))

    /** The preset a set equals exactly, or null (the app shows "Custom"). */
    fun match(s: IntervalSet): Preset? = Preset.values().firstOrNull { set(it) == s }

    /** The only intervals offered (seconds); Off is no entry. Nothing runs faster than 15 s. */
    val STEPS = listOf(15, 30, 45, 60, 120, 300, 600, 900, 1800, 3600, 21_600, 86_400)

    /** Nearest allowed step (no faster than 15 s). */
    fun clamp(@Suppress("UNUSED_PARAMETER") c: Check, sec: Int): Int = STEPS.minByOrNull { kotlin.math.abs(it - sec) }!!

    /**
     * One step along the offered intervals for the screen's - and + buttons. Off sits after 24 h: slower from 24 h is Off,
     * and faster from Off is 24 h. Nothing is faster than 15 s.
     */
    fun step(current: Int?, slower: Boolean): Int? {
        if (current == null) return if (slower) null else STEPS.last()
        val i = STEPS.indexOf(clamp(Check.RESEARCH, current))
        return if (slower) STEPS.getOrNull(i + 1) else STEPS[maxOf(0, i - 1)]
    }

    /** Short label for an interval: "15 s", "2 min", "1 h", "Off". */
    fun label(sec: Int?): String = when {
        sec == null -> "Off"
        sec < 60 -> "$sec s"
        sec < 3600 -> "${sec / 60} min"
        else -> "${sec / 3600} h"
    }

    /** Warning text if [sec] is too fast for a big download, else null. */
    fun warningFor(c: Check, sec: Int): String? = if (c.warning != null && sec < c.warnBelowSec) c.warning else null

    /** Header cost per read, even for a 304. The old app's figure, NOT measured by me. */
    const val HEADER_KIB = 0.9

    data class Estimate(val readsPerMinute: Double, val quietMibPerDay: Double, val busyMibPerDay: Double)

    /**
     * Data estimate for a set. Quiet = nothing changed (304 where the game allows it);
     * busy = every read downloads the full body (upper bound).
     */
    fun estimate(s: IntervalSet, only: Set<Check>? = null): Estimate {
        var perMin = 0.0
        var quiet = 0.0
        var busy = 0.0
        for ((c, sec) in s.seconds) {
            if (only != null && c !in only) continue
            val perDay = 86_400.0 / sec
            perMin += 60.0 / sec
            quiet += perDay * (HEADER_KIB + if (c.canBe304) 0.0 else c.changedKib)
            busy += perDay * (HEADER_KIB + c.changedKib)
        }
        return Estimate(perMin, quiet / 1024, busy / 1024)
    }
}

/** Which chat read serves the two switches (the design notes section 3d), or null when both are Off. */
object ChatSwitches {
    fun path(global: Boolean, alliance: Boolean): String? = when {
        global -> "/chat"
        alliance -> "/chat/alliance"
        else -> null
    }
}
