package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** d31: UEG tax rate, the tax cut agreement alerts, the ledger summary and the score of the day. */
class D50Test {
    private val clock = GameClock(1790724770179L, 10957.5, 24.0) // the live clock, 7 Dec 2026
    private val endDay = 12636.617935277778                      // agreement 45, from the 7 Dec /factions sample
    private val factions = """{"agreements":[{"id":45,"kind":"ueg_tax","with":{"party":"ueg","id":"ueg","name":"the UEG"},"weGive":false,
        "amount":0,"startDay":12606.617935277778,"endDay":$endDay,"days":30,"paidDays":0},{"id":7,"kind":"pact","endDay":13000}]}"""

    @Test fun taxRateMatchesTheGame() {
        assertEquals(0.05, UegTax.base(300.0), 1e-9)
        assertEquals(0.15, UegTax.base(1250.0), 1e-9)
        assertEquals(0.5, UegTax.base(27_068.0), 1e-9)
        assertEquals(0.375, UegTax.salesRate(27_068.0, "guardian", 90.9, false), 1e-9) // PROVEN on /industry, 7 Dec
        assertEquals(0.1875, UegTax.salesRate(27_068.0, "guardian", 90.9, true), 1e-9) // PROVEN after the deal, 16:41 UTC
        assertEquals(0.375, UegTax.spaceRate(27_068.0, "guardian", 90.9), 1e-9)
        assertEquals(0.4, UegTax.salesRate(27_068.0, null, 55.0, false), 1e-9)         // no tier: Ally by standing
        assertEquals("37.5%", UegTax.pct(0.375))
        assertEquals("18.75%", UegTax.pct(0.1875))
        assertEquals("50%", UegTax.pct(0.5))
    }

    @Test fun agreementEndFromFactions() {
        assertEquals(endDay, TaxDeal.endDay(factions)!!, 1e-9)
        assertNull(TaxDeal.endDay("""{"agreements":[]}"""))
        val list = Agreements.parse(factions)
        assertEquals(listOf("UEG tax cut", "Non-aggression pact"), list.map { it.label })
        val end = clock.realMsFor(endDay)
        val v = TaxDeal.parse(TaxDeal.json(end))!!
        assertTrue(v.running(end - 1))
        assertTrue(v.lapsedRecently(end + 3_600_000L))
        assertFalse(v.lapsedRecently(end + 25 * 3_600_000L))
    }

    private fun tax(end: Double) = listOf(Agreement("ueg_tax", "ueg", "the UEG", false, end))

    @Test fun warnings24_12_6_1ThenEnded() {
        val w = AgreementWatcher()
        val end = clock.realMsFor(endDay)
        val h = 3_600_000L
        assertTrue(w.update(tax(endDay), clock, end - 30 * h).isEmpty())
        assertEquals(end - 24 * h + 30_000L, w.nextDueMs(end - 30 * h))
        assertEquals(listOf("ueg_tax_cut_ending"), w.update(tax(endDay), clock, end - 23 * h).map { it.kind })
        assertTrue(w.update(tax(endDay), clock, end - 22 * h).isEmpty())
        // the phone slept through 12 and 6: one warning for the latest mark, not three
        val late = w.update(tax(endDay), clock, end - 5 * h)
        assertEquals(listOf("UEG tax cut ends in 6 hours"), late.map { it.title })
        // survives a restart; the agreement leaves the list once it is over
        val r = AgreementWatcher.restore(w.snapshotJson())
        assertEquals(listOf("UEG tax cut ends in 1 hour"), r.update(emptyList(), clock, end - h / 2).map { it.title })
        val ended = r.update(emptyList(), clock, end + 60_000L)
        assertEquals(listOf("ueg_tax_cut_ended"), ended.map { it.kind })
        assertTrue(ended[0].text.contains("Empire › Diplomacy"))
        assertTrue(r.update(emptyList(), clock, end + 8 * h).isEmpty()) // no 8-hour alert (the owner)
        assertEquals(end, r.taxEndMs)
    }

