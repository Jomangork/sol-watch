package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** d38: the Factions table (labels, next rank, predicted gain, symbols, reset line, remembered open lines). */
class D61Test {
    @Test fun labelsFollowTheStandingBands() {
        assertEquals("Hostile", StandingRank.label(-80.0))
        assertEquals("Hostile", StandingRank.label(-50.0))
        assertEquals("Unfriendly", StandingRank.label(-49.99))
        assertEquals("Unfriendly", StandingRank.label(-10.0))
        assertEquals("Neutral", StandingRank.label(-9.99))
        assertEquals("Neutral", StandingRank.label(-6.0))
        assertEquals("Neutral", StandingRank.label(0.0))
        assertEquals("Friendly", StandingRank.label(10.0))
        assertEquals("Friendly", StandingRank.label(49.9))
        assertEquals("Trusted", StandingRank.label(50.0))
    }

    @Test fun nextStepForFactionsSaysAbout() {
        assertEquals("about 3 to Trusted", StandingRank.nextStep("wsa", 47.0))
        assertEquals("about 4 to Trusted", StandingRank.nextStep("wsa", 46.2)) // rounded up
        assertEquals("about 10 to Neutral", StandingRank.nextStep("wsa", -20.0))
        assertEquals("about 10 to Friendly", StandingRank.nextStep("wsa", 0.0))
        assertEquals("about 20 to Unfriendly", StandingRank.nextStep("wsa", -70.0))
        assertNull(StandingRank.nextStep("wsa", 50.0))
        assertNull(StandingRank.nextStep("wsa", 97.0))
    }

    @Test fun nextStepForUegUsesTheTierLadder() {
        assertEquals("10.0 to Trusted", StandingRank.nextStep("ueg", 0.0))
        assertEquals("6.6 to Partner", StandingRank.nextStep("ueg", 18.4))
        assertEquals("25.0 to Ally", StandingRank.nextStep("ueg", 25.0))
        assertEquals("1.0 to Guardian", StandingRank.nextStep("ueg", 74.0))
        assertNull(StandingRank.nextStep("ueg", 75.0))
    }

    @Test fun gainFactorIsOneAtOrBelowZeroThenFalls() {
        assertEquals(1.0, StandingRank.gainFactor(-30.0), 0.0)
        assertEquals(1.0, StandingRank.gainFactor(0.0), 0.0)
        assertEquals(0.5, StandingRank.gainFactor(60.0), 1e-9)
        assertEquals(0.25, StandingRank.gainFactor(90.0), 1e-9)
        assertEquals(0.0, StandingRank.gainFactor(130.0), 0.0)
    }

    @Test fun leftLineHasTheGuessOnlyWhenKnown() {
        assertEquals("2.0 left today, about +1.0", StandingRank.leftLine("wsa", 2.0, 60.0))
        assertEquals("maxed today", StandingRank.leftLine("wsa", 0.0, 60.0))
        assertEquals("3.9 left today", StandingRank.leftLine("ueg", 3.92, 20.0)) // UEG: no prediction
        assertNull(StandingRank.leftLine("wsa", null, 60.0))
        assertNull(StandingRank.predictedGain("wsa", null, 10.0))
    }

    @Test fun usedTextNeedsAUsableRead() {
        assertEquals("2.6/5.5", StandingRank.usedText("wsa", mapOf("wsa" to 2.6)))
        assertEquals("0.0/5.5", StandingRank.usedText("wsa", emptyMap()))
        assertEquals("3.9/3.9", StandingRank.usedText("ueg", mapOf("ueg" to 3.92)))
        assertNull(StandingRank.usedText("wsa", mapOf("wsa" to 6.5))) // over the cap
        assertNull(StandingRank.usedText("wsa", null))
    }

    @Test fun symbolsAreCappedAtThree() {
        assertEquals("", StandingRank.symbols(emptyList()))
        assertEquals("◆◆♁", StandingRank.symbols(listOf("◆", "◆", "♁")))
        assertEquals("◆◆♁+2", StandingRank.symbols(listOf("◆", "◆", "♁", "⚙", "⚙")))
    }

    @Test fun resetLineNamesTheDay() {
        assertEquals("Standing resets today 4:02 AM (in 5 h)", StandingRank.resetLine(0, "4:02 AM", "in 5 h"))
        assertEquals("Standing resets tomorrow 4:02 AM (in 17 h)", StandingRank.resetLine(1, "4:02 AM", "in 17 h"))
        assertTrue(StandingRank.resetLine(3, "4:02 AM", "in 3 d").startsWith("Standing resets 4:02 AM"))
    }

    @Test fun openSetRoundTrips() {
        assertEquals(emptySet<String>(), StandingRank.parseOpen(null))
        assertEquals(emptySet<String>(), StandingRank.parseOpen(""))
        val ids = setOf("wsa", "ueg", "mars_republic")
        assertEquals(ids, StandingRank.parseOpen(StandingRank.openText(ids)))
    }
}
