package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * d22: the research model against real figures of 14 Dec 2026: Linux samples `research/20261214-210542`, `me/20261214-210536`,
 * `reference__techs/20261214-210521`, and the owner's R&D screen about 15:30 Central (RP 213,918; slot 1 56,582.4 / 256,000).
 */
class ResearchModelTest {
    private val techs = mapOf(
        "burn_efficiency__10" to ResearchModel.Tech(256_000.0, 5.16),
        "research_tempo__8" to ResearchModel.Tech(38_400.0, 3.58),
    )
    private val burn = ResearchJob("burn_efficiency__10", 12777.982061944444, 12851.58891415492, "slow")
    private val tempo = ResearchJob("research_tempo__8", 12778.050467777777, 12782.668667777778, "slow")
    private val rp = 232196.0165889343
    private val rpRate = 2736.898248302455
    private val settled = 12779.038247910023

    private fun at(day: Double) = ResearchModel.run(listOf(burn, tempo), techs, 0.86, rp, rpRate, settled, day)

    @Test
    fun researchTimeIsOnePlusTheKnownEffects() {
        val known = (1..7).map { "research_tempo__$it" }.toSet() + "burn_efficiency__9"
        val effects = (1..8).associate { "research_tempo__$it" to -0.02 }
        assertEquals(0.86, ResearchModel.researchTime(known, effects), 1e-9)
    }

    @Test
    fun theDrawMatchesTheGameScreen() {
        // "Drawing 1,602.5 RP/h" and "346.5 RP/h" are a game day's draw / 24
        val r1 = 256_000.0 / (5.16 * 1.5 * 0.86)
        val r2 = 38_400.0 / (3.58 * 1.5 * 0.86)
        assertEquals(1602.5, r1 / 24, 0.05)
        assertEquals(346.5, r2 / 24, 0.05)
    }

    @Test
    fun barIsRpDrawnNotTimeAndBankMatchesTheScreen() {
        val day = burn.startDay + 56_582.4 / (256_000.0 / (5.16 * 1.5 * 0.86))   // when slot 1 showed 56,582.4 drawn
        val r = at(day)
        assertEquals(56_582.4 / 256_000.0, r.slots[0]!!.progress, 0.0005)        // 22 %, where the old time-based bar said about 2 %
        assertEquals(213_918.0, r.bank!!, 150.0)                                  // the screen's bank at that moment
        assertEquals(11_664.4 / 38_400.0, r.slots[1]!!.progress, 0.01)
    }

    @Test
    fun slotTwoFinishesOnTheGamesDayAndSlotOneSpeedsUpAfter() {
        val r = at(settled + 0.01)
        assertEquals(tempo.completeDay, r.slots[1]!!.doneDay!!, 0.02)             // the game's own projection for slot 2
        // the API chat's stepped replay: about game day 12784.6, far sooner than the game's 12851.6
        assertEquals(12784.6, r.slots[0]!!.doneDay!!, 0.1)
    }

    @Test
    fun anEmptyBankUsesTheGamesProjectionForWhatIsLeft() {
        // d23: real figures of 15 Dec 12:05 UTC (`me/20261215-120535`, `research/20261215-120541`): bank 0, both slots starved
        val t = mapOf(
            "radiation_tolerance__7" to ResearchModel.Tech(32_000.0, 2.99),
            "galley_efficiency__7" to ResearchModel.Tech(25_600.0, 2.99),
        )
        val rad = ResearchJob("radiation_tolerance__7", 12789.058977222223, 12798.502896750517, "slow")
        val gal = ResearchJob("galley_efficiency__7", 12790.601374166667, 12804.805091350187, "slow")
        val settledAt = 12794.0430
        val r = ResearchModel.run(listOf(rad, gal), t, 0.86, 0.0, 2737.1, settledAt, settledAt + 0.003)
        // left = days left x half the income: 4.46 x 1,368.6 = about 6,100 of 32,000 -> about 81 percent (d22 said 100)
        assertEquals(0.81, r.slots[0]!!.progress, 0.01)
        assertEquals(0.425, r.slots[1]!!.progress, 0.01)
        assertEquals(rad.completeDay, r.slots[0]!!.doneDay!!, 0.05)               // both starved until then: the game's own day
        assertTrue("slot 2 speeds up once slot 1 is done", r.slots[1]!!.doneDay!! < gal.completeDay)
        assertEquals(0.0, r.bank!!, 50.0)
    }

    @Test
    fun theIncomeThatReturnsAfterAFlareBringsTheFinishForward() {
        // d24: same starved bank as above, read during a flare (income 880); from half a day on the income is the normal 2,737
        val t = mapOf("radiation_tolerance__7" to ResearchModel.Tech(32_000.0, 2.99), "galley_efficiency__7" to ResearchModel.Tech(25_600.0, 2.99))
        val rad = ResearchJob("radiation_tolerance__7", 12789.058977222223, 12798.502896750517, "slow")
        val gal = ResearchJob("galley_efficiency__7", 12790.601374166667, 12804.805091350187, "slow")
        val settledAt = 12794.0430
        val flat = ResearchModel.run(listOf(rad, gal), t, 0.86, 0.0, 880.0, settledAt, settledAt + 0.003)
        val back = ResearchModel.run(listOf(rad, gal), t, 0.86, 0.0, 880.0, settledAt, settledAt + 0.003, rateAfter = (settledAt + 0.5) to 2737.0)
        assertTrue("normal income after the flare finishes slot 2 sooner", back.slots[1]!!.doneDay!! < flat.slots[1]!!.doneDay!!)
        assertTrue(back.slots[0]!!.doneDay!! <= flat.slots[0]!!.doneDay!!)
        // no change given = the old behaviour
        assertEquals(flat.slots[1]!!.doneDay!!, ResearchModel.run(listOf(rad, gal), t, 0.86, 0.0, 880.0, settledAt, settledAt + 0.003, rateAfter = null).slots[1]!!.doneDay!!, 1e-9)
    }

    @Test
    fun theInverseOfTheGamesDaysLeftRule() {
        assertEquals(500.0, ResearchModel.remainingFromProjection(5.0, 100.0, 0.0, 200.0)!!, 1e-9)   // income covers the draw
        assertEquals(500.0, ResearchModel.remainingFromProjection(5.0, 100.0, 1000.0, 50.0)!!, 1e-9) // bank lasts 20 days
        assertEquals(100.0 * 2 + 3 * 50.0, ResearchModel.remainingFromProjection(5.0, 100.0, 100.0, 50.0)!!, 1e-9) // dry after 2
        assertNull(ResearchModel.remainingFromProjection(Double.NaN, 100.0, 0.0, 50.0))
    }

    @Test
    fun withoutABankItStillDrawsTheBarByRp() {
        val r = ResearchModel.run(listOf(burn, null), techs, 0.86, null, null, null, 12779.453)
        assertNull(r.bank)
        assertEquals(0.221, r.slots[0]!!.progress, 0.002)
        assertNull(r.slots[1])
    }

    @Test
    fun unknownTechsAndInvestigationsAreLeftToTheGamesFigures() {
        val inv = ResearchJob("investigation:1", 12779.0, 12780.0, "")
        val r = ResearchModel.run(listOf(inv, ResearchJob("mystery", 12779.0, 12790.0, "normal")), techs, 0.86, rp, rpRate, settled, 12779.5)
        assertNull(r.slots[0]); assertNull(r.slots[1])
        assertNotNull(r.bank)
        assertEquals(rp + rpRate * (12779.5 - settled), r.bank!!, 1.0)   // no jobs modelled: plain income
    }
}
