package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** d32: what Partner and Paragon still need, shown from Trusted (50) up. */
class ShareStepsTest {
    @Test
    fun belowTrustedAndForUegNothingIsShown() {
        assertNull(StandingRank.shareSteps("c7", 27.0, 0))
        assertNull(StandingRank.shareSteps("c7", 49.9, 0))
        assertNull(StandingRank.shareSteps(StandingPace.UEG_ID, 60.0, 0))
    }

    @Test
    fun trustedWithNoSharesNeedsStandingAndSharesForBoth() {
        assertEquals("Partner: 25 more + 1 share · Paragon: 40 more + 1,000 shares", StandingRank.shareSteps("c7", 50.0, 0))
        assertEquals("Partner: 14 more + 1 share · Paragon: 29 more + 1,000 shares", StandingRank.shareSteps("c7", 61.0, 0))
    }

    @Test
    fun withStandingEnoughOnlyTheSharesAreLeft() {
        assertEquals("Paragon: 990 shares", StandingRank.shareSteps("c7", 95.0, 10)) // 10 shares already satisfy Partner
        assertEquals("Paragon: 15 more + 990 shares", StandingRank.shareSteps("c7", 75.0, 10))
        assertEquals("Paragon: 990 shares", StandingRank.shareSteps("c7", 92.0, 10))
    }

    @Test
    fun aHeldRankDisappearsAndNothingIsLeftWhenBothAreHeld() {
        assertEquals("Paragon: 10 more", StandingRank.shareSteps("c7", 80.0, 1000)) // Partner held (80, shares), Paragon needs 90
        assertNull(StandingRank.shareSteps("c7", 95.0, 1000))
    }
}
