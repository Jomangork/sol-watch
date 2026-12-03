package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d12: crew still leaving just after supplies return; the alert list written to Downloads. */
class D12Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)
    private val now = clock.realMsFor(12500.0)
    private val names = mapOf("io/outpost1" to "Outpost One")

    private fun company(crew: Double, netDays: Double?): String =
        """{"sustainment":[{"placeId":"io/outpost1","crew":$crew,"supplies":{"held":1,"drawPerDay":0.027,"netDaysLeft":${netDays ?: "null"}}}]}"""

    @Test
    fun aDropJustAfterSuppliesReturnIsUrgentButOnlyForAShortWhile() {
        val r = CrewRisk(MemoryStore())
        r.update(company(20.0, 0.0), names, clock, now)
        assertEquals("supplies_restored", r.update(company(18.0, 900.0), names, clock, now + 60_000).single().kind)
        val late = r.update(company(17.0, 900.0), names, clock, now + 20 * 60_000).single()
        assertEquals("crew_walkoff", late.kind)
        assertEquals(Priority.URGENT, late.priority)
        assertTrue(late.text, late.text.contains("1 more crew left") && late.text.contains("17 remain"))
        // a drop long after (the 3 game days are over) is not this shortage
        assertTrue(r.update(company(16.0, 900.0), names, clock, now + 5L * 3_600_000L).isEmpty())
    }

    @Test
    fun theTailSurvivesARestartAndNeverFiresWithoutAShortage() {
        val store = MemoryStore()
        val r = CrewRisk(store)
        assertTrue(r.update(company(20.0, 900.0), names, clock, now).isEmpty())
        assertTrue(r.update(company(18.0, 900.0), names, clock, now + 60_000).isEmpty()) // never short: no alert
        val s = CrewRisk(store)
        s.update(company(18.0, 0.0), names, clock, now + 120_000)
        s.update(company(18.0, 900.0), names, clock, now + 180_000)
        val again = CrewRisk(store)
        assertEquals(1, again.update(company(17.0, 900.0), names, clock, now + 240_000).size)
    }

    @Test
    fun theAlertListHasOneLinePerAlertWithKindAndPriority() {
        val a = Alert("crew_walkoff", Priority.URGENT, "Crew leaving X", "2 gone.\nMore soon.", 12500.0, now, "k", "company check", "Company")
        val text = ExportFormat.alertsText(listOf(StoredAlert(1, a, now)), now)
        val lines = text.trim().lines()
        assertEquals(2, lines.size)
        assertTrue(lines[1], lines[1].contains("[crew_walkoff] [URGENT] Crew leaving X: 2 gone. More soon."))
        assertTrue(lines[0].contains("1 alerts"))
    }
}
