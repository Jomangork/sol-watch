package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** d27: quieter and clearer alerts (queue repeats, waiting builds, merged incoming fleets, life support wording, open-space wording). Shapes are from real samples (18 Dec 2026). */
class D27Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val now = clock.realMsFor(12_100.0)

    // ---- queue_blocked: a shrinking number is the same blocked item ----
    private fun body(queues: String) = """{"facilities":{"hq":13},"queues":$queues,"sustainment":[]}"""
    private fun arsia(n: String) = """{"id":10892,"list":"build:mars/d","action":{"kind":"build","placeId":"mars/d"},"reason":"Short of $n t of fusion fuel at our outpost at Arsia Mons. Nothing of ours is bringing it"}"""

    @Test fun aShrinkingShortfallIsTheSameBlockedItemAndStaysQuiet() {
        val w = CompanyWatcher()
        w.update(body("[]"), emptyMap(), clock, now)
        assertEquals(1, w.update(body("[${arsia("5,886")}]"), emptyMap(), clock, now + 60_000).size)
        assertTrue(w.update(body("[${arsia("5,885")}]"), emptyMap(), clock, now + 700_000).isEmpty())
        assertTrue(w.update(body("[${arsia("5,868")}]"), emptyMap(), clock, now + 3_000_000).isEmpty())
        // after a restart the saved reason still counts
        val r = CompanyWatcher.restore(w.snapshotJson())
        assertTrue(r.update(body("[${arsia("5,860")}]"), emptyMap(), clock, now + 4_000_000).isEmpty())
    }

    @Test fun aDifferentCauseIsAnnouncedAndIdenticalLinesAreCountedOnce() {
        val w = CompanyWatcher()
        w.update(body("[]"), emptyMap(), clock, now)
        val pod = { id: Int, free: Int -> """{"id":$id,"list":"launch","action":{"kind":"launch","request":{"name":"Crew pod to Ganymede","statement":"on Titanus III"}},"reason":"Your station in Ganymede orbit has room for 406 people, with $free of it free and 256 already on their way."}""" }
        val a = w.update(body("[${pod(1, 2)},${pod(2, 2)},${pod(3, 2)}]"), emptyMap(), clock, now + 60_000).single()
        assertEquals("3 queued actions blocked", a.title)
        assertEquals(1, a.text.lines().size)
        assertTrue(a.text, a.text.contains("(\u00d73)"))
        assertTrue("free room 1, 0 is the same cause", w.update(body("[${pod(1, 1)},${pod(2, 1)},${pod(3, 0)}]"), emptyMap(), clock, now + 900_000).isEmpty())
        assertEquals("a new cause is new", 1, w.update(body("[${arsia("5,000")}]"), emptyMap(), clock, now + 1_800_000).size)
    }

    // ---- waiting builds ----
    @Test fun aBuildWaitingForPartsSaysSoInsteadOfAFakeReadyTime() {
        val body = """{"unitBuilds":[{"id":329,"placeId":"EML1","unitId":"battlecruiser","count":2,"startDay":9999977,"readyDay":10000000,"waiting":true,"partsWait":true}]}"""
        val w = YardWatcher()
        w.update(emptyList(), emptyMap(), emptyMap(), clock, now)
        val a = w.update(YardParse.parse(body), mapOf("battlecruiser" to "Battlecruiser"), mapOf("EML1" to "Earth-Moon L1"), clock, now + 60_000).single()
        assertEquals("build_started", a.kind)
        assertTrue(a.text, a.text.contains("Waiting for parts."))
        assertFalse(a.text, a.text.contains("Ready in"))
    }

    // ---- life support wording ----
    @Test fun aShareJustUnderOneHundredPercentIsNotPrintedAsOneHundred() {
        assertEquals("99.8", PowerWatcher.pctText(0.9985))
        assertEquals("99.5", PowerWatcher.pctText(0.995))
        assertEquals("99.9", PowerWatcher.pctText(0.99999 - 0.00001)) // never rounds up to 100
        assertEquals("100", PowerWatcher.pctText(1.0))
        assertEquals("94", PowerWatcher.pctText(0.94))
        assertEquals("50", PowerWatcher.pctText(0.5))
    }

    // ---- incoming fleets: ship types counted, one alert per company and route ----
    private val ctx = CombatContext(
        myId = 22, friends = setOf(22L), ourPlaces = setOf("orbit/mars"),
        warUnits = setOf("corvette", "cruiser"),
        unitNames = mapOf("corvette" to "Corvette", "fast_auxiliary" to "Fast auxiliary"), placeNames = mapOf("orbit/mars" to "Mars orbit station"),
        placeBodies = mapOf("orbit/mars" to "mars"), companyNames = mapOf(15L to "Random Sums"), marked = false,
    )

    private fun mv(id: Int, units: String, arrive: Double) =
        """{"id":$id,"companyId":15,"fromId":"seg/mars:high","toId":"orbit/mars","units":$units,"departDay":12099.0,"arriveDay":$arrive}"""

    private fun fleetMap(vararg m: String) = CombatParse.fleetMap("""{"fleetMoves":[${m.joinToString(",")}],"battles":[],"sieges":[],"engagements":[],"wrecks":[]}""")

    @Test fun threeSmallFleetsFromOneCompanyAreOneAlertWithTheShipTypesCounted() {
        val w = CombatWatcher()
        val a = w.update(
            fleetMap(mv(1, """{"corvette":1,"fast_auxiliary":1}""", 12101.5), mv(2, """{"corvette":1,"fast_auxiliary":1}""", 12101.6), mv(3, """{"corvette":1}""", 12101.4)),
            ctx, clock, now,
        ).single()
        assertEquals("incoming_fleet", a.kind)
        assertEquals(Priority.URGENT, a.priority)
        assertTrue(a.text, a.text.contains("Random Sums is sending 3 Corvette, 2 Fast auxiliary from Mars high orbit to our Mars orbit station."))
        assertTrue(a.text, a.text.contains("Arrive in 1 h 23 min to 1 h 36 min."))
        assertFalse(a.text, a.text.contains("seg/"))
        assertTrue("each move is remembered", w.update(fleetMap(mv(1, """{"corvette":1,"fast_auxiliary":1}""", 12101.5)), ctx, clock, now + 60_000).isEmpty())
    }

    @Test fun aFleetOfSupportShipsOnlyStillGivesNoAlertAndAShuttleShowsItsSupportShip() {
        val w = CombatWatcher()
        assertTrue(w.update(fleetMap(mv(5, """{"fast_auxiliary":2}""", 12101.5)), ctx, clock, now).isEmpty())
        val a = w.update(fleetMap(mv(6, """{"fast_auxiliary":1,"corvette":1}""", 12101.5)), ctx, clock, now + 60_000).single()
        assertTrue(a.text, a.text.contains("sending 1 Corvette, 1 Fast auxiliary from"))
    }

    // ---- names and wording for places ----
    @Test fun codesForOrbitStretchesAndOpenSpaceAreReadable() {
        assertEquals("Mars high orbit", placeText("seg/mars:high", emptyMap()))
        assertEquals("open space near the Sun", placeText("pt:sun:0.967:158.86:0.065", emptyMap()))
    }

    @Test fun aFleetReachingOpenSpaceWithTheSeedShipIsTheEndOfTheClimbOut() {
        val w = TripWatcher(true, 15)
        val seed = TripItem("3972", "1 Assault carrier, 1 Seed ship", "open space near the Sun", "Earth Orbit Station", clock.gameDayAt(now) + 0.2)
        w.update(listOf(seed), clock, now)
        val soon = w.update(listOf(seed), clock, now + 60_000)
        assertTrue(soon.joinToString { it.title }, soon.isEmpty() || soon.any { it.title.contains("reaches open space near the Sun soon (end of the climb-out)") })
        val landed = w.update(emptyList(), clock, now + 20 * 60_000).single()
        assertEquals("Our fleet reached open space near the Sun (end of the climb-out)", landed.title)
        val other = TripItem("9", "2 Escort", "Mars orbit", "LEO", clock.gameDayAt(now) + 0.2)
        val w2 = TripWatcher(true, 15); w2.update(listOf(other), clock, now)
        assertEquals("Our fleet landed at Mars orbit", w2.update(emptyList(), clock, now + 20 * 60_000).single().title)
    }
}
