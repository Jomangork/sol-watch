package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** d45: the score parts (glossary weights, proven by the API chat on 10 Dec 2026). */
class D66Test {
    private val bodies = ScoreParts.bodies(
        """{"bodies":[{"id":"mars","type":"planet","science":50},{"id":"moon","type":"moon","science":30},
        {"id":"phobos","type":"moon","minor":true,"science":10},{"id":"ceres","type":"dwarf","science":25},{"id":"bennu","type":"asteroid","science":5}]}""",
    )

    @Test fun companyCounts() {
        val m = ScoreParts.fromCompany(
            """{"facilities":{"hq":13,"lab":{"level":10}},"stations":[{"placeId":"a","outpost":true},{"placeId":"b"},{"placeId":"c","outpost":true}],"crew":{"colonies":{"LEO":{},"callisto/a":{}}}}""",
        )
        assertEquals(23, m["facility"])
        assertEquals(2, m["outpost"])
        assertEquals(2, m["colony"])
    }

    @Test fun modulesAndResearch() {
        assertEquals(7, ScoreParts.modules("""{"industry":{"modules":[{"level":3},{"level":4}]}}"""))
        assertNull(ScoreParts.modules("""{"industry":{}}"""))
        val programs = ScoreParts.programIds("""{"techs":[{"id":"p__1","program":{"id":"p","level":1}},{"id":"x","program":null}]}""")
        val r = ScoreParts.fromResearch("""{"techs":["p__1","x","y"]}""", programs)!!
        assertEquals(1, r["program"])
        assertEquals(2, r["tech"])
    }

    @Test fun surveyShipsAndFirsts() {
        val s = ScoreParts.survey("""{"ownSurveys":{"mars":2,"moon":1}}""", bodies)!!
        assertEquals(26.0, s[ScoreParts.SURVEY]!!.toDouble(), 0.001) // (2x50 + 1x30) / 5
        assertEquals(3, s["surveyLevels"])
        assertNull(ScoreParts.survey("""{"ownSurveys":{"nowhere":2}}""", bodies))
        // ships: standing plus under way, ours only
        val ships = """{"fleets":[{"companyId":22,"units":{"cruiser":9,"escort":3}},{"companyId":5,"units":{"cruiser":50}}],"fleetMoves":[{"companyId":22,"units":{"corvette":5}}]}"""
        assertEquals(17, ScoreParts.ships(ships, 22))
        val firsts = """{"firsts":[{"bodyId":"mars","companyId":22},{"bodyId":"moon","companyId":22},{"bodyId":"phobos","companyId":22},{"bodyId":"bennu","companyId":22},{"bodyId":"ceres","companyId":9}]}"""
        assertEquals(2 to 2, ScoreParts.firsts(firsts, 22, bodies))
        assertNull(ScoreParts.firsts(firsts, 22, emptyMap()))
    }

    @Test fun theTotalAddsUpTheGlossaryWeights() {
        val state = ScoreParts.merge(
            null,
            mapOf("facility" to 70, "op" to 2346, "tech" to 103, "program" to 145, "craft" to 182, "module" to 234, "outpost" to 11, "colony" to 41,
                "ship" to 70, "firstBig" to 26, "firstSmall" to 80, ScoreParts.SURVEY to 5573.0, "surveyLevels" to 167),
        )
        val lines = ScoreParts.lines(state)
        assertEquals(28058L, ScoreParts.total(lines)) // the 04:05 UTC reading on 10 Dec 2026
        assertNull(ScoreParts.total(ScoreParts.lines(ScoreParts.merge(null, mapOf("op" to 5))))) // unread parts: no total
    }
}
