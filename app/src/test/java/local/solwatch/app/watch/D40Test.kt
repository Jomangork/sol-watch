package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Dashboard's reader, with the live `/factions` numbers of 2026-12-06 (they matched the game's own screens). */
class D40Test {
    private val body = """{"standing":{"concord":10.19,"zvezda":12.71,"wsa":59.2,"mars_republic":-35.87,"belt_compact":-75.8,"morningstar":96.6},
      "uegStanding":89.96,"uegTier":"guardian",
      "terraform":[{"worldId":"mars","step":0,"phase":"research","needs":{"rp":20000000,"money":1500000},"totals":{"money":150150,"rp":240000},
        "shares":[{"companyId":22,"share":1}],
        "survey":{"space":{"mapping":1743.44,"radio":110.55,"radar":776.12,"atmosphere":219.72},
          "ground":{"prospect":[0,0,0,0,0,30,30,0,0,0,30,30,30,0,30,0,30,30,0,0,30,0,30,0,0,0,0,0,0,0],
                    "seismic":[0,0,0,0,0,0,30,0,0,0,0,0,0,0,0,0,0,0,0,0,30,0,0,0,0,0,0,0,0,0],
                    "drill":[0,0,0,0,0,0,0,0,0,0,0,0,30,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0]}}}],
      "projects":[{"id":"sentinel_line","faction":"wsa","step":1,"share":0.06,"doneDay":null,"building":false}]}"""

    @Test fun matchesTheGameScreen() {
        val v = Dash.parse(Dash.json(body, 5L), 22L)!!
        val t = v.terraform.single()
        assertEquals("Survey", Dash.stepName(t.step))
        assertEquals(17, (Dash.fraction(t.mapping) * 100).toInt())  // game: Mapping 17%
        assertEquals(7, (Dash.fraction(t.radar) * 100).toInt())     // Subsurface radar 7%
        assertEquals(1, (Dash.fraction(t.radio) * 100).toInt())     // Radio survey 1%
        assertEquals(2, (Dash.fraction(t.atmosphere) * 100).toInt()) // Atmosphere sampling 2%
        assertEquals(Triple(10, 1, 2), Triple(t.prospect, t.drill, t.seismic)) // 10, 1 and 2 of 30 zones
        assertEquals(30, t.zones)
        assertEquals(1.0, t.ourShare!!, 0.0)
        assertEquals(0.012, t.researchFraction, 0.0001)             // 240,000 of 20,000,000
        assertEquals(0.1001, t.moneyFraction, 0.0001)               // $150B of $1500B
    }

    @Test fun standingsInTheGamesOrderAndUeg() {
        val v = Dash.parse(Dash.json(body, 5L))!!
        assertEquals(listOf("belt_compact", "concord", "mars_republic", "morningstar", "wsa", "zvezda"), v.standing.map { it.first })
        assertEquals("guardian", v.uegTier)
        assertNotNull(v.uegStanding)
        assertEquals("Sentinel line", Dash.projectName(v.projects.single().id))
        assertTrue(!v.projects.single().done)
    }

    @Test fun badInputIsNull() {
        assertEquals(null, Dash.json("not json", 0L))
        assertEquals(null, Dash.parse(null))
    }

    @Test fun bandsAndRanksFollowAlexsRules() {
        assertEquals(Band.RED, Dash.band(-50.0)); assertEquals(Band.ORANGE, Dash.band(-49.9)); assertEquals(Band.ORANGE, Dash.band(-10.0)); assertEquals(Band.GREY, Dash.band(-9.9)); assertEquals(Band.GREY, Dash.band(-6.0))
        assertEquals(Band.GREY, Dash.band(0.0)); assertEquals(Band.GREY, Dash.band(9.9)); assertEquals(Band.FRIENDLY, Dash.band(10.0)); assertEquals(Band.FRIENDLY, Dash.band(49.9)); assertEquals(Band.TRUSTED, Dash.band(50.0))
        assertEquals("Hostile", Dash.rank(-75.8)); assertEquals("Unfriendly", Dash.rank(-35.9)); assertEquals("Neutral", Dash.rank(5.0)); assertEquals("Neutral", Dash.rank(-6.0)); assertEquals("Unfriendly", Dash.rank(-10.0))
        assertEquals("Friendly", Dash.rank(10.2)); assertEquals("Friendly", Dash.rank(12.7)); assertEquals("Trusted", Dash.rank(59.2))
        assertEquals("Paragon", Dash.rank(96.6, 1052)); assertEquals("Partner", Dash.rank(80.0, 1052)); assertEquals("Trusted", Dash.rank(80.0, 0))
    }

    @Test fun standingListOrderAndCurrentProjects() {
        val v = Dash.parse(Dash.json(body.replace("\"projects\":[", "\"ourShares\":{\"morningstar\":{\"shares\":1052}},\"projects\":["), 5L))!!
        // d30: live standing, highest first, UEG last
        assertEquals(listOf("morningstar", "wsa", "zvezda", "concord", "mars_republic", "belt_compact", "ueg"), Dash.standingRows(v).map { it.id })
        assertEquals("Paragon", Dash.standingRows(v).first { it.id == "morningstar" }.rank)
        assertEquals("Guardian", Dash.standingRows(v).first { it.id == "ueg" }.rank)
        val m = Dash.standingRows(v).first { it.id == "morningstar" }
        assertEquals(Band.TOP, m.band); assertEquals("✦︎", m.mark)
        assertEquals(Band.TRUSTED, Dash.standingRows(v).first { it.id == "wsa" }.band); assertEquals("", Dash.standingRows(v).first { it.id == "wsa" }.mark)
        assertEquals("✧︎", Dash.markOf("Partner"))
        val ps = listOf(ProjectView("a", "wsa", 1, 0.06, false, false), ProjectView("b", "wsa", 2, 0.0, false, false), ProjectView("c", "zvezda", 1, 1.0, true, false), ProjectView("d", "zvezda", 2, 0.0, false, true))
        assertEquals(listOf("a", "d"), Dash.currentProjects(ps).map { it.id })
    }

    @Test fun fightBannerDateFromEarthFightDay() {
        val clock = GameClock(epochRealMs = 0L, epochGameDay = 12584.0, timeScale = 24.0)
        // the live value: 12639.97 on day 12584.04 is about 2 d 7 h away (the game's banner said 2d 7h)
        assertEquals(55.97 * 3_600_000, Dash.fightMs(Dash.eventsJson(12639.97, clock))!!.toDouble(), 1000.0)
        assertEquals(null, Dash.fightMs(Dash.eventsJson(null, clock)))
    }

    @Test fun layoutMoveHideAndSurviveUpdates() {
        var l = DashLayout.default()
        l = DashLayout.move(l, "needs", -1)
        assertEquals("needs", l.order.first()); assertEquals("next", l.order[1])
        assertEquals(l, DashLayout.move(l, "needs", -1)) // already first
        l = DashLayout.toggle(l, "recent")
        assertTrue("recent" in l.hidden)
        val back = DashLayout.parse(DashLayout.json(l))
        assertEquals(l, back)
        // an old save missing a newer card, with an unknown card in it: nothing is lost, the unknown is dropped, the new one is added last
        val old = DashLayout.parse("""{"order":["recent","gone","needs"],"hidden":["gone","coming"]}""")
        assertEquals(listOf("recent", "needs"), old.order.take(2))
        assertEquals(DashLayout.CARDS.size, old.order.size)
        assertEquals(setOf("coming", "terraform"), old.hidden) // d32 hides Terraforming once
        assertEquals(DashLayout.default(), DashLayout.parse(null))
    }
}
