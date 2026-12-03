package local.solwatch.app.watch

import org.json.JSONObject

/**
 * The power and food figures the app works out for itself from the game's published rules (the game gives no made / drawn / net
 * in its API). Shared by the plan, the self-sustained check and, in the dev build, the snapshot readings. Pure logic: no Android classes.
 */
object PowerRules {
    const val FISSION_MW = 10.0
    const val FUSION_MW = 50.0
    const val FUEL_T_PER_LEVEL_DAY = 0.01
    const val MW_PER_PERSON = 0.01
    const val MW_MINE = 2.0
    const val MW_REFINERY = 5.0
    const val MW_FACTORY = 3.0

    /**
     * Food counted per person including children: 1.05 kg a person a game day at most places, 0.67 at Tros where Ganymede supplies the water
     * (the advisor's reading of the game's own figures, 2026-12-01; the old 0.926 was neither).
     */
    const val KG_PER_PERSON_GAME_DAY = 1.05
    const val KG_PER_PERSON_TROS = 0.67
    const val TROS_ID = "ganymede/tros"
    fun kgPerPerson(placeId: String?): Double = if (placeId == TROS_ID) KG_PER_PERSON_TROS else KG_PER_PERSON_GAME_DAY

    /** A mass driver keeps drawing power for its last shot: tonnes x 0.4 / 24 MW (1,000 t is 16.7 MW). Not aged, not decayed. */
    fun driverMw(lastLaunchT: Double): Double = lastLaunchT * 0.4 / 24.0

    class PowerCard(val made: Double, val drawn: Double, val people: Double, val mines: Double, val refineries: Double, val factories: Double, val pausedLevels: Int) {
        val net: Double get() = made - drawn
    }

    /** Made = built fission and fusion levels; drawn = people plus unpaused built site levels. Solar, nights and station modules are not counted. */
    fun powerCard(plants: List<JSONObject>, sites: List<JSONObject>, people: Double): PowerCard {
        var made = 0.0
        for (p in plants) made += p.optInt("level", 0) * when (p.optString("kind")) { "fission" -> FISSION_MW; "fusion" -> FUSION_MW; else -> 0.0 }
        var mines = 0.0; var refs = 0.0; var facs = 0.0; var paused = 0
        for (s in sites) {
            val lvl = s.optInt("level", 0)
            if (s.optBoolean("paused", false) || (s.has("rateCap") && s.optDouble("rateCap", 1.0) <= 0.0)) { paused += lvl; continue }
            when (s.optString("kind")) { "mine" -> mines += lvl * MW_MINE; "refinery" -> refs += lvl * MW_REFINERY; "factory" -> facs += lvl * MW_FACTORY }
        }
        val ppl = people * MW_PER_PERSON
        return PowerCard(made, ppl + mines + refs + facs, ppl, mines, refs, facs, paused)
    }
}
