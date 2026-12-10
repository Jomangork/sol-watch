package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d13: the "Needs attention" lines (live conditions), crew pods to stations, standing routes as a hint only. */
class D13Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)
    private val now = clock.realMsFor(12500.0)
    private val names = mapOf("io/outpost1" to "Outpost One", "LEO" to "Low Earth orbit")

    private fun company(crew: Double, netDays: Double?, needed: Int = 3, place: String = "io/outpost1"): String =
        """{"sustainment":[{"placeId":"$place","crew":$crew,"needed":$needed,"supplies":{"held":1,"drawPerDay":0.027,"netDaysLeft":${netDays ?: "null"}}}]}"""

    @Test
    fun theBoardKeepsGroupsApartClearsThemAndSurvivesARestart() {
        val store = MemoryStore()
        val b = AttentionBoard(store)
        b.set("crew", listOf(AttentionLine("crew", "A", "x")), now)
        b.set("gap", listOf(AttentionLine("gap", "B", "y")), now)
        assertEquals(listOf("A", "B"), b.lines().map { it.title })
        b.set("crew", emptyList(), now + 1)
        assertEquals(listOf("B"), b.lines().map { it.title })
        assertEquals(listOf("B"), AttentionBoard(store).lines().map { it.title }) // saved
        val parsed = AttentionParse.parse(b.json())!!
        assertEquals(now + 1, parsed.first)
        assertEquals("y", parsed.second.single().text)
    }

    @Test
    fun crewLinesAppearWhileSuppliesAreOutAndGoWhenTheyAreBack() {
        val r = CrewRisk(MemoryStore())
        r.update(company(20.0, 0.0), names, clock, now)
        assertEquals("Organic supplies out at Outpost One", r.attentionLines().single().title)
        assertTrue(r.attentionLines().single().text.contains("20 crew, 3 jobs"))
        r.update(company(18.0, 0.0), names, clock, now + 60_000)
        assertEquals("Crew leaving Outpost One: 20 down to 18", r.attentionLines().single().title)
        r.update(company(18.0, 900.0), names, clock, now + 120_000)
        assertTrue(r.attentionLines().isEmpty()) // supplies back: nothing to act on
        r.update(company(17.0, 900.0), names, clock, now + 20 * 60_000)
        assertEquals("Crew still leaving Outpost One", r.attentionLines().single().title)
        r.update(company(17.0, 900.0), names, clock, now + 5L * 3_600_000L) // the 3 game days are over
        assertTrue(r.attentionLines().isEmpty())
    }

    @Test
    fun aSuppliesGapIsListedOnlyWhileNothingInTimeCoversIt() {
        val body = company(20.0, 24.0) // 24 game days left = 24 real hours
        assertEquals("Organic supplies running out at Outpost One", SupplyOutlook.gapLines(body, emptyList(), names, clock, now).single().title)
        val inTime = listOf(Delivery("io/outpost1", 12510.0, 500.0, "pod"))
        assertTrue(SupplyOutlook.gapLines(body, inTime, names, clock, now).isEmpty())
        val tooLate = listOf(Delivery("io/outpost1", 12530.0, 500.0, "pod"))
        assertTrue(SupplyOutlook.gapLines(body, tooLate, names, clock, now).single().text.contains("after the supplies run out"))
        assertTrue(SupplyOutlook.gapLines(company(20.0, 200.0), emptyList(), names, clock, now).isEmpty()) // more than 72 h away
        assertTrue(SupplyOutlook.gapLines(company(20.0, null), emptyList(), names, clock, now).isEmpty()) // production keeps up
        val hint = SupplyOutlook.gapLines(body, emptyList(), names, clock, now, mapOf("io/outpost1" to listOf(7L))).single()
        assertTrue(hint.text, hint.text.contains("cannot time it"))
    }

    @Test
    fun standingRoutesThatLoadCrewSuppliesAreFoundByPlace() {
        val body = """{"industry":{"vehicles":[
            {"id":5,"kind":"surface_train","stops":[{"placeId":"ganymede/e","load":{"goodId":"crew_supplies","qty":100,"also":[{"goodId":"lithium","qty":200}]}},{"placeId":"ganymede/a","load":null}]},
            {"id":6,"kind":"train","stops":[{"placeId":"carajas","load":{"goodId":"avionics","qty":60,"also":[{"goodId":"supplies","qty":100}]}}]},
            {"id":7,"kind":"train","stops":null}]}}"""
        val m = SupplyDeliveries.standingCarriers(body)
        assertEquals(listOf(5L), m["ganymede/a"])
        assertEquals(listOf(5L), m["ganymede/e"])
        assertTrue("carajas" !in m)
    }

    private fun pod(id: Long, dest: String, site: String = "", crew: Int = 0, supplies: Double = 0.0, status: String = "transit") =
        CraftMission(id, 22, "p$id", status, dest, 0.0, 0.0, 0.0, "", false, "", "crew_pod", site, crew, supplies)

    @Test
    fun aCrewPodToAStationUsesItsDestinationButOnlyForAListedPlace() {
        val days = mapOf("LEO" to 0.0, "io/outpost1" to 50.0)
        val a = CrewOrganics.alerts(listOf(pod(1, "LEO", crew = 12)), 22, days, names, clock, now).single()
        assertTrue(a.title, a.title.contains("Low Earth orbit"))
        // a supplies pod to the same station covers it
        assertTrue(CrewOrganics.alerts(listOf(pod(1, "LEO", crew = 12), pod(2, "LEO", supplies = 200.0)), 22, days, names, clock, now).isEmpty())
        // crew heading to a place `/company` does not list (for example home to Earth) is never flagged
        assertTrue(CrewOrganics.alerts(listOf(pod(3, "earth", crew = 5)), 22, days, names, clock, now).isEmpty())
        // a site pod still works as before
        assertEquals(1, CrewOrganics.alerts(listOf(pod(4, "io", site = "io/outpost1", crew = 5)), 22, mapOf("io/outpost1" to 2.0), names, clock, now).size)
    }

    @Test
    fun incomingFleetLinesListOnlyRivalArmedFleetsHeadedForUs() {
        val ctx = CombatContext(
            myId = 22, friends = setOf(22L, 23L), ourPlaces = setOf("ganymede/b"), warUnits = setOf("cruiser"),
            unitNames = mapOf("cruiser" to "Cruiser"), placeNames = mapOf("ganymede/b" to "Ganymede base"), placeBodies = mapOf("ganymede/b" to "ganymede"),
            companyNames = mapOf(51L to "Rival Co"), marked = false,
        )
        fun move(id: Int, company: Int, to: String, units: String) =
            """{"id":$id,"companyId":$company,"fromId":"callisto/b","toId":"$to","units":$units,"departDay":12499.0,"arriveDay":12503.5}"""
        val data = CombatParse.fleetMap(
            """{"fleetMoves":[${move(1, 51, "ganymede/b", """{"cruiser":2}""")},${move(2, 23, "ganymede/b", """{"cruiser":2}""")},${move(3, 51, "ganymede/b", """{"mining_ship":1}""")},${move(4, 51, "elsewhere", """{"cruiser":1}""")}],"battles":[],"sieges":[],"engagements":[],"wrecks":[]}""",
        )
        val lines = incomingFleetLines(data, ctx, clock, now)
        assertEquals(1, lines.size)
        assertTrue(lines[0].title, lines[0].title.contains("Ganymede base"))
        assertTrue(lines[0].text, lines[0].text.contains("Rival Co"))
        assertTrue(incomingFleetLines(CombatParse.fleetMap("""{"fleetMoves":[],"battles":[],"sieges":[]}"""), ctx, clock, now).isEmpty())
    }
}
