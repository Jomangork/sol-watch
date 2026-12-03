package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d8: crew bound for a place with no organics there or on the way (shapes read live for Outpost One, 3 Dec 2026). */
class D8Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)

    private fun craftBody(vararg m: String) = """{"missions":[${m.joinToString(",")}]}"""
    private fun crewPod(id: Int, status: String, site: String = "io/outpost1") =
        """{"id":$id,"companyId":22,"name":"Carrier $id","status":"$status","payloadId":"crew_pod","destinationId":"io","siteId":"$site","crew":26,"cargo":{}}"""
    private fun supplies(id: Int, status: String, qty: Double = 434.61, site: String = "io/outpost1") =
        """{"id":$id,"companyId":22,"name":"Hauler $id","status":"$status","payloadId":"cargo_pod","destinationId":"io","siteId":"$site","crew":0,"cargo":{"crew_supplies":$qty}}"""

    private val company = """{"sustainment":[{"placeId":"io/outpost1","crew":26,"supplies":{"held":0,"netDaysLeft":0}},{"placeId":"LEO","crew":20,"supplies":{"netDaysLeft":21629.27}}]}"""

    private fun run(body: String, comp: String = company, myId: Long? = 22): List<Alert> =
        CrewOrganics.alerts(CraftParse.parse(body).missions, myId, CrewOrganics.daysByPlace(comp), mapOf("io/outpost1" to "Outpost One"), clock, 0)

    @Test
    fun theLiveShapesParse() {
        val m = CraftParse.parse(craftBody(crewPod(1, "preparing"), supplies(2, "preparing"))).missions
        assertEquals("io/outpost1", m[0].siteId)
        assertEquals(26, m[0].crew)
        assertEquals(0.0, m[0].suppliesQty, 0.0)
        assertEquals(434.61, m[1].suppliesQty, 1e-9)
        assertEquals(0, m[1].crew)
        val d = CrewOrganics.daysByPlace(company)!!
        assertEquals(0.0, d["io/outpost1"]!!, 0.0)
        assertTrue(d["LEO"]!! > 1000)
    }

    @Test
    fun crewBoundForAnEmptyPlaceWithNoSuppliesMissionAlerts() {
        val a = run(craftBody(crewPod(1, "preparing"))).single()
        assertEquals("crew_organics", a.kind)
        assertEquals("crew_organics:1", a.key)
        assertTrue(a.title, a.title.contains("Outpost One"))
        assertEquals(Priority.NORMAL, a.priority)
        assertEquals(Priority.URGENT, run(craftBody(crewPod(1, "transit"))).single().priority)
    }

    @Test
    fun aSuppliesMissionOnTheWayOrEnoughSuppliesThereKeepsItQuiet() {
        assertTrue(run(craftBody(crewPod(1, "preparing"), supplies(2, "preparing"))).isEmpty())
        assertTrue(run(craftBody(crewPod(1, "transit"), supplies(2, "transit"))).isEmpty())
        val stocked = """{"sustainment":[{"placeId":"io/outpost1","crew":26,"supplies":{"netDaysLeft":40.0}}]}"""
        assertTrue(run(craftBody(crewPod(1, "preparing")), stocked).isEmpty())
    }

    @Test
    fun oldOrForeignOrUnknownCasesStayQuiet() {
        assertTrue(run(craftBody(crewPod(1, "complete"))).isEmpty()) // arrived long ago
        assertTrue(run(craftBody(supplies(2, "complete"), crewPod(1, "preparing"))).size == 1) // a finished supplies mission does not count
        assertTrue(run(craftBody(crewPod(1, "preparing")), myId = null).isEmpty())
        assertTrue(run(craftBody(crewPod(1, "preparing", site = ""))).isEmpty()) // no site named: not covered
        assertTrue(CrewOrganics.alerts(CraftParse.parse(craftBody(crewPod(1, "preparing"))).missions, 22, null, emptyMap(), clock, 0).isEmpty()) // company not read yet
        // a place that is not in the company list yet (no crew there) counts as 0 days
        assertEquals(1, run(craftBody(crewPod(1, "preparing", site = "io/new")), company).size)
    }

    @Test
    fun crewLeavingAnEmptyPlaceAlertsUrgentlyOncePerDrop() {
        fun body(crew: Double, days: Double) = """{"sustainment":[{"placeId":"io/outpost1","crew":$crew,"supplies":{"netDaysLeft":$days}}]}"""
        val names = mapOf("io/outpost1" to "Outpost One")
        val r = CrewRisk(MemoryStore())
        assertTrue(r.update(body(26.0, 0.0), names, clock, 0).none { it.key.startsWith("crew_loss") }) // first look: only the supplies-out alert
        assertTrue(r.update(body(26.0, 0.0), names, clock, 1).isEmpty())
        val a = r.update(body(24.0, 0.0), names, clock, 2).single()
        assertEquals("crew_walkoff", a.kind)
        assertEquals(Priority.URGENT, a.priority)
        assertEquals("crew_loss:io/outpost1:24", a.key)
        assertTrue(a.title, a.title.contains("2 gone, 24 left"))
        assertTrue(r.update(body(24.0, 0.0), names, clock, 3).isEmpty()) // no new drop
        assertEquals("crew_loss:io/outpost1:22", r.update(body(22.0, 0.0), names, clock, 4).single().key)
        // a drop with supplies on hand (crew sent away on purpose) is not this alert; neither is growth
        val ok = CrewRisk(MemoryStore())
        ok.update(body(26.0, 50.0), names, clock, 0)
        assertTrue(ok.update(body(20.0, 50.0), names, clock, 1).isEmpty())
        assertTrue(ok.update(body(21.0, 0.0), names, clock, 2).none { it.key.startsWith("crew_loss") })
    }
}
