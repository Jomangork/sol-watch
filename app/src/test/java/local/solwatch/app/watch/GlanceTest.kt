package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlanceTest {
    // The shape of a real /me reply (prototype/samples/me.json), money in millions of dollars.
    private val meJson = """{"id":22,"registration":"UEG-0022","name":"Joman-Nomos Conglomerate","color":"#ffffff","status":"active","score":20334,
        "money":77248.03,"rp":105509.1,"incomeRate":830.19,"rpRate":3021.27,"settledDay":12171.0,"foundedDay":11020.3,"allianceId":6,"gameDay":12171.036}"""

    // 1 game day = 1 real hour: epoch at real ms 0 = game day 12000.
    private val clock = GameClock(0L, 12000.0, 24.0)
    private fun ms(day: Double) = clock.realMsFor(day)

    @Test
    fun meReadsTheCompanyAndItsMoney() {
        val me = GlanceParse.me(meJson)!!
        assertEquals(22L, me.id)
        assertEquals("Joman-Nomos Conglomerate", me.name)
        assertEquals(77248.03, me.money!!, 0.001)
        assertEquals(830.19, me.incomeRate!!, 0.001)
    }

    @Test
    fun brokenOrIdlessMeGivesNull() {
        assertNull(GlanceParse.me("not json"))
        assertNull(GlanceParse.me("{\"name\":\"x\"}"))
    }

    @Test
    fun moneyNowIsTheSettledFigurePlusIncomeSinceThen() {
        val me = GlanceParse.me(meJson)!!
        val now = ms(12172.0) // one game day after settlement
        val g = Glance.build(now, me, null, null, null, clock) { it }
        assertEquals(77248.03 + 830.19 * (12172.0 - 12171.0), g.moneyMillions!!, 0.01)
        assertEquals("Joman-Nomos Conglomerate", g.company)
    }

    @Test
    fun researchProgressRunsFromStartToFinish() {
        val me = GlanceParse.me(meJson)!!
        val job = ResearchJob("cluster_warheads", 12000.0, 12100.0, "normal")
        val g = Glance.build(ms(12030.0), me, job, "Cluster Warheads", null, clock) { it }
        assertEquals("Cluster Warheads", g.research!!.name)
        assertEquals(0.3, g.research!!.progress!!, 0.001)
        assertEquals(ms(12100.0), g.research!!.doneMs)
        val done = Glance.build(ms(12200.0), me, job, null, null, clock) { it }
        assertEquals(1.0, done.research!!.progress!!, 0.0)
        assertEquals("cluster_warheads", done.research!!.name) // no friendly name known: the id
    }

    @Test
    fun onlyOurCraftInFlightAreListedSoonestFirst() {
        val me = GlanceParse.me(meJson)!!
        fun m(id: Long, co: Long, name: String, dest: String, launch: Double, arrive: Double, outcome: String = "") =
            CraftMission(id, co, name, "transit", dest, launch, arrive, arrive, outcome, false, "")
        val craft = listOf(
            m(1, 22, "Coyote-5", "philomela", 12000.0, 12100.0),
            m(2, 22, "Coyote-3", "jupiter", 12000.0, 12011.0),
            m(3, 99, "Someone else", "mars", 12000.0, 12005.0),   // not ours
            m(4, 22, "Already landed", "moon", 12000.0, 12009.0, outcome = "success"),
            m(5, 22, "Not launched yet", "moon", 12020.0, 12030.0),
            m(6, 22, "Arrived", "moon", 11990.0, 12009.0),        // arrival already passed
        )
        val g = Glance.build(ms(12010.0), me, null, null, craft, clock) { GlanceText.tidy(it) }
        assertEquals(2, g.tripsUnderWay)
        assertEquals(listOf("Coyote-3", "Coyote-5"), g.trips.map { it.name })
        assertEquals(listOf("Jupiter", "Philomela"), g.trips.map { it.to })
        assertEquals(ms(12011.0), g.trips[0].atMs)
    }

    @Test
    fun withoutAnyReadsTheGlanceIsEmptyNotBroken() {
        val g = Glance.build(1000L, null, null, null, null, null) { it }
        assertNull(g.moneyMillions)
        assertNull(g.research)
        assertEquals(0, g.tripsUnderWay)
        assertEquals("", g.company)
    }

    @Test
    fun moneyAndIncomeReadLikeTheGame() {
        assertEquals("\$662M", GlanceText.money(662.0))
        assertEquals("\$50B", GlanceText.money(50150.0)) // d36: Home's format
        assertEquals("\$50.15B", GlanceText.moneyPrecise(50150.0))
        assertEquals("\$84B", GlanceText.money(84200.0))
        assertEquals("+\$1.10B/day", GlanceText.income(1100.0))
        assertEquals("-\$250M/day", GlanceText.income(-250.0))
    }

    @Test
    fun timeLeftIsShort() {
        assertEquals("now", GlanceText.left(0))
        assertEquals("35m", GlanceText.left(35 * 60_000L))
        assertEquals("9h 42m", GlanceText.left((9 * 60 + 42) * 60_000L))
        assertEquals("4d", GlanceText.left(96 * 3_600_000L))
    }

    @Test
    fun anIdWithUnderscoresBecomesPlainWords() {
        assertEquals("Churyumov Gerasimenko", GlanceText.tidy("churyumov_gerasimenko"))
        assertEquals("Jupiter", GlanceText.tidy("jupiter"))
        assertTrue(GlanceText.tidy("").isEmpty())
        assertNotNull(GlanceText.tidy("a_b"))
    }
}
