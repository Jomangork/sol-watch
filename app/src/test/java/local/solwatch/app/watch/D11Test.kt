package local.solwatch.app.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d11: break-in tries back, and no second "Ready" entry for a job the yard list already shows. */
class D11Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)

    private fun breakIns(tries: Int) = BreakInParse.parse(JSONObject("""{"breakIns":{"files":[],"lockouts":[],"triesLeft":$tries,"total":6,"cameronTotal":5}}"""))

    @Test
    fun triesBackAlertsOnlyAfterTheyWereUsedUp() {
        val store = MemoryStore()
        val w = BreakInWatch(store)
        val t0 = clock.realMsFor(12500.0)
        assertTrue(w.update(breakIns(1), clock, t0).isEmpty()) // first look
        assertTrue(w.update(breakIns(1), clock, t0 + 1).isEmpty()) // unused tries do not alert
        assertEquals("breakin_used", w.update(breakIns(0), clock, t0 + 2).single().kind) // used up: a quiet note (d14), no "back" alert
        val a = BreakInWatch(store).update(breakIns(2), clock, clock.realMsFor(12524.0)).single() // a new day; survives a restart
        assertEquals("breakin_tries", a.kind)
        assertEquals(Priority.LOW, a.priority)
        assertTrue(a.text, a.text.contains("2 break-in tries"))
        assertTrue(BreakInWatch(store).update(breakIns(2), clock, clock.realMsFor(12524.1)).isEmpty())
    }

    @Test
    fun aJobShownByTheYardListGetsNoSecondReadyEntry() {
        val ready = 12520.0
        val bills = listOf(WorkBill("shipyard", "7", "a ship", "at Tros", ready), WorkBill("habitat", "io/a", "level 3 of the habitat", "at our outpost at Outpost Three", ready))
        val dates = CompanyDates(null, null, emptyList(), bills)
        val yard = listOf(YardItem("build", 5, "ganymede/tros", "tug", 1, emptyList(), 12500.0, ready, "Tug"))
        val names = mapOf("ganymede/tros" to "Tros")
        val built = Calendar.build(clock, clock.realMsFor(12510.0), dates, null, TechNames(), yard, emptyMap(), names)
        assertTrue(built.any { it.id.startsWith("shipbuild:") })
        assertTrue(built.none { it.id.startsWith("build:shipyard") }) // the duplicate is gone
        assertTrue(built.any { it.id.startsWith("build:habitat") }) // a different place is kept
        val without = Calendar.build(clock, clock.realMsFor(12510.0), dates, null, TechNames(), emptyList(), emptyMap(), names)
        assertTrue(without.any { it.id.startsWith("build:shipyard") }) // no yard entry: the Ready entry stays
    }
}
