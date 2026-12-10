package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CountdownWatcherTest {
    private val OLD_MARKS = listOf(72, 48, 24, 12, 4, 1) // the ladder before d37; the mechanics do not depend on which marks
    private val hour = 3_600_000L
    private fun entry(hoursAhead: Double, id: String = "landing_rules", day: Double = 12_590.0, major: Boolean = true, kind: String = "world") =
        CalendarEntry(id, day, (hoursAhead * hour).toLong(), kind, "Landing and lift-off rules", "Ships hold orbit", major, "", "rules")

    @Test
    fun theFirstSightingIsSilentEvenWhenCloseAndTheNextMarkStillFires() {
        val w = CountdownWatcher(OLD_MARKS) // mechanics, on the pre-d32 marks (D51Test has the new ones)
        val e = entry(10.0)
        assertTrue("seen at 10 h: marks 72..12 count as seen", w.check(listOf(e), 0).isEmpty())
        assertTrue(w.check(listOf(e), 5 * hour).isEmpty()) // 5 h left: still before the 4 h mark
        val a = w.check(listOf(e), (6.5 * hour).toLong()) // 3.5 h left
        assertEquals(1, a.size)
        assertEquals("cal:landing_rules@12590.000:4", a[0].key)
    }

    @Test
    fun farAwayEntryWarnsAtEachMarkOnceWithReadableText() {
        val w = CountdownWatcher(OLD_MARKS) // mechanics, on the pre-d32 marks (D51Test has the new ones)
        val e = entry(100.0)
        assertTrue(w.check(listOf(e), 0).isEmpty())
        val a72 = w.check(listOf(e), 29 * hour) // 71 h left
        assertEquals(1, a72.size)
        assertEquals("Coming up: Landing and lift-off rules", a72[0].title)
        assertEquals("Starts in 3 days. Ships hold orbit.", a72[0].text)
        assertEquals("Calendar", a72[0].topic)
        assertEquals("calendar_countdown", a72[0].kind)
        assertTrue("only once", w.check(listOf(e), 30 * hour).isEmpty())
        assertTrue(w.check(listOf(e), 53 * hour).single().text.contains("Starts in 2 days"))
        assertTrue(w.check(listOf(e), 76 * hour).single().text.contains("1 day"))
        assertTrue(w.check(listOf(e), 88 * hour).single().text.contains("about 12 hours"))
        assertTrue(w.check(listOf(e), 96 * hour).single().text.contains("about 4 hours"))
        assertTrue(w.check(listOf(e), (99.5 * hour).toLong()).single().text.contains("under an hour"))
        assertTrue("nothing after the time", w.check(listOf(e), 101 * hour).isEmpty())
    }

    @Test
    fun marksCrossedWhileTheAppWasOffGiveOneAlertNamingWhatIsLeft() {
        val w = CountdownWatcher(OLD_MARKS) // mechanics, on the pre-d32 marks (D51Test has the new ones)
        val e = entry(100.0)
        w.check(listOf(e), 0)
        val a = w.check(listOf(e), 80 * hour) // 20 h left: 72, 48 and 24 crossed together
        assertEquals(1, a.size)
        assertTrue(a[0].text, a[0].text.contains("about 20 hours"))
    }

    @Test
    fun aMovedDateStartsAgainAndAPassedEntryNeverFires() {
        val w = CountdownWatcher(OLD_MARKS) // mechanics, on the pre-d32 marks (D51Test has the new ones)
        w.check(listOf(entry(100.0)), 0)
        w.check(listOf(entry(100.0)), 40 * hour) // 60 h left: the 72 mark fires
        // the game moves the date 200 h later: new key, silent first sighting, then it warns again
        val moved = entry(260.0, day = 12_700.0)
        assertTrue(w.check(listOf(moved), 41 * hour).isEmpty())
        assertEquals(1, w.check(listOf(moved), 200 * hour).size) // 60 h left
        assertTrue(w.check(listOf(entry(-1.0)), 0).isEmpty())
    }

    @Test
    fun onlyMajorWorldEntriesGetCountdowns() {
        val w = CountdownWatcher(OLD_MARKS) // mechanics, on the pre-d32 marks (D51Test has the new ones)
        val minor = entry(100.0, id = "m", major = false)
        val ours = entry(100.0, id = "o", kind = "ours")
        w.check(listOf(minor, ours), 0)
        assertTrue(w.check(listOf(minor, ours), 40 * hour).isEmpty())
        assertNull(w.nextDueMs(listOf(minor, ours)))
    }

    @Test
    fun theNextDueTimeIsTheNextMarkAndInThePastMeansNow() {
        val w = CountdownWatcher(OLD_MARKS) // mechanics, on the pre-d32 marks (D51Test has the new ones)
        val e = entry(100.0)
        assertEquals("never seen: due at the first mark", e.atMs - 72 * hour, w.nextDueMs(listOf(e)))
        w.check(listOf(e), 0)
        assertEquals(e.atMs - 72 * hour, w.nextDueMs(listOf(e)))
        w.check(listOf(e), 29 * hour)
        assertEquals(e.atMs - 48 * hour, w.nextDueMs(listOf(e)))
    }

    @Test
    fun savedStateStopsRepeatsAndADamagedOneStartsFreshAndSilent() {
        val w = CountdownWatcher(OLD_MARKS) // mechanics, on the pre-d32 marks (D51Test has the new ones)
        val e = entry(100.0)
        w.check(listOf(e), 0)
        w.check(listOf(e), 29 * hour)
        val back = CountdownWatcher.restore(w.snapshotJson(), OLD_MARKS)
        assertTrue("72 h already announced", back.check(listOf(e), 30 * hour).isEmpty())
        assertEquals("48 h still to come", 1, back.check(listOf(e), 53 * hour).size)
        val fresh = CountdownWatcher.restore("{ broken", OLD_MARKS)
        assertTrue("fresh = first sighting = silent", fresh.check(listOf(e), 60 * hour).isEmpty())
    }
}
