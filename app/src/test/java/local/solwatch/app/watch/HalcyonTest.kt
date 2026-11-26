package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HalcyonTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val now = clock.realMsFor(12_100.0)

    private fun reply(rise: String, guards: String = "0") = """{"standing":{},"shipbrokerWatch":{"riseUntil":$rise,"guards":$guards}}"""

    @Test fun theWatchIsReadFromAFactionsReply() {
        assertEquals(HalcyonState(12_276.0, 0), HalcyonParse.parse(reply("12276")))
        assertNull(HalcyonParse.parse(reply("null"))!!.riseUntilDay)
        assertEquals(2, HalcyonParse.parse(reply("null", """[{"id":1},{"id":2}]"""))!!.guards)
        assertNull(HalcyonParse.parse("""{"standing":{}}"""))
    }

    @Test fun aRiseAlreadyRunningAtTheFirstLookIsNotAnnounced() {
        val w = HalcyonWatcher()
        assertTrue(w.update(HalcyonState(12_102.0, 0), clock, now).isEmpty())
        assertTrue("same rise again", w.update(HalcyonState(12_102.0, 0), clock, now + 1000).isEmpty())
    }

    @Test fun aNewTheftIsAnnouncedOnceWithTheTimeLeftAndTheGuards() {
        val w = HalcyonWatcher()
        w.update(HalcyonState(null, 1), clock, now)
        val a = w.update(HalcyonState(12_110.0, 1), clock, now + 1000)
        assertEquals(1, a.size)
        assertEquals("halcyon_theft", a[0].kind)
        assertTrue(a[0].text, a[0].text.contains("10%") && a[0].text.contains("1 guard ship"))
        assertTrue("not again", w.update(HalcyonState(12_110.0, 1), clock, now + 2000).isEmpty())
        assertTrue("the rise ending says nothing", w.update(HalcyonState(null, 1), clock, now + 3000).isEmpty())
        assertEquals("a second theft is announced", 1, w.update(HalcyonState(12_130.0, 0), clock, now + 4000).size)
    }

    @Test fun aLaterRiseExtendedByAnotherTheftCountsAsNew() {
        val w = HalcyonWatcher()
        w.update(HalcyonState(12_105.0, 0), clock, now)
        assertEquals(1, w.update(HalcyonState(12_112.0, 0), clock, now + 1000).size)
    }

    @Test fun theStateSurvivesARestart() {
        val w = HalcyonWatcher()
        w.update(HalcyonState(12_105.0, 0), clock, now)
        val back = HalcyonWatcher.restore(w.snapshotJson())
        assertTrue("same rise after the restart", back.update(HalcyonState(12_105.0, 0), clock, now + 1000).isEmpty())
        assertEquals(1, back.update(HalcyonState(12_120.0, 0), clock, now + 2000).size)
    }

    @Test fun theTheftAlertIsInPoliticsAndFollowsItsCategory() {
        val info = AlertKinds.info("halcyon_theft")!!
        assertEquals("Politics", info.category)
        val a = HalcyonWatcher().also { it.update(HalcyonState(null, 0), clock, now) }.update(HalcyonState(12_110.0, 0), clock, now)[0]
        assertEquals(NotifyLevel.GENTLE, NotifyPolicy().levelFor(a))
    }

    @Test fun theShapeNoteShowsFieldNamesAndStatesButNeverValues() {
        val body = """{"stranded":[{"id":"abc","name":"Secret Ship","status":"out_of_fuel","fuelT":0.0,"at":{"x":1}}],"standingLaunches":[]}"""
        val m = ShapeNote.of(body, listOf("stranded", "standingLaunches", "missing"))
        assertEquals("0 entries", m["standingLaunches"])
        val s = m["stranded"]!!
        assertTrue(s, s.contains("1 entries") && s.contains("name:text") && s.contains("fuelT:number") && s.contains("at:object"))
        assertTrue(s, s.contains("status=out_of_fuel"))
        assertFalse("no player values", s.contains("Secret Ship") || s.contains("abc"))
        assertFalse(m.containsKey("missing"))
    }

    @Test fun theAllianceNameIsReadFromTheAllianceReply() {
        val a = CombatParse.alliance("""{"alliance":{"id":6,"name":"Olympus Orbital","members":[{"companyId":1,"name":"A"}]},"hostileMarks":[]}""")
        assertEquals("Olympus Orbital", a.name)
        assertEquals(setOf(1L), a.memberIds)
        assertEquals("", CombatParse.alliance("""{"alliance":{"members":[]}}""").name)
    }
}
