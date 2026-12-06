package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.3.1d8: a place that makes its own crew supplies (netDaysLeft null, read live 6 Dec 2026 at the four Mars sites) is not "out of organics". */
class D38Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)
    private val names = mapOf("mars/gale" to "Gale Crater", "mars/hellas" to "Hellas Planitia")

    private fun crewTo(id: Int, site: String) =
        """{"id":$id,"companyId":22,"name":"Rockaway $id","status":"preparing","payloadId":"crew_pod","destinationId":"mars","siteId":"$site","crew":20,"cargo":{"reactor":4}}"""

    // Gale as read live: stock 30.5, use 0.0063 a day, makes 49.1 a day, netDaysLeft null. Hellas the same. "mars/empty" holds nothing.
    private val company = """{"sustainment":[
        {"placeId":"mars/gale","crew":6,"supplies":{"held":30.5468,"drawPerDay":0.0063,"madePerDay":49.1063,"daysLeft":4848.0,"netDaysLeft":null}},
        {"placeId":"mars/hellas","crew":6,"supplies":{"held":271.9,"drawPerDay":0.0063,"madePerDay":49.1062,"daysLeft":43000.0,"netDaysLeft":null}},
        {"placeId":"mars/empty","crew":6,"supplies":{"held":0,"drawPerDay":0.0063,"madePerDay":0,"daysLeft":0.0,"netDaysLeft":0.0}},
        {"placeId":"mars/nosupplies","crew":0,"supplies":null}]}"""

    private fun run(vararg m: String) =
        CrewOrganics.alerts(CraftParse.parse("""{"missions":[${m.joinToString(",")}]}""").missions, 22, CrewOrganics.daysByPlace(company), names, clock, 0)

    @Test
    fun nullNetDaysLeftCountsAsEndlessNotZero() {
        val d = CrewOrganics.daysByPlace(company)!!
        assertTrue(d["mars/gale"]!! > 1_000_000)
        assertTrue(d["mars/hellas"]!! > 1_000_000)
        assertEquals(0.0, d["mars/empty"]!!, 0.0)
        assertEquals(0.0, d["mars/nosupplies"]!!, 0.0)
    }

    @Test
    fun noAlertForPlacesThatMakeTheirOwnSupplies() {
        assertTrue(run(crewTo(1, "mars/gale"), crewTo(2, "mars/hellas")).isEmpty())
    }

    @Test
    fun stillAlertsForAPlaceWithRealZeroOrNoReading() {
        assertEquals(1, run(crewTo(3, "mars/empty")).size)
        assertEquals(1, run(crewTo(4, "mars/nosupplies")).size)
    }
}
