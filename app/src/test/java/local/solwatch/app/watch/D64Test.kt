package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** d43: the score breakdown (operation levels, active craft) and the signed "today" change. */
class D64Test {
    private val z = ZoneId.of("UTC")
    private val morning = ZonedDateTime.of(2026, 12, 9, 11, 0, 0, 0, z).toInstant().toEpochMilli()
    private val h = 3_600_000L

    private fun mission(id: Long, company: Long, status: String) = CraftMission(id, company, "c$id", status, "", 0.0, 0.0, 0.0, "", false, "")

    @Test fun operationLevelsAreTheSumOfOurSiteLevels() {
        val body = """{"industry":{"sites":[{"id":1,"level":3},{"id":2,"level":0},{"id":3,"level":5}]}}"""
        assertEquals(8, ScoreBreakdown.opLevels(body))
        assertNull(ScoreBreakdown.opLevels("""{"industry":{}}"""))
    }

    @Test fun activeCraftCountsOnlyOurWorkingOnes() {
        val ms = listOf(mission(1, 7, "active"), mission(2, 7, "transit"), mission(3, 9, "active"), mission(4, 7, "active"))
        assertEquals(2, ScoreBreakdown.activeCraft(ms, 7))
        assertNull(ScoreBreakdown.activeCraft(ms, null))
    }

    @Test fun onlyTheKindsThatMovedAreNamed() {
        var s = ScoreBreakdown.next(null, morning, 100, 4, z)
        assertNull(ScoreBreakdown.text(s, morning, z)) // nothing moved yet
        s = ScoreBreakdown.next(s, morning + 2 * h, 92, 5, z)
        assertEquals("operation levels -8 · active craft +1", ScoreBreakdown.text(s, morning + 2 * h, z))
        s = ScoreBreakdown.next(s, morning + 3 * h, 92, 4, z)
        assertEquals("operation levels -8", ScoreBreakdown.text(s, morning + 3 * h, z))
    }

    @Test fun aKindNeverReadHasNoBreakdown() {
        var s = ScoreBreakdown.next(null, morning, null, 4, z) // only craft read so far
        s = ScoreBreakdown.next(s, morning + h, null, 6, z)
        assertEquals("active craft +2", ScoreBreakdown.text(s, morning + h, z))
        assertNull(ScoreBreakdown.text(null, morning, z))
        assertNull(ScoreBreakdown.text("not json", morning, z))
    }

    @Test fun aNewDayStartsOverAtItsFirstRead() {
        var s = ScoreBreakdown.next(null, morning, 100, 4, z)
        s = ScoreBreakdown.next(s, morning + h, 90, 4, z)
        val next = morning + 24 * h
        assertNull(ScoreBreakdown.text(s, next, z)) // old state, no baseline for the new day
        s = ScoreBreakdown.next(s, next, 90, null, z)
        assertNull(ScoreBreakdown.text(s, next, z))
        s = ScoreBreakdown.next(s, next + h, 91, null, z)
        assertEquals("operation levels +1", ScoreBreakdown.text(s, next + h, z))
    }

    @Test fun theScoreChangeCanBeNegative() {
        assertEquals("+40", ScoreBreakdown.signedScore(40))
        assertEquals("−40", ScoreBreakdown.signedScore(-40))
        assertEquals("+0", ScoreBreakdown.signedScore(0))
        assertEquals("−1,250", ScoreBreakdown.signedScore(-1250))
        assertEquals("-8", ScoreBreakdown.signed(-8))
        assertEquals("+1", ScoreBreakdown.signed(1))
    }
}
