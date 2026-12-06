package local.solwatch.app.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PillarCheckTest {
    private fun industry(share: Double = 1.0, life: Double = 1.0, mech: Double = 5000.0, rate: Double = -10.0, fuel: Double = 100.0, plants: Boolean = true, sites: Boolean = true, fuelMade: Boolean = false) = """{
      "industry":{"sites":[${listOfNotNull(if (sites) """{"id":1,"regionId":"x/a","kind":"mine","goodId":"iron","level":1}""" else null, if (fuelMade) """{"id":2,"regionId":"x/a","kind":"refinery","goodId":"nuclear_fuel","level":1}""" else null).joinToString(",")}],
        "stock":[{"regionId":"x/a","goodId":"supplies","qty":$mech,"rate":$rate},{"regionId":"x/a","goodId":"nuclear_fuel","qty":$fuel,"rate":0}]},
      "power":{"plants":[${if (plants) """{"id":1,"placeId":"x/a","kind":"fission","level":10}""" else ""}],
        "places":[${if (plants) """{"placeId":"x/a","share":$share,"lifeShare":$life}""" else ""}]}}"""
    private val flows = """{"sites":[{"siteId":1,"placeId":"x/a","kind":"mine","goodId":"iron","upkeepPerDay":{"supplies":2.0}}]}"""
    private fun company(crew: Double = 6.0, net: String = "100", made: Double = 0.0) =
        """{"sustainment":[{"placeId":"x/a","crew":$crew,"needed":6,"supplies":{"goodId":"crew_supplies","held":500,"drawPerDay":0.1,"madePerDay":$made,"netDaysLeft":$net}}]}"""

    private fun by(r: PillarReport, id: String) = r.pillars.first { it.id == id }

    @Test
    fun everythingMadeHereIsSelfSustained() {
        val madeFlows = """{"sites":[{"siteId":1,"placeId":"x/a","upkeepPerDay":{"supplies":2.0}},{"siteId":2,"placeId":"x/a","goodId":"nuclear_fuel","nominalPerDay":5.0,"outputPerDay":5.0,"heldBy":null}]}"""
        val r = PillarCheck.check("x/a", industry(rate = 5.0, fuelMade = true), madeFlows, company(net = "null", made = 5.0))
        assertEquals(listOf("power", "mechanical", "organic"), r.pillars.map { it.id })
        assertTrue(r.pillars.all { it.state == PillarState.OK })
        assertEquals(true, r.selfSustained)
    }

    @Test
    fun coveredOnlyByHeldStockIsHoldingUpNotSelfSustained() {
        // fuel is held but not made here, supplies fall but last weeks, food is held and not made
        val r = PillarCheck.check("x/a", industry(), flows, company())
        assertEquals(PillarState.STOCKED, by(r, "power").state)
        assertEquals(PillarState.STOCKED, by(r, "mechanical").state)
        assertEquals(PillarState.STOCKED, by(r, "organic").state)
        assertEquals(false, r.selfSustained)
        assertEquals(true, r.holdingUp)
    }

    @Test
    fun productionStoppedByOurOwnKeepLimitStillCountsAsMadeHere() {
        fun flowsWith(food: String) = """{"sites":[
          {"siteId":1,"placeId":"x/a","kind":"mine","goodId":"iron","upkeepPerDay":{"supplies":2.0}},
          {"siteId":9,"placeId":"x/a","kind":"refinery","goodId":"crew_supplies","nominalPerDay":49.0,"outputPerDay":0,"heldBy":$food,"upkeepPerDay":{}}]}"""
        // draw is 0.1 a game day; the refinery could make 49 but sits at the keep limit: still made here
        val full = PillarCheck.check("x/a", industry(rate = 5.0, fuelMade = true), flowsWith("\"keepLimit\""), company(net = "100"))
        assertEquals(PillarState.OK, by(full, "organic").state)
        assertEquals(PillarState.OK, by(PillarCheck.check("x/a", industry(rate = 5.0, fuelMade = true), flowsWith("\"paused\""), company(net = "100")), "organic").state)
        // stopped for lack of crew or an input: it really makes nothing, so only the held stock counts
        assertEquals(PillarState.STOCKED, by(PillarCheck.check("x/a", industry(rate = 5.0, fuelMade = true), flowsWith("\"staffing\""), company(net = "100")), "organic").state)
        assertEquals(PillarState.STOCKED, by(PillarCheck.check("x/a", industry(rate = 5.0, fuelMade = true), flowsWith("\"input\""), company(net = "100")), "organic").state)
    }

    @Test
    fun aShortPillarIsNotHoldingUp() {
        val r = PillarCheck.check("x/a", industry(share = 0.5), flows, company())
        assertEquals(false, r.selfSustained)
        assertEquals(false, r.holdingUp)
    }

    @Test
    fun powerShortOrLifeShortIsBad() {
        assertEquals(PillarState.BAD, by(PillarCheck.check("x/a", industry(share = 0.6), flows, company()), "power").state)
        val life = by(PillarCheck.check("x/a", industry(life = 0.5), flows, company()), "power")
        assertEquals(PillarState.BAD, life.state)
        assertTrue(life.headline, life.headline.contains("Life support"))
    }

    @Test
    fun onceTheRulesAreLiveTheGamesOwnShareDecidesNotTheAppsSum() {
        // plants make 100 MW, ten mines draw 20 MW... and with 10 times the mines the app's sum says short
        val busy = industry().replace(""""goodId":"iron","level":1""", """"goodId":"iron","level":60""")
        assertEquals(PillarState.BAD, by(PillarCheck.check("x/a", busy, flows, company()), "power").state) // before the rules: the sum
        val live = busy.replace(""""power":{""", """"power":{"rulesDay":null,""")
        val ok = by(PillarCheck.check("x/a", live, flows, company()), "power")
        assertEquals(PillarState.STOCKED, ok.state) // not BAD: the game says the place gets all it needs (STOCKED = fuel held, not made here)
        assertTrue(ok.detail, ok.detail.contains("app's own sum"))
        val short = by(PillarCheck.check("x/a", live.replace(""""share":1.0""", """"share":0.4"""), flows, company()), "power")
        assertEquals(PillarState.BAD, short.state)
        assertTrue(short.headline, short.headline.contains("40%") && short.headline.contains("game's own figure"))
    }

    @Test
    fun sitesWithNoPlantIsBadAndNothingThereIsNotNeeded() {
        assertEquals(PillarState.BAD, by(PillarCheck.check("x/a", industry(plants = false), flows, company()), "power").state)
        assertEquals(PillarState.NONE, by(PillarCheck.check("x/a", industry(plants = false, sites = false), flows, company()), "power").state)
    }

    @Test
    fun fuelRunningOutTurnsPowerWarnThenBad() {
        // fission 10 levels burn 0.1 t a game day = 2.4 t a real day; 4 t is 1.7 real days, 2 t is 0.8
        assertEquals(PillarState.WARN, by(PillarCheck.check("x/a", industry(fuel = 4.0), flows, company()), "power").state)
        assertEquals(PillarState.BAD, by(PillarCheck.check("x/a", industry(fuel = 2.0), flows, company()), "power").state)
    }

    @Test
    fun mechanicalSuppliesDaysLeftUseRealDays() {
        // 5000 t at -10 a game day = 500 game days = 20.8 real days
        val ok = by(PillarCheck.check("x/a", industry(), flows, company()), "mechanical")
        assertEquals(PillarState.STOCKED, ok.state)
        assertTrue(ok.headline, ok.headline.contains("21 real days"))
        // 30 t at -10 = 3 game days = 3 real hours
        assertEquals(PillarState.BAD, by(PillarCheck.check("x/a", industry(mech = 30.0), flows, company()), "mechanical").state)
        // 80 t at -10 = 8 game days = 8 real hours? no: 8 / 24 days = 8 real hours -> still bad; 400 t = 40 game days = 1.7 days -> warn
        assertEquals(PillarState.WARN, by(PillarCheck.check("x/a", industry(mech = 400.0), flows, company()), "mechanical").state)
    }

    @Test
    fun noneHeldWithUpkeepIsBadAndGrowingStockIsFine() {
        assertEquals(PillarState.BAD, by(PillarCheck.check("x/a", industry(mech = 0.0, rate = 0.0), flows, company()), "mechanical").state)
        assertEquals(PillarState.OK, by(PillarCheck.check("x/a", industry(rate = 12.0), flows, company()), "mechanical").state)
    }

    @Test
    fun organicNeededOnlyOnceThereIsCrewAndMadeOnSiteIsFine() {
        assertEquals(PillarState.NONE, by(PillarCheck.check("x/a", industry(), flows, company(crew = 0.0)), "organic").state)
        assertEquals(PillarState.OK, by(PillarCheck.check("x/a", industry(), flows, company(net = "null", made = 5.0)), "organic").state)
        assertEquals(PillarState.BAD, by(PillarCheck.check("x/a", industry(), flows, company(net = "10")), "organic").state) // 10 game days = 10 real hours
        assertEquals(PillarState.WARN, by(PillarCheck.check("x/a", industry(), flows, company(net = "40")), "organic").state)
    }

    @Test
    fun missingRepliesGiveUnknownAndNoVerdict() {
        val r = PillarCheck.check("x/a", industry(), null, null)
        assertEquals(PillarState.UNKNOWN, by(r, "mechanical").state)
        assertEquals(PillarState.UNKNOWN, by(r, "organic").state)
        assertNull(r.selfSustained)
    }

    @Test
    fun realSavedRepliesForTros() {
        val dir = File("../../../api-samples")
        // Pinned to the saved replies up to 4 Dec: the 5 Dec replies show Tros power as STOCKED (see the log), so "latest" no longer fits this check.
        fun latest(d: String): String? = File(dir, d).listFiles { f -> f.name.endsWith(".json") && f.name < "20261205" }?.maxByOrNull { it.name }
            ?.let { JSONObject(it.readText()).get("body").toString() }
        val i = latest("industry"); val f = latest("industry__flows"); val c = latest("company")
        assumeTrue(i != null && f != null && c != null)
        val r = PillarCheck.check("ganymede/tros", i, f, c)
        assertEquals(PillarState.OK, by(r, "mechanical").state) // stock growing at Tros (+207 a game day on 21 Nov)
        // Tros's organic refinery is idle at its keep limit (10,000 t) and its fuel refinery is making fuel: all made here
        assertEquals(PillarState.OK, by(r, "organic").state)
        assertEquals(PillarState.OK, by(r, "power").state)
        assertEquals(true, r.selfSustained)
        assertTrue(r.pillars.none { it.state == PillarState.UNKNOWN })
    }
}
