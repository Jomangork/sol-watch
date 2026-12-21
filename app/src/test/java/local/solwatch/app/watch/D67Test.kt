package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** d46: the closed faction row shows one number, what is left today; a maxed faction says so instead of "5.5/5.6". */
class D67Test {
    @Test fun closedRowShowsWhatIsLeft() {
        assertEquals("3.9 left", StandingRank.leftShort(3.9))
        assertEquals("5.6 left", StandingRank.leftShort(5.55))
    }

    @Test fun maxedSaysMaxedNotAHalfFullNumber() {
        // real read 11 Dec 2026: FMR had used 5.545 of 5.55; it used to print "5.5/5.6"
        val left = StandingPace.left("mars_republic", mapOf("mars_republic" to 5.545177444479562))
        assertEquals("maxed today", StandingRank.leftShort(left))
        // UEG used 3.9233 of 3.92 (just over, inside the tolerance)
        assertEquals("maxed today", StandingRank.leftShort(StandingPace.left("ueg", mapOf("ueg" to 3.9233170120469048))))
    }

    @Test fun unknownReadShowsNothing() { assertNull(StandingRank.leftShort(null)) }
}
