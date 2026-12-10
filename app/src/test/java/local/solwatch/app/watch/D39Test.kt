package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Seized alliance facilities (shape from the Linux probe sample of 2026-12-06: ours is alliance 6, the seized ones are alliance 1's). */
class D39Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = 12498.0, timeScale = 24.0)
    private val hour = 3_600_000L
    private fun body(allianceId: Int) = """{"alliance":{"id":6,"name":"Olympus Orbital"},"facilities":[
        {"id":8,"allianceId":6,"kind":"depot","placeId":"luna/a","seized":null},
        {"id":11,"allianceId":$allianceId,"kind":"shipyard","placeId":"pluto/d","status":"offline",
         "seized":{"byId":5,"byName":"Maeldel Logistics","day":12498.01,"chooseBy":12500.01,"choice":"ransack"}}]}"""

    @Test fun otherAlliancesSeizureIsSilent() {
        assertTrue(Seizure.alerts(body(1), { it }, clock, 1 * hour).isEmpty())
    }

    @Test fun ourOwnSeizureAlertsUrgentWithHoursLeft() {
        val a = Seizure.alerts(body(6), { "Pluto D" }, clock, 1 * hour).single()
        assertEquals("facility_seized", a.kind)
        assertEquals(Priority.URGENT, a.priority)
        assertTrue(a.text, a.text.contains("Maeldel Logistics") && a.text.contains("Pluto D") && a.text.contains("1 hours"))
        assertEquals("seized:11:12498", a.key)
    }

    @Test fun pastDeadlineIsNormalAndNoAllianceIsSilent() {
        val late = Seizure.alerts(body(6), { it }, clock, 5 * hour).single()
        assertEquals(Priority.NORMAL, late.priority)
        assertTrue(late.text.contains("has passed"))
        assertTrue(Seizure.alerts("""{"alliance":null,"facilities":[]}""", { it }, clock, 0).isEmpty())
    }
}
