package local.solwatch.app.watch

import java.util.Locale

/* Superseded in 0.1.6+ by KitPlanner (kits, real weights, tonnage). Kept for now: nothing in the app uses it any more. */
/** The numbers the player chooses for a start-up pack: planned buildings, crew landed, and the upkeep buffer in real days (1 to 5). */
data class PackSettings(val buildings: Int = 4, val crew: Int = 6, val bufferDays: Int = 2) {
    fun clamped() = PackSettings(buildings.coerceIn(1, 40), crew.coerceIn(0, 500), bufferDays.coerceIn(1, 5))

    /** Saved as one short text, e.g. "4,6,2". */
    fun encode() = "$buildings,$crew,$bufferDays"

    companion object {
        fun decode(s: String?): PackSettings {
            val p = s?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: return PackSettings()
            return if (p.size == 3) PackSettings(p[0], p[1], p[2]).clamped() else PackSettings()
        }
    }
}

data class PackLine(val label: String, val amount: String, val note: String = "")

/**
 * Start-up pack advice: how much kit and goods to bring to begin building and basic operations. It only shows numbers; the
 * player decides what to compare them with (no automatic comparison with a chosen stock).
 *  - Kit: each building takes 8 structures, 4 power units, 2 avionics (glossary and game build cards; a liquid refinery also
 *    needs 5 t catalyst packs, a power plant has its own kit: not counted here).
 *  - Organic supplies: crew eat about 1.05 kg a person a game day (children count too) (glossary); a game day is 1/24 of a real day.
 *  - Mechanical supplies: the place's current upkeep a game day (from the flows) times the buffer; unknown before the first sites.
 */
object StartupPack {
    const val KG_PER_PERSON_GAME_DAY = PowerRules.KG_PER_PERSON_GAME_DAY
    const val GAME_DAYS_PER_REAL_DAY = 24.0

    fun lines(s: PackSettings, upkeepPerGameDay: Double?): List<PackLine> {
        val p = s.clamped()
        val gameDays = p.bufferDays * GAME_DAYS_PER_REAL_DAY
        val organic = p.crew * KG_PER_PERSON_GAME_DAY / 1000.0 * gameDays
        return listOf(
            PackLine("Structures", t(8.0 * p.buildings), "8 for each of ${p.buildings} buildings"),
            PackLine("Power units", t(4.0 * p.buildings), "4 for each building"),
            PackLine("Avionics", t(2.0 * p.buildings), "2 for each building"),
            PackLine(
                "Organic supplies", t(organic),
                "${p.crew} crew for ${p.bufferDays} real days (1.05 kg a person a game day (children count too))",
            ),
            PackLine(
                "Mechanical supplies",
                if (upkeepPerGameDay == null) "after the first sites" else t(upkeepPerGameDay * gameDays),
                if (upkeepPerGameDay == null) "upkeep is known once sites run here" else "today's upkeep ${t(upkeepPerGameDay)} a game day for ${p.bufferDays} real days",
            ),
        )
    }

    private fun t(x: Double) = (if (x >= 100) String.format(Locale.ROOT, "%,.0f", x) else String.format(Locale.ROOT, "%,.1f", x).removeSuffix(".0")) + " t"
}