    @Test fun renewalMovesTheEnd() {
        val w = AgreementWatcher()
        val end = clock.realMsFor(endDay)
        val h = 3_600_000L
        w.update(tax(endDay), clock, end - 2 * h)                       // first seen with 2 h left: no catch-up warnings
        assertTrue(w.update(tax(endDay + 60), clock, end - h).isEmpty()) // renewed 60 game days: 2.5 real days left
        assertEquals(clock.realMsFor(endDay + 60), w.taxEndMs)
        assertTrue(w.update(emptyList(), clock, end + h).isEmpty())       // the old end passes quietly
        val newEnd = clock.realMsFor(endDay + 60)
        assertEquals(listOf("ueg_tax_cut_ending"), w.update(emptyList(), clock, newEnd - 23 * h).map { it.kind })
    }

    @Test fun otherAgreementsNameTheirSide() {
        val w = AgreementWatcher()
        val pass = listOf(Agreement("passage", "ueg", "the UEG", false, endDay))
        val end = clock.realMsFor(endDay)
        w.update(pass, clock, end - 30 * 3_600_000L)
        val a = w.update(pass, clock, end - 23 * 3_600_000L)
        assertEquals("agreement_ending", a[0].kind)
        assertEquals("Free passage with the UEG ends in 24 hours", a[0].title)
        assertNull(w.taxEndMs)
    }

    @Test fun oldEndsStayQuiet() {
        val w = AgreementWatcher()
        assertTrue(w.update(tax(endDay), clock, clock.realMsFor(endDay) + 30 * 3_600_000L).isEmpty()) // the phone was off for over a day
    }

    @Test fun incomeRateLines() {
        val body = """{"industry":{"salesRate":1397.3,"salesTaxRate":262.0,"upkeepRate":60.0}}"""
        val v = MoneyRates.parse(MoneyRates.json(body, 5L))!!
        val lines = v.lines(1059.1)
        assertEquals(listOf("Sales", "UEG tax on sales", "Upkeep", "Other"), lines.map { it.first })
        assertEquals(1059.1, lines.sumOf { it.second }, 1e-9) // always adds up to the income rate
        assertEquals(-16.2, lines.last().second, 1e-6)
    }

    @Test fun ledgerAveragesTheLastFullDays() {
        val body = """{"categories":["sales","ueg_tax","construction","loans"],"days":[100,101,102,103],
            "amounts":[[10,-1,0,0],[20,-2,-30,0],[40,-4,0,0],[999,-99,0,0]]}"""
        // game day 103.5: day 103 is not over yet, so the last two full days are 101 and 102
        val v = Ledger.parse(Ledger.summarize(body, 103.5, 5L, span = 2))!!
        assertEquals(2, v.days)
        assertEquals(listOf("Sales"), v.moneyIn.map { it.label })
        assertEquals(30.0, v.moneyIn[0].perDay, 1e-9)
        assertEquals(listOf("Construction", "UEG tax"), v.moneyOut.map { it.label })
        assertEquals(30.0 - 15.0 - 3.0, v.net, 1e-9)
        assertTrue(v.lines.none { it.id == "loans" }) // nothing in it: left out
    }

    @Test fun scoreOfTheDay() {
        val z = ZoneOffset.UTC
        val morning = java.time.LocalDate.of(2026, 12, 7).atTime(11, 0).atZone(z).toInstant().toEpochMilli()
        val s1 = ScoreDay.next(null, 26_778, morning + 300_000, z)
        val s2 = ScoreDay.next(s1, 27_068, morning + 16 * 3_600_000L, z)
        assertEquals(26_778L, ScoreDay.base(s2, morning + 17 * 3_600_000L, z))
        assertNull(ScoreDay.base(s2, morning + 25 * 3_600_000L, z)) // the next day has no baseline yet
        val s3 = ScoreDay.next(s2, 27_100, morning + 25 * 3_600_000L, z)
        assertEquals(27_100L, ScoreDay.base(s3, morning + 25 * 3_600_000L, z))
    }

    @Test fun meGivesScoreAndTier() {
        val m = GlanceParse.me("""{"id":22,"name":"Joman-Nomos Conglomerate","score":27088,"money":216204.7,"uegStanding":90.94,"uegTier":"guardian"}""")!!
        assertEquals(27_088L, m.score)
        assertEquals("guardian", m.uegTier)
        assertEquals(90.94, m.uegStanding!!, 1e-9)
    }
}
