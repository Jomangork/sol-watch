package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** d40: the open Factions header text and the rank line with both the standing word and the share rank. */
class D62Test {
    @Test fun headShowsLeftAndGain() {
        assertEquals("5.6 left · ≈ +1.1 pts", StandingRank.leftHead("morningstar", 5.6, 97.0))
    }
    @Test fun headForUegHasNoGain() { assertEquals("2.0 left", StandingRank.leftHead("ueg", 2.0, 92.0)) }
    @Test fun headUnknownIsNull() { assertNull(StandingRank.leftHead("wsa", null, 10.0)) }
    @Test fun rankLineKeepsBoth() {
        assertEquals("Trusted \u00b7 \u2726 Paragon", StandingRank.rankLine("morningstar", "Paragon", "\u2726", 97.0))
        assertEquals("Trusted", StandingRank.rankLine("wsa", "Trusted", "", 64.0))
    }
}
