package local.solwatch.app.watch

/**
 * d22: research progress, RP bank and finish times the way the game works them out (API chat answer
 * `2026-12-14-answer-research-progress.md`, read from the game's client code; checked there against the screen).
 *
 * - A job's draw a game day = its RP total / its length; length = tech `days` x pace days (rush 0.5, normal 1, slow 1.5)
 *   x researchTime (1 + the `researchTime` effects of the techs we know, 0.86 on 14 Dec).
 * - The bar is RP drawn / RP total, not time. The API gives no "drawn": it is rebuilt as draw x (day - startDay).
 * - The bank (`/me` `rp` at `settledDay`) gains `rpRate` a game day and pays both jobs' draws. When it is empty each job
 *   gets only its share of the income. A slow job gives 25 percent of its cost back when it finishes.
 * - The game's own `completeDay` assumes both slots keep splitting the bank for good, so it runs long and moves between reads.
 *   This model steps forward instead: when one job finishes, the other gets the whole bank and income.
 * Rush is NOT RUN (no sample): its total is taken as 2 x cost.
 */
object ResearchModel {
    private const val STEP = 0.01          // game days (36 s of real time): finish times are good to about a minute
    private const val HORIZON = 3000.0     // game days; a job that would take longer is shown with no finish time

    data class Tech(val cost: Double, val days: Double)

    /** One slot as the cards show it: [progress] 0..1, [doneDay] the finish in game days (null = beyond the horizon). */
    data class Slot(val progress: Double, val doneDay: Double?)

    /** [bank] = RP now, after the draws (null when `/me` gave no bank). Slots in the order given (null = idle or not modelled). */
    data class Result(val bank: Double?, val slots: List<Slot?>)

    fun paceDays(pace: String): Double = when (pace) { "slow" -> 1.5; "rush" -> 0.5; else -> 1.0 }
    private fun paceTotal(pace: String): Double = if (pace == "rush") 2.0 else 1.0

    /** 1 + the sum of the `researchTime` effects of the techs we know (each Research tempo level is -0.02). */
    fun researchTime(known: Set<String>, effects: Map<String, Double>): Double =
        (1.0 + known.sumOf { effects[it] ?: 0.0 }).coerceAtLeast(0.05)

    /**
     * d23: the inverse of the game's days-left rule (`Q3`, API chat 14 Dec): with this slot's bank share [p], income share [i],
     * draw [r] and [daysLeft] from its `completeDay`, the RP the job still needs. Null when the projection cannot be used.
     */
    fun remainingFromProjection(daysLeft: Double, r: Double, p: Double, i: Double): Double? {
        if (daysLeft.isNaN() || daysLeft.isInfinite() || daysLeft < 0 || r <= 0) return null
        if (i >= r) return daysLeft * r
        val dry = p / (r - i)                       // when this slot's share of the bank runs out
        return if (daysLeft <= dry) daysLeft * r else r * dry + (daysLeft - dry) * maxOf(i, 0.0)
    }

    private class Job(val total: Double, val rate: Double, var drawn: Double, val refund: Double, var doneDay: Double?)

    /**
     * [jobs] the slots from `/research` (investigations and unknown techs give a null slot: the caller keeps the game's own figures).
     * [rp], [rpRate], [settledDay] from `/me`; [nowDay] the game day now.
     */
    fun run(
        jobs: List<ResearchJob?>, techs: Map<String, Tech>, rt: Double,
        rp: Double?, rpRate: Double?, settledDay: Double?, nowDay: Double,
        /** d24: from this game day on the income is this rate (a solar flare ends and the normal income returns); null = unchanged. */
        rateAfter: Pair<Double, Double>? = null,
    ): Result {
        val model = jobs.map { j ->
            val t = j?.let { techs[it.techId] }
            if (j == null || t == null || j.techId.startsWith("investigation") || j.startDay.isNaN() || t.cost <= 0 || t.days <= 0) null
            else {
                val total = t.cost * paceTotal(j.pace)
                val rate = total / (t.days * paceDays(j.pace) * rt)
                Triple(j, total, rate)
            }
        }
        val haveBank = rp != null && rpRate != null && settledDay != null && !settledDay.isNaN()
        if (!haveBank) {
            // no bank: progress by full-rate draw, finish when that draw completes
            return Result(null, model.map { m ->
                m?.let { (j, total, rate) -> Slot(((rate * (nowDay - j.startDay)) / total).coerceIn(0.0, 1.0), j.startDay + total / rate) }
            })
        }
        val start = minOf(settledDay!!, nowDay)
        // d23: what each job still needs, from the game's own days-left projection at read time (it knows the real draws so far,
        // also after the bank ran dry); the full-rate formula is only the fallback. Bank and income split over the busy slots.
        val busy = jobs.count { it != null }.coerceAtLeast(1)
        val bankShare = maxOf(rp!!, 0.0) / busy
        val incomeShare = rpRate!! / busy
        val live = model.map { m ->
            m?.let { (j, total, rate) ->
                val left = remainingFromProjection(j.completeDay - settledDay, rate, bankShare, incomeShare)
                val drawn = (if (left != null) total - left else rate * (start - j.startDay)).coerceIn(0.0, total)
                Job(total, rate, drawn, if (j.pace == "slow") 0.25 * total else 0.0, if (drawn >= total) j.startDay + total / rate else null)
            }
        }
        var bank = rp!!
        val income = rpRate!!
        var day = start
        var bankNow: Double? = if (start >= nowDay) bank else null
        val drawnNow = DoubleArray(live.size) { live[it]?.drawn ?: 0.0 }
        while (day < nowDay + HORIZON) {
            val active = live.filterNotNull().filter { it.doneDay == null }
            if (active.isEmpty() && bankNow != null) break
            val dt = if (bankNow == null) minOf(STEP, nowDay - day).coerceAtLeast(1e-9) else if (day < nowDay + 50.0) STEP else STEP * 10
            val need = active.sumOf { minOf(it.rate * dt, it.total - it.drawn) }
            val available = bank + (if (rateAfter != null && day >= rateAfter.first) rateAfter.second else income) * dt
            if (available >= need) {
                for (a in active) a.drawn += minOf(a.rate * dt, a.total - a.drawn)
                bank = available - need
            } else {
                // starved: what there is goes to the jobs in equal shares (the game gives each its share of the income)
                val share = maxOf(available, 0.0) / active.size
                var used = 0.0
                for (a in active) { val d = minOf(share, a.total - a.drawn); a.drawn += d; used += d }
                bank = available - used
            }
            day += dt
            for (a in active) if (a.drawn >= a.total - 1e-6) { a.doneDay = day; bank += a.refund }
            if (bankNow == null && day >= nowDay - 1e-9) {
                bankNow = bank
                for (i in live.indices) drawnNow[i] = live[i]?.drawn ?: 0.0
            }
        }
        return Result(bankNow ?: bank, live.mapIndexed { i, j -> j?.let { Slot((drawnNow[i] / it.total).coerceIn(0.0, 1.0), it.doneDay) } })
    }
}
