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
        Accent("orange", "Orange", 0xFF9A3C),
        Accent("mint", "Mint", 0x69DB9B),
    )
    /** 0.6.0: Standard for anyone who never chose a colour (it was Gold up to 0.5.0). A saved choice is kept. */
    const val DEFAULT = "standard"
    /** 0.5.1d4: the id of the colour the user typed in; its value is [LookSettings.customRgb]. */
    const val CUSTOM = "custom"
    const val CUSTOM_START = 0xFF8800
    fun byId(id: String?): Accent = all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT }

    /** "FF8800", "#ff8800" or "f80" (three digits) as 0xRRGGBB; null when it is not a colour. */
    fun parseHex(text: String?): Int? {
        val t = text.orEmpty().trim().removePrefix("#").lowercase()
        val full = when (t.length) {
            3 -> t.map { "$it$it" }.joinToString("")
            6 -> t
            else -> return null
        }
        if (!full.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return full.toInt(16)
    }

    /** How light a colour looks, 0 (black) to 1 (white): a plain weighted mix of red, green and blue. */
    fun lightness(rgb: Int): Double = (0.2126 * ((rgb shr 16) and 255) + 0.7152 * ((rgb shr 8) and 255) + 0.0722 * (rgb and 255)) / 255.0

    const val MIN_LIGHT = 0.42
    const val MAX_LIGHT = 0.88

    /** A typed colour kept readable: too dark is lightened and too bright is darkened until it sits in [MIN_LIGHT]..[MAX_LIGHT]. */
    fun readable(rgb: Int): Int {
        var c = rgb and 0xFFFFFF
        var n = 0
        while (lightness(c) < MIN_LIGHT && n++ < 40) c = blend(c, 0xFFFFFF, 0.08)
        while (lightness(c) > MAX_LIGHT && n++ < 80) c = blend(c, 0x000000, 0.08)
        return c
    }

    private fun blend(a: Int, b: Int, t: Double): Int {
        fun ch(shift: Int): Int {
            val x = (a shr shift) and 255
            val y = (b shr shift) and 255
            return (x + (y - x) * t).toInt().coerceIn(0, 255)
        }
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    fun hex(rgb: Int): String = "%06X".format(java.util.Locale.ROOT, rgb and 0xFFFFFF)
}

/** What the user picked on the Look page. Unknown or missing values fall back to Dark, Standard, phone clock. */
data class LookSettings(
    val mode: ThemeMode = ThemeMode.DARK,
    val accent: String = Accents.DEFAULT,
    val clock: ClockMode = ClockMode.PHONE,
    /** 0.5.1d4: the colour used when [accent] is [Accents.CUSTOM] (0xRRGGBB). */
    val customRgb: Int = Accents.CUSTOM_START,
) {
    /** The accent colour in use (0xRRGGBB), whether it is a named one or the typed-in one. */
    val accentRgb: Int get() = if (accent == Accents.CUSTOM) Accents.readable(customRgb) else Accents.byId(accent).rgb
    val accentLabel: String get() = if (accent == Accents.CUSTOM) "Custom #${Accents.hex(customRgb)}" else Accents.byId(accent).label

    fun toJson(): String = JSONObject().put("mode", mode.name).put("accent", accent).put("clock", clock.name).put("custom", customRgb).toString()

    companion object {
        fun fromJson(json: String?): LookSettings {
            val o = runCatching { JSONObject(json ?: return LookSettings()) }.getOrNull() ?: return LookSettings()
            return LookSettings(
                mode = ThemeMode.values().firstOrNull { it.name == o.optString("mode") } ?: ThemeMode.DARK,
                accent = if (o.optString("accent") == Accents.CUSTOM) Accents.CUSTOM else Accents.byId(o.optString("accent")).id,
                clock = ClockMode.values().firstOrNull { it.name == o.optString("clock") } ?: ClockMode.PHONE,
                customRgb = o.optInt("custom", Accents.CUSTOM_START) and 0xFFFFFF,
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
