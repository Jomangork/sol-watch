package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** d36 site alerts: power holds once per place, dust storm reason, dust-seal wording, no repeat on a label change, "0%" and single-site body. */
class D55Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val places = mapOf("callisto/b" to "Callisto B", "mars/hellas" to "Hellas", "ganymede/c" to "Ganymede C")
    private val names = mapOf("aluminium" to "Aluminium", "steel" to "Steel")
    private val start = clock.realMsFor(12_100.0)
    private val min = 60_000L

    private fun site(id: Long, held: String, output: Double = 0.0, place: String = "callisto/b", good: String = "aluminium") =
        SiteLine(id, place, "refinery", good, 100.0, output, held, "")

    private fun SiteWatcher.read(
        atMin: Long, sites: List<SiteLine>, crew: Map<String, Pair<Double, Double>>? = null, incidents: List<HazardIncident> = emptyList(),
    ) = update(sites, emptyMap(), emptyMap(), crew, names, places, clock, start + atMin * min, incidents)

    // ---- item 2
    @Test fun powerHeldSitesAreToldOncePerPlacePerShortageEvenWhenTheyFlap() {
        val w = SiteWatcher()
        w.read(0, emptyList())
        w.read(5, listOf(site(1, "power"), site(2, "power", output = 40.0, good = "steel")))
        val a = w.read(10, listOf(site(1, "power"), site(2, "power", output = 40.0, good = "steel")))
        assertEquals(2, a.size) // one stopped group, one slowed group
        assertTrue(a.any { it.kind == "site_stopped" } && a.any { it.kind == "site_slowed" })
        // the sites flip between 0 and some output for many hours: nothing more
        for (m in 15..(15 + 12 * 60) step 5) {
            val flip = if ((m / 5) % 2 == 0) 0.0 else 30.0
            assertTrue("minute $m", w.read(m.toLong(), listOf(site(1, "power", output = flip), site(2, "power", output = 40.0 - flip, good = "steel"))).isEmpty())
        }
        // site 1 runs normally for a while but site 2 is still held: the shortage goes on, nothing new
        assertTrue(w.read(800, listOf(site(1, ""), site(2, "power", output = 20.0, good = "steel"))).isEmpty())
        // no power-held site for a day, then a new shortage is told again
        w.read(810, listOf(site(1, ""), site(2, "")))
        w.read(810 + 25 * 60, listOf(site(1, ""), site(2, "")))
        w.read(815 + 25 * 60, listOf(site(1, "power")))
        assertEquals(1, w.read(820 + 25 * 60, listOf(site(1, "power"))).size)
    }

    @Test fun aBriefRunDoesNotResetThePowerEpisodeAndAnotherPlaceGetsItsOwnAlert() {
        val w = SiteWatcher()
        w.read(0, emptyList())
        w.read(5, listOf(site(1, "power")))
        assertEquals(1, w.read(10, listOf(site(1, "power"))).size)
        w.read(15, listOf(site(1, "")))
        w.read(20, listOf(site(1, "power")))
        assertTrue(w.read(25, listOf(site(1, "power"))).isEmpty())
        w.read(30, listOf(site(1, "power"), site(3, "power", place = "ganymede/c")))
        val b = w.read(35, listOf(site(1, "power"), site(3, "power", place = "ganymede/c")))
        assertEquals("Not enough power.", b.single().text)
        assertTrue(b.single().title, b.single().title.endsWith("Ganymede C"))
        val back = SiteWatcher.restore(w.snapshotJson())
        assertTrue(back.read(40, listOf(site(1, "power"))).isEmpty())
    }

    // ---- item 5
    private val dust = HazardIncident(1, "dust", null, 12_090.0, 12_110.0, "")

    @Test fun crewFullStaffingDuringADustStormSaysDustStorm() {
        val crew = mapOf("mars/hellas" to (10.0 to 10.0))
        val s = listOf(site(1, "staffing", output = 50.0, place = "mars/hellas"))
        val w = SiteWatcher()
        w.read(0, emptyList(), crew, listOf(dust))
        w.read(5, s, crew, listOf(dust))
        val t = w.read(10, s, crew, listOf(dust)).single().text
        assertTrue(t, t.startsWith("Dust storm on Mars: this outpost isn't dust-sealed, so it runs at about half output until about "))
        val end = SiteWatcher().endText(clock.realMsFor(12_110.0))
        assertTrue(t, t.contains(end))
        assertFalse(t, t.contains("walkout"))
        // an ended storm, or one on another body, gives the old text
        val old = SiteWatcher().also { it.read(0, emptyList(), mapOf("callisto/b" to (5.0 to 5.0)), listOf(dust)) }
        val cs = listOf(site(2, "staffing", output = 50.0))
        old.read(5, cs, mapOf("callisto/b" to (5.0 to 5.0)), listOf(dust))
        assertTrue(old.read(10, cs, mapOf("callisto/b" to (5.0 to 5.0)), listOf(dust)).single().text.contains("walkout"))
        val over = HazardIncident(2, "dust", null, 12_000.0, 12_050.0, "")
        assertTrue(HazardText.active(listOf(over), clock, start).isEmpty())
        assertEquals(1, HazardText.active(listOf(dust), clock, start).size)
    }

    // ---- item 6
    @Test fun dustSealingNeverClaimsEveryOutpostIsSealed() {
        val inc = listOf(HazardIncident(1, "dust", 12_199.0, 12_200.0, 12_210.0, ""))
        val state = DefenseState(emptyMap(), inc, emptyList(), emptyList())
        val ctx = HazardContext(1L, emptySet(), setOf("mars/hellas"), emptyMap(), setOf("dust_sealing"), emptyMap(), places)
        val a = HazardWatcher().also { it.update(DefenseState(emptyMap(), emptyList(), emptyList(), emptyList()), ctx, clock, start) }
            .update(state, ctx, clock, clock.realMsFor(12_100.0)).single()
        assertTrue(a.text, a.text.contains("We know dust sealing: outposts we have sealed on our own plots keep their output"))
        assertFalse(a.text, a.text.contains("are dust-sealed"))
    }

    // ---- item 7
    @Test fun aStoppedSiteIsNotToldAgainWhenTheGameChangesItsLabel() {
        val w = SiteWatcher()
        w.read(0, emptyList())
        w.read(5, listOf(site(1, "input")))
        assertEquals(1, w.read(10, listOf(site(1, "input"))).size)
        // 13 hours later the label changes while it is still at 0
        w.read(13 * 60, listOf(site(1, "input")))
        w.read(13 * 60 + 5, listOf(site(1, "staffing")))
        assertTrue(w.read(13 * 60 + 10, listOf(site(1, "staffing"))).isEmpty())
        assertTrue(w.read(13 * 60 + 15, listOf(site(1, "staffing"))).isEmpty())
        // it runs, then really stops again: told
        w.read(14 * 60, listOf(site(1, "", output = 100.0)))
        w.read(14 * 60 + 5, listOf(site(1, "input")))
        assertEquals(1, w.read(14 * 60 + 10, listOf(site(1, "input"))).size)
        // saved state from before has no told list: a stopped site in it counts as told
        val old = SiteWatcher.restore("""{"seeded":true,"stalls":{"1":{"r":"input/stopped","n":9}},"announced":{},"slow":{},"noCrew":[]}""")
        old.read(0, listOf(site(1, "staffing")))
        assertTrue(old.read(5, listOf(site(1, "staffing"))).isEmpty())
    }

    // ---- item 10
    @Test fun makingNothingIsStoppedAndASingleSiteBodyIsJustTheReason() { // d7: was "under 1% is stopped"; a trickle is now just slowed
        val w = SiteWatcher()
        w.read(0, emptyList())
        w.read(5, listOf(site(1, "power", output = 0.0)))
        val a = w.read(10, listOf(site(1, "power", output = 0.0))).single()
        assertEquals("site_stopped", a.kind)
        assertEquals("Refinery (Aluminium) stopped at Callisto B", a.title)
        assertEquals("Not enough power.", a.text)
        assertFalse(a.title, a.title.contains("0%"))
        val w2 = SiteWatcher()
        w2.read(0, emptyList())
        w2.read(5, listOf(site(1, "mystery"), site(2, "keepLimitX", good = "steel")))
        val t = w2.read(10, listOf(site(1, "mystery"), site(2, "keepLimitX", good = "steel"))).single().text
        assertTrue(t, t.contains("• Mystery:") && t.contains("• Keep limit x:"))
    }
}
