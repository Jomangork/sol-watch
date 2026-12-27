package local.solwatch.app.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The map feed: fake replies shaped like the game's, invented names. */
class MapLiveTest {
    private val replies = mapOf(
        "/clock" to """{"gameDay":12730.5,"serverNowMs":1,"clock":{"epochRealMs":1790724770179,"epochGameDay":10957.5,"timeScale":24}}""",
        "/me" to """{"id":22,"name":"Test Co"}""",
        "/craft" to """{"missions":[{"id":1,"companyId":22,"name":"Ours","status":"active","destinationId":"mars","launchDay":1.0,"arriveDay":2.0,"endDay":null,"payloadId":"x","launchRegion":"mars/d","successChance":0.9}],"surveys":[1,2,3]}""",
        "/craft/map" to """{"missions":[{"id":2,"companyId":22,"name":"Ours again"},{"id":3,"companyId":5,"name":"Rival","status":"active","vehicleId":"big"}],"contacts":[{"id":"c1","kind":"move"}]}""",
        "/fleets/map" to """{"fleets":[{"companyId":5,"placeId":"LEO","units":{"escort":2},"hulks":{"corvette":1},"yards":{"escort":[null]}}],
            "fleetMoves":[{"id":9,"companyId":5,"fromId":"LEO","toId":"mars","units":{"escort":1},"departDay":1,"arriveDay":2,"extra":1}],
            "unitBuilds":[{"id":4,"companyId":22,"unitId":"seed_ship","count":1,"placeId":"LEO","startDay":12697.9,"readyDay":12757.9}],
            "battles":[{"id":7,"day":12700,"placeId":"LEO","attackerId":5,"defenderId":6,"passes":[{"day":12699.5,"shots":[1,2,3]},{"day":12700}],"losses":{}}],
            "wrecks":[{"id":8,"placeId":"LEO","unitId":"cruiser","ownerId":5,"wreckedDay":1,"expiresDay":2,"junk":1}]}""",
        "/companies" to """{"companies":[{"id":22,"name":"Test Co","color":"#ffffff","allianceId":6,"logo":"0000","staffRole":"x"}],
            "stations":[{"companyId":22,"placeId":"LEO","people":5,"parts":[{"kind":"warehouse","level":6},{"kind":"shipbay","level":6},{"kind":"sensor","level":1}]},{"companyId":22,"placeId":"moon","parts":[{"kind":"mine"}]}]}""",
        "/mining/bodies" to """{"oreBodies":[{"threatId":"pd-1","placeId":"rock:pd-1","name":"Rock One","destination":"earth","reserves":[1,2]}]}""",
        "/defense" to """{"pirateBases":[{"id":1,"placeId":"patientia/a","companyId":97,"foundedDay":1}]}""",
        "/factions" to """{"factionYards":[{"factionId":"belt_compact","placeId":"orbit/ceres","kitLeft":{"a":1}}]}""",
    )

    private fun live(trim: Boolean = true, r: Map<String, String> = replies) = JSONObject(MapLive.build(r, trim)!!.liveJson)

    @Test
    fun ourIdAndClockComeFromMeAndClock() {
        val b = MapLive.build(replies)!!
        assertEquals(22L, b.ourId)
        assertEquals(24, JSONObject(b.clockJson).getInt("timeScale"))
        assertEquals(12730.5, live().getDouble("gameDay"), 0.0)
    }

    @Test
    fun telescopeLevelIsTheHighestRangeTechAndMissingWithoutResearch() {
        assertFalse(live().has("telescopeLevel"))
        val r = replies + ("/research" to """{"techs":["telescope_range__1","telescope_range__6","telescope_range__3","other__9"]}""")
        assertEquals(6, live(r = r).getInt("telescopeLevel"))
        assertEquals(0, live(r = replies + ("/research" to """{"techs":["x"]}""")).getInt("telescopeLevel"))
        assertFalse(live(r = replies + ("/research" to "not json")).has("telescopeLevel"))
    }

