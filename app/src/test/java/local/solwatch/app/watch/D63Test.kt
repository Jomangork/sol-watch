package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** d43 item 1: a crew-full "staffing" hold at an outpost that was hit names the hit; item 6: outposts have no repair countdown. */
class D63Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val start = clock.realMsFor(12_610.0)
    private val place = "belt/pallas_north"
    private val names = mapOf(place to "Pallas north")
    private val site = SiteLine(1, place, "mine", "iron", 10.0, 0.0, "staffing", "")
    private fun SiteWatcher.read(atMin: Long, hits: List<OutpostHit>, sites: List<SiteLine> = listOf(site)) =
        update(sites, emptyMap(), emptyMap(), mapOf(place to (140.0 to 140.0)), emptyMap(), names, clock, start + atMin * 60_000L, emptyList(), hits)

    private fun told(hits: List<OutpostHit>): String {
        val w = SiteWatcher()
        w.read(0, hits, emptyList()) // first look (silent)
        w.read(5, hits)
        return w.read(10, hits).single().text
    }

    @Test fun aHitOutpostIsNamedWithTimeLeft() {
        // deadline 5 game hours... at scale 24 one game day is 1 real hour; deadline 5 days after the start of the reads
        val t = told(listOf(OutpostHit(place, "a micrometeoroid swarm", 12_615.0)))
        assertTrue(t, t.startsWith("Pallas north: hit by a micrometeoroid swarm"))
        assertTrue(t, t.contains("4h") || t.contains("5h"))
        assertFalse(t, t.contains("day 12") || t.contains("hazard hit or a walkout"))
    }

    @Test fun noHitKeepsTheOldWording() {
        assertTrue(told(emptyList()).contains("possibly a hazard hit or a walkout"))
    }

    @Test fun aHitAtAnotherPlaceOrPastItsDeadlineIsIgnored() {
        assertTrue(told(listOf(OutpostHit("belt/nemesis", "a micrometeoroid swarm", 12_615.0))).contains("possibly a hazard hit"))
        assertTrue(told(listOf(OutpostHit(place, "a micrometeoroid swarm", 12_609.0))).contains("possibly a hazard hit"))
    }

    @Test fun outpostHitsComeOnlyFromOurOutpostRows() {
        val state = DefenseParse.parse(
            """{"hazards":[{"id":"belt","cause":"a micrometeoroid swarm"}],"hazardDamage":[
            {"id":1,"hazardId":"belt","kind":"outpost","companyId":7,"placeId":"belt/pallas_north","hitDay":12612,"deadlineDay":12617},
            {"id":2,"hazardId":"belt","kind":"outpost","companyId":8,"placeId":"belt/nemesis","hitDay":12612,"deadlineDay":12617},
            {"id":3,"hazardId":"belt","kind":"mission","missionId":5,"companyId":7,"placeId":"belt/x","hitDay":12612,"deadlineDay":12617}]}""",
        )
        val hits = state.outpostHits(7L)
        assertEquals(listOf(OutpostHit("belt/pallas_north", "a micrometeoroid swarm", 12_617.0)), hits)
        assertTrue(state.outpostHits(null).isEmpty())
    }

    @Test fun outpostHitsGetNoRepairCountdown() {
        // the game does not lose an outpost at its deadline (the sites just make nothing until then), so the repair ladder skips them on purpose
        val state = DefenseParse.parse("""{"hazards":[],"hazardDamage":[{"id":1,"hazardId":"belt","kind":"outpost","companyId":7,"placeId":"belt/pallas_north","hitDay":12612,"deadlineDay":12617}]}""")
        val w = HazardWatcher()
        val ctx = HazardContext(7L, emptySet(), emptySet(), emptyMap(), emptySet(), emptyMap(), names)
        w.update(state, ctx, clock, clock.realMsFor(12_613.0))
        assertTrue(w.repairsDue().isEmpty())
    }
}
