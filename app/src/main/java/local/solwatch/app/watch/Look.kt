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
data class WidgetSettings(val items: Int = 3, val showLogo: Boolean = true) {
    fun toJson(): String = JSONObject().put("items", items).put("showLogo", showLogo).toString()

    companion object {
        const val MIN_ITEMS = 2
        const val MAX_ITEMS = 5
        fun fromJson(json: String?): WidgetSettings {
            val o = runCatching { JSONObject(json ?: return WidgetSettings()) }.getOrNull() ?: return WidgetSettings()
            return WidgetSettings(o.optInt("items", 3).coerceIn(MIN_ITEMS, MAX_ITEMS), o.optBoolean("showLogo", true))
        }
    }
}
