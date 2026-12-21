package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.time.ZoneId

/** d48: sabotage-aware hold text, and "today" on the game's board-day boundary (10:02:50 UTC). */
class D69Test {
    private val me = 7L
    private fun news(id: Long, kind: String, text: String) = NewsRow(id, me, kind, text, 12_000.0)

    @Test fun aPowerCutByStaboteursIsRememberedForTheStoppedAlertAtThatPlace() {
        val w = NewsWatcher()
        w.update(listOf(news(1, "raid", "x")), me, "Acme", 1_000)
        w.update(listOf(news(2, "strike", "Saboteurs cut power to an outpost of Acme at Great Red Spot.")), me, "Acme", 2_000)
        val note = w.sabotageNote("3 sites stopped at Great Red Spot", 60_000)!!
        assertTrue(note, note.contains("Saboteurs cut power") && note.contains("not a supply problem"))
        assertNull(w.sabotageNote("Mine stopped at Elsewhere", 60_000))
        assertNull("a power cut lasts 3 game days (3 hours)", w.sabotageNote("stopped at Great Red Spot", 2_000 + NewsWatcher.SABOTAGE_KEEP_MS + 1))
        assertTrue("kept across a restart", NewsWatcher.restore(w.snapshotJson()).sabotageNote("stopped at Great Red Spot", 60_000) != null)
    }

    @Test fun aLineSeenAtTheFirstLookIsNotUsed() {
        val w = NewsWatcher()
        w.update(listOf(news(2, "strike", "Saboteurs cut power to an outpost of Acme at Great Red Spot.")), me, "Acme", 2_000)
        assertNull(w.sabotageNote("stopped at Great Red Spot", 3_000))
    }

    @Test fun theBoardDayTurnsOverAt100250Utc() {
        val z = ZoneId.of("UTC")
        fun ms(h: Int, m: Int, s: Int, day: Int = 10) = ZonedDateTime.of(2026, 12, day, h, m, s, 0, z).toInstant().toEpochMilli()
        assertEquals(BoardDay.key(ms(10, 2, 50)), BoardDay.key(ms(23, 59, 59)))
        assertEquals(BoardDay.key(ms(10, 2, 50)), BoardDay.key(ms(10, 2, 49, 11)))
        assertNotEquals(BoardDay.key(ms(10, 2, 49)), BoardDay.key(ms(10, 2, 50)))
        assertEquals("local midnight no longer matters", BoardDay.key(ms(23, 0, 0)), BoardDay.key(ms(2, 0, 0, 11)))
    }

    @Test fun theScoreBaselineHoldsUntilTheBoardDayTurns() {
        val z = ZoneId.of("UTC")
        fun ms(h: Int, m: Int, day: Int) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, z).toInstant().toEpochMilli()
        val s1 = ScoreDay.next(null, 28_000, ms(11, 0, 10), z)
        val s2 = ScoreDay.next(s1, 28_200, ms(3, 0, 11), z) // after local midnight, before the board day turns
        assertEquals(28_000L, ScoreDay.base(s2, ms(9, 0, 11), z))
        assertNull(ScoreDay.base(s2, ms(10, 5, 11), z))
    }
}
