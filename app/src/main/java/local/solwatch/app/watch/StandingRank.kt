package local.solwatch.app.watch

import java.math.BigDecimal
import java.math.RoundingMode

/*
 * d38: the Factions table, one tappable line per faction. Pure logic for its texts (no screen code).
 * PROVEN: UEG tier steps (10 / 25 / 50 / 75) and the Trusted line at +50. The other standing labels (Hostile ... Friendly) and the
 * "gain = left x (1 - standing/120)" guess are NOT proven (the gain was seen at 50 and 90; the negative side is inferred from logs),
 * so those texts always say "about".
 */
object StandingRank {
    /** Standing words for the non-UEG factions: the label starts at the number. */
    private val LABELS = listOf(Double.NEGATIVE_INFINITY to "Hostile", -49.99 to "Unfriendly", -9.99 to "Neutral", 10.0 to "Friendly", 50.0 to "Trusted")

    /** The game's own UEG tier ladder (uegTier): none below 10, then these. */
    private val UEG_LADDER = listOf(10.0 to "Trusted", 25.0 to "Partner", 50.0 to "Ally", 75.0 to "Guardian")

    fun label(standing: Double): String = LABELS.last { standing >= it.first }.second

    /** "6.6 to Partner" (UEG, proven), "about 12 to Friendly" (others). Null at the top (Trusted and above; Guardian for UEG). */
    fun nextStep(id: String, standing: Double): String? {
        if (id == StandingPace.UEG_ID) {
            val next = UEG_LADDER.firstOrNull { it.first > standing } ?: return null
            return "${tenths(next.first - standing)} to ${next.second}"
        }
        val next = LABELS.firstOrNull { it.first > standing } ?: return null
        val need = Math.ceil(next.first - standing - 0.011).toInt().coerceAtLeast(1)
        return "about $need to ${next.second}"
    }

    /** The share of the raw allowance that really lands as standing: 1.0 at or below 0, then falling to 0 at 120. */
    fun gainFactor(standing: Double): Double = if (standing <= 0.0) 1.0 else (1.0 - standing / 120.0).coerceAtLeast(0.0)

    /** The predicted real gain for the raw allowance still left, or null for UEG (its 0-100 scale is not covered) or an unknown read. */
    fun predictedGain(id: String, rawLeft: Double?, standing: Double): Double? =
        if (id == StandingPace.UEG_ID || rawLeft == null) null else rawLeft * gainFactor(standing)

    /** "2.9 left today, about +2.6" / "maxed today"; null when the read is unknown. */
    fun leftLine(id: String, rawLeft: Double?, standing: Double): String? {
        val base = StandingPace.leftText(rawLeft) ?: return null
        if (StandingPace.isMaxed(rawLeft)) return base
        val gain = predictedGain(id, rawLeft, standing) ?: return base
        return base + ", about +" + tenths(gain)
    }

    /** d40: the short text on an open faction's header row: "5.6 left · ≈ +1.1 pts", "5.6 left" (UEG), "maxed today"; null when unknown. */
    fun leftHead(id: String, rawLeft: Double?, standing: Double): String? {
        if (rawLeft == null) return null
        if (StandingPace.isMaxed(rawLeft)) return "maxed today"
        val gain = predictedGain(id, rawLeft, standing) ?: return tenths(rawLeft) + " left"
        return tenths(rawLeft) + " left · ≈ +" + tenths(gain) + " pts"
    }

    /** d46: the short text on a CLOSED faction row: "3.9 left" or "maxed today" (one number only: what is left); null when unknown. */
    fun leftShort(rawLeft: Double?): String? = when {
        rawLeft == null -> null
        StandingPace.isMaxed(rawLeft) -> "maxed today"
        else -> tenths(rawLeft) + " left"
    }

    /** d40: the legend for [leftHead]. */
    const val HEAD_NOTE = "Left: contract standing you can still earn today. ≈ +N pts: about how many standing points that would add."

    /** d40: the standing word and, when a share rank applies, that too: "Trusted · ✦ Paragon"; just the rank otherwise. */
    fun rankLine(id: String, rank: String, mark: String, standing: Double): String {
        val star = if (mark.isNotEmpty()) "$mark " else ""
        val shareRank = rank == "Paragon" || rank == "Partner"
        return if (id != StandingPace.UEG_ID && shareRank) label(standing) + " · " + star + rank else star + rank
    }


    /**
     * d32: what is still missing for the two share ranks, only from Trusted (50) up and not for UEG: "Partner: 48 more standing + 1 share ·
     * Paragon: 63 more standing + 1,000 shares". Partner needs 75 standing and 1 share, Paragon 90 and 1,000 shares (rules in Dash.rank).
     * A rank already held is left out; null when both are held or the standing is below 50.
     */
    fun shareSteps(id: String, standing: Double, shares: Int): String? {
        if (id == StandingPace.UEG_ID || standing < 50.0) return null
        fun need(name: String, atStanding: Double, atShares: Int): String? {
            val parts = mutableListOf<String>()
            if (standing < atStanding) parts += Math.ceil(atStanding - standing - 0.011).toInt().coerceAtLeast(1).toString() + " more"
            if (shares < atShares) { val n = atShares - shares; parts += java.text.NumberFormat.getIntegerInstance(java.util.Locale.US).format(n) + if (n == 1) " share" else " shares" }
            return if (parts.isEmpty()) null else "$name: " + parts.joinToString(" + ")
        }
        return listOfNotNull(need("Partner", 75.0, 1), need("Paragon", 90.0, 1000)).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** "2.6/5.6": the raw allowance used today over the cap; null when the read is unusable (missing, stale or over the cap). */
    fun usedText(id: String, used: Map<String, Double>?): String? {
        if (StandingPace.left(id, used) == null) return null
        return tenths(used?.get(id) ?: 0.0) + "/" + tenths(StandingPace.cap(id))
    }

    /** One symbol per project (given in order), at most three, the rest as "+N": "◆◆♁+2". */
    fun symbols(marks: List<String>): String =
        if (marks.size <= 3) marks.joinToString("") else marks.take(3).joinToString("") + "+" + (marks.size - 3)

    /** "Standing resets tomorrow 4:02 AM (in 17 h)"; the day word is "today" or "tomorrow" (empty further out). */
    fun resetLine(dayDistance: Int, timeText: String, awayText: String): String {
        val day = when (dayDistance) { 0 -> "today "; 1 -> "tomorrow "; else -> "" }
        return "Standing resets $day$timeText ($awayText)"
    }

    private const val OPEN_KEY_SEPARATOR = ","

    /** The saved set of open faction ids (a comma list), empty when nothing is saved. */
    fun parseOpen(text: String?): Set<String> = text.orEmpty().split(OPEN_KEY_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun openText(ids: Set<String>): String = ids.sorted().joinToString(OPEN_KEY_SEPARATOR)

    const val OPEN_STATE = "standing_open"

    /** One decimal, rounded half up on the written value (5.55 shows 5.6). */
    fun tenths(v: Double): String = BigDecimal(java.lang.Double.toString(v)).setScale(1, RoundingMode.HALF_UP).toPlainString()
}
