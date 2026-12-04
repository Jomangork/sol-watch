package local.solwatch.app.watch

import org.json.JSONObject

/** Dark is the default; System follows the phone. */
enum class ThemeMode(val label: String) { DARK("Dark"), LIGHT("Light"), SYSTEM("System") }

/** How times are written: the phone's own setting, or 24-hour, or 12-hour. */
enum class ClockMode(val label: String) { PHONE("Phone's setting"), H24("24-hour"), H12("12-hour") }

/** One accent colour, named after the game's own interface themes. [rgb] is 0xRRGGBB. */
data class Accent(val id: String, val label: String, val rgb: Int)

object Accents {
    val all = listOf(
        Accent("standard", "Standard", 0x4FC3F7),
        Accent("teal", "Teal", 0x4DD0C4),
        Accent("violet", "Violet", 0xB388FF),
        Accent("rose", "Rose", 0xF48FB1),
        Accent("gold", "Gold", 0xE8C050),
        Accent("mint", "Mint", 0x69DB9B),
    )
    const val DEFAULT = "gold"
    fun byId(id: String?): Accent = all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT }
}

/** What the user picked on the Look page. Unknown or missing values fall back to Dark, Gold, phone clock. */
data class LookSettings(
    val mode: ThemeMode = ThemeMode.DARK,
    val accent: String = Accents.DEFAULT,
    val clock: ClockMode = ClockMode.PHONE,
) {
    fun toJson(): String = JSONObject().put("mode", mode.name).put("accent", accent).put("clock", clock.name).toString()

    companion object {
        fun fromJson(json: String?): LookSettings {
            val o = runCatching { JSONObject(json ?: return LookSettings()) }.getOrNull() ?: return LookSettings()
            return LookSettings(
                mode = ThemeMode.values().firstOrNull { it.name == o.optString("mode") } ?: ThemeMode.DARK,
                accent = Accents.byId(o.optString("accent")).id,
                clock = ClockMode.values().firstOrNull { it.name == o.optString("clock") } ?: ClockMode.PHONE,
            )
        }
    }
}

/** Time wording that follows the clock choice. [phone24] is the phone's own 24-hour setting. */
object Clock {
    fun use24(mode: ClockMode, phone24: Boolean): Boolean = when (mode) {
        ClockMode.PHONE -> phone24
        ClockMode.H24 -> true
        ClockMode.H12 -> false
    }

    /** The pattern for a date with a time, such as "d MMM HH:mm" or "d MMM h:mm a". */
    fun pattern(mode: ClockMode, phone24: Boolean, seconds: Boolean = false, date: Boolean = true): String {
        val time = if (use24(mode, phone24)) (if (seconds) "HH:mm:ss" else "HH:mm") else (if (seconds) "h:mm:ss a" else "h:mm a")
        return if (date) "d MMM $time" else time
    }

    /** A time of day given as minutes after midnight, such as 1350 = "22:30" or "10:30 PM". */
    fun minuteOfDay(mode: ClockMode, phone24: Boolean, minutes: Int): String {
        val m = ((minutes % 1440) + 1440) % 1440
        val h = m / 60
        val mm = m % 60
        return if (use24(mode, phone24)) "%02d:%02d".format(java.util.Locale.ROOT, h, mm)
        else "%d:%02d %s".format(java.util.Locale.ROOT, if (h % 12 == 0) 12 else h % 12, mm, if (h < 12) "AM" else "PM")
    }
}

/** What the home-screen widget shows: how many upcoming items (2 to 5) and whether the company logo is drawn. */
/**
 * What the home-screen widget shows. [items] and [showLogo] are the old two options; the rest switch the blocks of the large widget on or off.
 * [showBreakIn] still hides itself once every file is held. [muteMode] is how long the Mute button mutes: "1h", "4h" or "morning" (until 07:00).
 */
data class WidgetSettings(
    val items: Int = 3,
    val showLogo: Boolean = true,
    val showUrgent: Boolean = true,
    val showAttention: Boolean = true,
    val showNextEvent: Boolean = true,
    val showMoney: Boolean = true,
    val showResearch: Boolean = true,
    val showArrivals: Boolean = true,
    val showBreakIn: Boolean = true,
    val showRefresh: Boolean = true,
    val showMute: Boolean = true,
    val muteMode: String = MuteSpan.ONE_HOUR,
    /** How the Coming up and Industry rows give their time: [COUNTDOWN] (1h 39m) or [CLOCK] (5:42 PM, in the Look page's clock style). */
    val comingTimes: String = WidgetSettings.COUNTDOWN,
) {
    fun toJson(): String = JSONObject().put("items", items).put("showLogo", showLogo).put("showUrgent", showUrgent).put("showAttention", showAttention)
        .put("showNextEvent", showNextEvent).put("showMoney", showMoney).put("showResearch", showResearch).put("showArrivals", showArrivals)
        .put("showBreakIn", showBreakIn).put("showRefresh", showRefresh).put("showMute", showMute).put("muteMode", muteMode).put("comingTimes", comingTimes).toString()

    companion object {
        const val COUNTDOWN = "countdown"
        const val CLOCK = "clock"
        const val MIN_ITEMS = 2
        const val MAX_ITEMS = 5
        fun fromJson(json: String?): WidgetSettings {
            val o = runCatching { JSONObject(json ?: return WidgetSettings()) }.getOrNull() ?: return WidgetSettings()
            val both = o.optBoolean("showButtons", true) // d17 had one switch for both buttons
            return WidgetSettings(
                o.optInt("items", 3).coerceIn(MIN_ITEMS, MAX_ITEMS), o.optBoolean("showLogo", true), o.optBoolean("showUrgent", true),
                o.optBoolean("showAttention", true), o.optBoolean("showNextEvent", true), o.optBoolean("showMoney", true),
                o.optBoolean("showResearch", true), o.optBoolean("showArrivals", true), o.optBoolean("showBreakIn", true),
                o.optBoolean("showRefresh", both), o.optBoolean("showMute", both),
                o.optString("muteMode", MuteSpan.ONE_HOUR).takeIf { it in MuteSpan.MODES } ?: MuteSpan.ONE_HOUR,
                o.optString("comingTimes", COUNTDOWN).takeIf { it == CLOCK } ?: COUNTDOWN,
            )
        }
    }
}

/** How long the widget's Mute button mutes. */
object MuteSpan {
    const val ONE_HOUR = "1h"
    const val FOUR_HOURS = "4h"
    const val MORNING = "morning"
    val MODES = listOf(ONE_HOUR, FOUR_HOURS, MORNING)
    const val MORNING_HOUR = 7

    fun untilMs(mode: String, nowMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long = when (mode) {
        FOUR_HOURS -> nowMs + 4 * 3_600_000L
        MORNING -> java.util.Calendar.getInstance(zone).apply {
            timeInMillis = nowMs
            set(java.util.Calendar.HOUR_OF_DAY, MORNING_HOUR); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMs) add(java.util.Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        else -> nowMs + 3_600_000L
    }

    fun label(mode: String) = when (mode) { FOUR_HOURS -> "4 hours"; MORNING -> "until 07:00"; else -> "1 hour" }
}
