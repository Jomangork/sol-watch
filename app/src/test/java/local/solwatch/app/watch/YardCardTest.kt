package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ships-being-built card (fake data shaped like the real LEO builds of 2026-12-12). */
class YardCardTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val hour = 3_600_000L
    private val now = clock.realMsFor(12_730.2)
    private val units = mapOf("seed_ship" to "Seed ship", "dreadnought" to "Dreadnought")
    private val places = mapOf("LEO" to "LEO station", "EML3" to "Lagrange yard")

    private fun body(vararg builds: String) = """{"fleets":[],"unitBuilds":[${builds.joinToString(",")}],"unitRefits":[]}"""
    private fun seed(id: Int, start: Double, ready: Double) =
        """{"id":$id,"placeId":"LEO","unitId":"seed_ship","count":1,"startDay":$start,"readyDay":$ready}"""
    private val leo = body(seed(321, 12697.96, 12757.96), seed(323, 12718.83, 12770.83), seed(324, 12723.06, 12775.06))
    private val waitingDread = """{"id":262,"placeId":"EML3","unitId":"dreadnought","count":1,"startDay":9999961,"readyDay":10000000,"waiting":true}"""

    private fun card(b: String, spare: Map<String, Double>?) = YardCard.places(YardParse.parse(b), spare, units, places, clock)

    @Test
    fun skeletonIsThirtyPercentRoundedUpAndMatchesTheApiChatTable() {
        val expected = mapOf(
            "escort" to 4, "q_ship" to 8, "corvette" to 9, "cruiser" to 27, "assault_carrier" to 51, "battlecruiser" to 54, "battleship" to 105,
            "dreadnought" to 180, "repair_ship" to 18, "fast_auxiliary" to 12, "mining_ship" to 6, "refinery_ship" to 6, "seed_ship" to 24,
            "long_hull" to 24, "light_hugger" to 4, "ram_tug" to 2, "cradle_ship" to 2, "tug" to 1, "light_freighter" to 1, "freighter" to 2, "heavy_freighter" to 2,
        )
        for ((k, v) in expected) assertEquals(k, v, ShipCrew.skeleton(k))
        assertNull(ShipCrew.skeleton("mystery"))
        assertEquals(0, ShipCrew.full("crew_pod")); assertEquals(0, ShipCrew.skeleton("crew_pod"))   // d22
    }

    @Test
    fun theThreeLeoSeedShipsAreOnePlaceWithCrewCovered() {
        val p = card(leo, mapOf("LEO" to 443.9)).single()
        assertEquals("LEO station", p.name)
        assertEquals(3, p.builds.size)
        assertEquals(CrewState.COVERED, p.crew) // 443.9 spare against 3 x 80 x 1.25 = 300
        assertFalse(p.problem)
        assertEquals(clock.realMsFor(12_757.96), p.firstReadyMs)
        assertEquals(clock.realMsFor(12_775.06), p.lastReadyMs)
    }

    @Test
    fun crewTightAndShortFollowTheSkeletonLine() {
        assertEquals(CrewState.TIGHT, card(leo, mapOf("LEO" to 100.0)).single().crew) // 72 skeletons fit, 300 does not
        val s = card(leo, mapOf("LEO" to 50.0)).single()
        assertEquals(CrewState.SHORT, s.crew)
        assertEquals(22, s.shortBy)
        assertTrue(s.problem)
        assertEquals(CrewState.UNKNOWN, card(leo, null).single().crew) // no crew data: no line
        assertEquals(CrewState.UNKNOWN, card(leo, emptyMap()).single().crew)
    }

    @Test
    fun anUnknownShipClassMakesTheCrewLineUnknownNotAGuess() {
        val b = body("""{"id":1,"placeId":"LEO","unitId":"mystery","count":1,"startDay":12700.0,"readyDay":12760.0}""")
        assertEquals(CrewState.UNKNOWN, card(b, mapOf("LEO" to 999.0)).single().crew)
    }

    @Test
    fun aWaitingBuildHasNoTimesAndIsAProblem() {
        val p = card(body(waitingDread), mapOf("EML3" to 0.0)).single()
        val b = p.builds.single()
        assertTrue(b.waiting)
        assertNull(b.readyMs)
        assertNull(p.firstReadyMs)
        assertTrue(p.problem)
        // the placeholder alone (no flag) is also read as waiting
        val q = card(body("""{"id":9,"placeId":"EML3","unitId":"dreadnought","count":1,"startDay":9999961,"readyDay":10000000}"""), null).single()
        assertTrue(q.builds.single().waiting)
    }

    @Test
    fun problemPlacesComeFirstThenTheSoonest() {
        val ok = """{"id":5,"placeId":"moon","unitId":"seed_ship","count":1,"startDay":12700.0,"readyDay":12731.0}"""
        val list = card(body(ok, seed(321, 12697.96, 12757.96), waitingDread), mapOf("LEO" to 500.0, "moon" to 500.0))
        assertEquals(listOf("EML3", "moon", "LEO"), list.map { it.placeId })
    }

    @Test
    fun progressIsWeightedAndMergedRowsJoinTheSameShip() {
        val p = card(leo, null).single()
        val pr = p.progress(now)!!
        assertTrue(pr in 0.25f..0.55f)
        val same = body(seed(1, 12700.0, 12760.0), seed(2, 12700.0, 12760.0), seed(3, 12701.0, 12770.0))
        val m = card(same, null).single().merged()
        assertEquals(2, m.size)
        assertEquals(2, m.first().count)
        assertNull(card(body(waitingDread), null).single().progress(now))
    }

    @Test
    fun theCardSurvivesTheSavedJson() {
        val a = card(leo + "", mapOf("LEO" to 50.0)) + card(body(waitingDread), null)
        val back = YardCard.parse(YardCard.toJson(a))!!
        assertEquals(a, back)
        assertNull(YardCard.parse(null))
        assertNull(YardCard.parse("not json"))
    }

    @Test
    fun theTwoAlertsFireOncePerSituation() {
        val w = YardCardWatcher()
        val short = card(leo, mapOf("LEO" to 50.0)) + card(body(waitingDread), null)
        // d55: the very first look is quiet (what is already waiting or short is on the card)
        assertTrue(w.update(short, clock, now).isEmpty())
        // a new waiting build and a new short set are announced, once
        val waiting2 = waitingDread.replace("\"id\":262", "\"id\":263")
        val more = short + card(body(waiting2), null)
        val first = w.update(more, clock, now)
        assertEquals(listOf("yard_parts_wait"), first.map { it.kind })
        assertTrue(w.update(more, clock, now + hour).isEmpty())
        val shortAgain = card(leo + "", mapOf("LEO" to 50.0))
        assertTrue(shortAgain.isNotEmpty())
        assertNotNull(Notify0.kind("yard_crew_short"))
        assertNotNull(Notify0.kind("yard_parts_wait"))
    }

    @Test
    fun whatItHasToldSurvivesARestartAndAFreshWatcherIsQuietOnce() {
        val w = YardCardWatcher()
        val a = card(body(waitingDread), null)
        assertTrue(w.update(a, clock, now).isEmpty())
        val b = a + card(body(waitingDread.replace("\"id\":262", "\"id\":264")), null)
        assertEquals(1, w.update(b, clock, now).size)
        val back = YardCardWatcher.restore(w.snapshotJson())
        assertTrue(back.update(b, clock, now + hour).isEmpty()) // restart: no second buzz
        val none = YardCardWatcher.restore("not json")
        assertTrue(none.update(b, clock, now).isEmpty()) // nothing saved: quiet first look
    }

    @Test
    fun theQuietFirstLookWaitsUntilTheCrewNumbersAreRead() {
        val w = YardCardWatcher()
        // first look: crew spare not read yet (every place unknown): nothing alerts, and the look does not count as done
        assertTrue(w.update(card(leo, null), clock, now, crewKnown = false).isEmpty())
        // the crew numbers arrive: a place that is already short is noted quietly (this is the first real look)
        assertTrue(w.update(card(leo, mapOf("LEO" to 50.0)), clock, now, crewKnown = true).isEmpty())
        // and it is not announced afterwards either
        assertTrue(w.update(card(leo, mapOf("LEO" to 50.0)), clock, now + hour, crewKnown = true).isEmpty())
    }

    @Test
    fun craftBuildsDoNotChangeTheCrewKeyAfterARestart() {
        val craft = """{"id":${YardParse.CRAFT_ID_OFFSET + 5},"placeId":"LEO","unitId":"freighter","count":1,"startDay":12700,"readyDay":12760}"""
        val spare = mapOf("LEO" to 50.0)
        val warOnly = card(leo, spare)
        val withCraft = card(body(seed(321, 12697.96, 12757.96), seed(323, 12718.83, 12770.83), seed(324, 12723.06, 12775.06), craft), spare)
        val w = YardCardWatcher()
        w.update(warOnly, clock, now) // quiet first look
        val newShort = card(body(seed(400, 12697.96, 12757.96), seed(401, 12718.83, 12770.83), seed(402, 12723.06, 12775.06)), spare)
        assertEquals(listOf("yard_crew_short"), w.update(newShort, clock, now).map { it.kind })
        val back = YardCardWatcher.restore(w.snapshotJson())
        // after a restart the craft builds are missing at first, then they load: no repeat either way
        assertTrue(back.update(newShort, clock, now + hour).isEmpty())
        val craftLater = card(body(seed(400, 12697.96, 12757.96), seed(401, 12718.83, 12770.83), seed(402, 12723.06, 12775.06), craft), spare)
        assertTrue(back.update(craftLater, clock, now + 2 * hour).isEmpty())
        assertTrue(withCraft.isNotEmpty())
    }

    @Test
    fun aBuildWithNoReadyDayIsShownAsWaitingButRaisesNoAlert() {
        val noDay = """{"id":270,"placeId":"EML3","unitId":"dreadnought","count":1,"startDay":12700,"readyDay":null}"""
        val w = YardCardWatcher()
        w.update(card(body(waitingDread), null), clock, now)
        val p = card(body(noDay), null)
        assertTrue(w.update(p, clock, now).isEmpty())
        assertTrue(YardCard.parse(YardCard.toJson(p))!!.single().builds.single().unknownTime)
    }

    @Test
    fun theWaitingFlagSurvivesTheYardSnapshot() {
        val w = YardWatcher()
        w.update(YardParse.parse(body(waitingDread)), units, places, clock, now)
        val back = YardWatcher.restore(w.snapshotJson())
        assertTrue(back.items().single().waiting)
    }

    // d21: craft builds from /industry vehicleBuilds (shape of the real 2026-12-14 sample: six heavy freighters at Ganymede orbit)
    private fun freighters(n: Int) = """{"industry":{"vehicleBuilds":[${(0 until n).joinToString(",") { """{"id":${328 + it},"placeId":"orbit/ganymede","kind":"heavy_freighter","orderedDay":12760.74,"readyDay":12781.74}""" }}]}}"""

    @Test
    fun craftBuildsFromIndustryJoinTheCardWithTheirCrew() {
        val craft = YardParse.craftBuilds(freighters(6))!!
        assertEquals(6, craft.size)
        assertTrue(craft.all { it.kind == "build" && it.unitId == "heavy_freighter" && it.id > YardParse.CRAFT_ID_OFFSET })
        val all = YardCard.places(YardParse.parse(leo) + craft, mapOf("LEO" to 443.9, "orbit/ganymede" to 20.0), units, places, clock)
        val g = all.single { it.placeId == "orbit/ganymede" }
        assertEquals(6, g.builds.size)
        assertEquals("Heavy freighter", g.builds.first().name)
        assertEquals(clock.realMsFor(12781.74), g.firstReadyMs)
        assertNotNull(g.progress(now))
        // 6 x full crew 6 = 36; skeleton 6 x 2 = 12; 20 spare is between: tight
        assertEquals(CrewState.TIGHT, g.crew)
        assertEquals(2, all.size)   // the LEO seed ships stay their own place
    }

    @Test
    fun refitsShowOnTheCardButNotInTheCrewCount() {
        // d23: the owner wants refits on the card; one refit alone at a place gives no crew line
        val b = """{"fleets":[],"unitBuilds":[],"unitRefits":[{"id":77,"placeId":"orbit/ganymede","unitId":"fast_auxiliary","count":1,"ships":["Logwood-8"],"readyDay":12800.5}]}"""
        val p = YardCard.places(YardParse.parse(b) + YardParse.parse(leo), mapOf("orbit/ganymede" to 0.0, "LEO" to 443.9), units, places, clock)
        val g = p.single { it.placeId == "orbit/ganymede" }
        val r = g.builds.single()
        assertTrue(r.refit)
        assertEquals("Refit: Logwood-8 (Fast auxiliary)", r.name)
        assertEquals(clock.realMsFor(12800.5), r.readyMs)
        assertEquals(CrewState.UNKNOWN, g.crew)          // no new crew needed: no "short of crew" for a 0-spare place
        assertFalse(g.problem)
        assertEquals(CrewState.COVERED, p.single { it.placeId == "LEO" }.crew)
        // saved and read back with the refit mark
        assertTrue(YardCard.parse(YardCard.toJson(p))!!.single { it.placeId == "orbit/ganymede" }.builds.single().refit)
    }

    @Test
    fun freighterRefitsComeFromTheCompanyWorkBills() {
        // d23: shape of the real 2026-12-15 `/company` sample (six Logwood refits at Ganymede orbit)
        val body = """{"workBills":[{"kind":"vehicle_refit","ref":"2804","what":"the refit of Logwood-8","where":"at our station in Ganymede orbit","placeId":"orbit/ganymede","readyDay":12806.2996,"queued":0},
            {"kind":"site","ref":"9","what":"Level 10 of our water ice mine","placeId":"x","readyDay":12800.0}]}"""
        val r = YardParse.craftRefits(body).single()
        assertEquals("refit", r.kind)
        assertEquals(YardParse.CRAFT_REFIT_OFFSET + 2804, r.id)
        val p = YardCard.places(listOf(r), mapOf("orbit/ganymede" to 0.0), units, places, clock).single()
        assertEquals("Refit: Logwood-8", p.builds.single().name)
        assertEquals(clock.realMsFor(12806.2996), p.builds.single().readyMs)
        assertEquals(CrewState.UNKNOWN, p.crew)
    }

    @Test
    fun noVehicleBuildsListMeansNullAndAnEmptyListMeansNone() {
        assertNull(YardParse.craftBuilds("""{"industry":{}}"""))
        assertEquals(0, YardParse.craftBuilds("""{"industry":{"vehicleBuilds":[]}}""")!!.size)
    }
}

private object Notify0 {
    fun kind(id: String) = AlertKinds.all.firstOrNull { it.id == id }
}
