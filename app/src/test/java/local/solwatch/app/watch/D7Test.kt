package local.solwatch.app.watch

import local.solwatch.app.ui.glanceLines
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d7: break-in lockouts, UEG tier, Cameron techs, second research slot, crew supplies out. */
class D7Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)

    private val live = """{"techs":["strike_craft"],"breakIns":{"files":[],"lockouts":[{"stationId":"curie","untilDay":12516.9}],"triesLeft":1,"total":6,"cameronTotal":5}}"""

    @Test
    fun breakInsParseTheLiveShapeAndShowOnTheCalendar() {
        val b = BreakInParse.parse(JSONObject(live))!!
        assertEquals(1, b.lockouts.size)
        assertEquals("curie", b.lockouts[0].stationId)
        assertEquals(1, b.triesLeft)
        assertEquals(6, b.total)
        assertEquals(5, b.cameronTotal)
        assertNull(BreakInParse.parse(JSONObject("""{"techs":[]}""")))
        assertEquals(b.lockouts, Parsers.research(live).breakIns!!.lockouts)
        val built = Calendar.build(clock, clock.realMsFor(12488.0), null, null, TechNames(), breakIns = b)
        val e = built.first { it.id == "breakin:curie" }
        assertEquals("Curie break-in lockout ends", e.title)
        assertEquals(CalendarSource.RESEARCH, CalendarBook.sourceOf(e))
    }

    @Test
    fun aLockoutAlertsOnceWhenItEndsAndStaysQuietOnTheFirstLook() {
        val store = MemoryStore()
        val w = BreakInWatch(store)
        val b = BreakInParse.parse(JSONObject(live))!!
        val before = clock.realMsFor(12500.0)
        assertTrue(w.update(b, clock, before).isEmpty())
        assertTrue(BreakInWatch(store).update(b, clock, before + 60_000).isEmpty()) // restart: still waiting, no alert
        val after = clock.realMsFor(12517.0)
        val a = BreakInWatch(store).update(b, clock, after).single()
        assertEquals("breakin_lockout_end", a.kind)
        assertTrue(a.title, a.title.startsWith("Curie"))
        assertTrue(BreakInWatch(store).update(b, clock, after + 60_000).isEmpty())
        // a lockout already over at the very first look is never alerted
        assertTrue(BreakInWatch().update(b, clock, after).isEmpty())
    }

    @Test
    fun cameronTechsStillNeededAreTheOnesNotKnown() {
        val miss = BreakInNames.cameronMissing(setOf("strike_craft", "spaced_armor", "other"))
        assertEquals(listOf("nuclear_warheads", "cluster_warheads", "low_observable_hulls"), miss)
        assertTrue(BreakInNames.cameronMissing(BreakInNames.CAMERON_TECHS.toSet()).isEmpty())
    }

    @Test
    fun uegTierChangeAlertsButTheFirstLookDoesNot() {
        fun body(s: Double, t: String) = """{"standing":{"concord":5.0},"uegStanding":$s,"uegTier":"$t"}"""
        val first = StandingParse.parse(body(87.0, "guardian"))!!
        assertEquals("guardian", first.uegTier)
        assertEquals(87.0, first.uegStanding!!, 1e-9)
        val w = StandingWatcher()
        assertTrue(w.update(first, clock, 0).isEmpty())
        assertTrue(w.update(StandingParse.parse(body(86.0, "guardian")), clock, 1).isEmpty())
        val a = w.update(StandingParse.parse(body(60.0, "ally")), clock, 2).single()
        assertEquals("ueg_tier", a.kind)
        assertTrue(a.title, a.title.contains("fell"))
        val up = w.update(StandingParse.parse(body(80.0, "guardian")), clock, 3).single()
        assertTrue(up.title, up.title.contains("rose"))
        // the tier survives a restart
        val back = StandingWatcher.restore(w.snapshotJson())
        assertTrue(back.update(StandingParse.parse(body(80.0, "guardian")), clock, 4).isEmpty())
        assertEquals(1, back.update(StandingParse.parse(body(50.0, "partner")), clock, 5).size)
    }

    @Test
    fun theSecondResearchSlotAlertsWhenItEndsOrGoesIdle() {
        val names = TechNames()
        val store = MemoryStore()
        val job = ResearchJob("investigation:140", 12477.0, 12499.5, "")
        val w = Research2Watch(store)
        assertTrue(w.update(job, names, clock, 0).isEmpty()) // first look
        assertTrue(Research2Watch(store).update(job, names, clock, 1).isEmpty()) // same project after a restart
        val idle = Research2Watch(store).update(null, names, clock, 2).single()
        assertEquals("research2_done", idle.kind)
        assertTrue(idle.title, idle.title.contains("idle"))
        assertTrue(idle.text, idle.text.contains("failure investigation"))
        // a new project started by the player in an empty slot: no alert
        val w2 = Research2Watch(store)
        assertTrue(w2.update(ResearchJob("strike_craft", 12500.0, 12520.0, ""), names, clock, 3).isEmpty())
        val moved = w2.update(ResearchJob("spaced_armor", 12521.0, 12540.0, ""), names, clock, 4 + Research2Watch.SWITCH_QUIET_MS).single() // long after the last change
        assertTrue(moved.title, moved.title.contains("moved on"))
        assertNotNull(w2)
    }

    @Test
    fun crewSuppliesOutAlertOncePerEmptySpell() {
        fun body(days: Double) = """{"sustainment":[{"placeId":"callisto/a","crew":40.0,"supplies":{"netDaysLeft":$days}},{"placeId":"LEO","crew":0,"supplies":{"netDaysLeft":-1}}]}"""
        val r = CrewRisk(MemoryStore())
        assertTrue(r.update(body(5.0), emptyMap(), clock, 0).isEmpty())
        val a = r.update(body(0.0), mapOf("callisto/a" to "Callisto A"), clock, 1).single()
        assertEquals("crew_walkoff", a.kind)
        assertTrue(a.title, a.title.contains("Callisto A"))
        assertTrue(r.update(body(-3.0), emptyMap(), clock, 2).isEmpty()) // still empty: once
        assertEquals("supplies_restored", r.update(body(4.0), emptyMap(), clock, 3).single().kind) // refilled: the all-clear (d10)
        assertEquals(1, r.update(body(0.0), emptyMap(), clock, 4).size) // empty again: new alert
    }

    @Test
    fun theCardLinesNameStandingLockoutAndCameronTechs() {
        val json = GlanceD7.json(87.08, "guardian", BreakInParse.parse(JSONObject(live)), listOf("Strike Craft", "Spaced Armor"), 0L)
        val lines = glanceLines(json, 12488.0)
        assertTrue(lines.toString(), lines.any { it == "UEG standing: 87.1 of 100 (guardian)" })
        assertTrue(lines.toString(), lines.any { it.startsWith("Curie break-in lockout ends 2034-04-") })
        assertTrue(lines.any { it == "Break-in tries left: 1" })
        assertTrue(lines.any { it.contains("Strike Craft, Spaced Armor") })
        assertTrue(glanceLines(json, 12600.0).none { it.contains("lockout") }) // over: no longer listed
        assertTrue(glanceLines(null, null).isEmpty())
    }
}