    @Test
    fun missingClockOrMeGivesNothing() {
        assertNull(MapLive.build(replies - "/clock"))
        assertNull(MapLive.build(replies - "/me"))
        assertNull(MapLive.build(replies + ("/me" to "not json")))
    }

    @Test
    fun missionsAreCutToTheFieldsThePageReadsAndRivalsDropOurs() {
        val l = live()
        assertEquals("x", l.getJSONArray("missions").getJSONObject(0).getString("payloadId")) // kept since d29: the telescope rings need it
        assertEquals("mars/d", l.getJSONArray("missions").getJSONObject(0).getString("launchRegion")) // kept since d31: stage 23 draws launches from this world
        assertEquals("mars", l.getJSONArray("missions").getJSONObject(0).getString("destinationId"))
        val rivals = l.getJSONArray("rivalMissions")
        assertEquals(1, rivals.length()) // our own mission in /craft/map is dropped
        assertEquals(5, rivals.getJSONObject(0).getInt("companyId"))
        assertFalse(rivals.getJSONObject(0).has("vehicleId"))
        assertEquals(1, l.getJSONArray("contacts").length())
    }

    @Test
    fun battlesLoseTheirPassesButKeepTheStartDay() {
        val b = live().getJSONArray("battles").getJSONObject(0)
        assertFalse(b.has("passes"))
        assertFalse(b.has("losses"))
        assertEquals(12699.5, b.getDouble("startDay"), 0.0)
        assertEquals(12700, b.getInt("day"))
    }

    @Test
    fun fleetsKeepHulksAndDropYards() {
        val f = live().getJSONArray("fleets").getJSONObject(0)
        assertTrue(f.has("hulks"))
        assertFalse(f.has("yards"))
        assertEquals(1, live().getJSONArray("fleetMoves").length())
        assertFalse(live().getJSONArray("fleetMoves").getJSONObject(0).has("extra"))
    }

    @Test
    fun buildsAndWrecksAndCompaniesAreTrimmed() {
        assertEquals("seed_ship", live().getJSONArray("unitBuilds").getJSONObject(0).getString("unitId"))
        assertFalse(live().getJSONArray("wrecks").getJSONObject(0).has("junk"))
        val c = live().getJSONArray("companies").getJSONObject(0)
        assertEquals(6, c.getInt("allianceId"))
        assertFalse(c.has("logo"))
        assertFalse(c.has("staffRole"))
    }

    @Test
    fun otherAssetLayersAreBuiltFromTheOptionalReplies() {
        val l = live()
        val rock = l.getJSONArray("rocks").getJSONObject(0)
        assertEquals("pd-1", rock.getString("id"))
        assertEquals("earth", rock.getString("destination"))
        val st = l.getJSONArray("stations")
        assertEquals(1, st.length()) // the moon base has no shipbay or sensor
        assertEquals(2, st.getJSONObject(0).getJSONArray("parts").length())
        assertEquals("patientia/a", l.getJSONArray("pirateBases").getJSONObject(0).getString("placeId"))
        assertEquals("belt_compact", l.getJSONArray("factionYards").getJSONObject(0).getString("factionId"))
        assertFalse(l.getJSONArray("factionYards").getJSONObject(0).has("kitLeft"))
    }

    @Test
    fun withoutTheOptionalRepliesTheLayersAreEmptyNotMissing() {
        val l = live(r = replies - "/mining/bodies" - "/defense" - "/factions")
        assertEquals(0, l.getJSONArray("rocks").length())
        assertEquals(0, l.getJSONArray("pirateBases").length())
        assertEquals(0, l.getJSONArray("factionYards").length())
        assertNotNull(l.getJSONArray("missions"))
    }

    @Test
    fun untrimmedKeepsTheWholeItemsAndIsLarger() {
        val whole = live(trim = false)
        assertTrue(whole.getJSONArray("battles").getJSONObject(0).has("passes"))
        assertTrue(whole.getJSONArray("missions").getJSONObject(0).has("payloadId"))
        assertTrue(MapLive.build(replies, false)!!.liveJson.length > MapLive.build(replies, true)!!.liveJson.length)
    }
}
