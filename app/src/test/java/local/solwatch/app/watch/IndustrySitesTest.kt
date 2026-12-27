package local.solwatch.app.watch

import local.solwatch.app.data.ok
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class IndustrySitesTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val places = mapOf("callisto/b" to "Callisto B", "ganymede/c" to "Ganymede C")
    private val names = mapOf("aluminium" to "Aluminium", "anorthite" to "Anorthite", "steel" to "Steel", "equipment" to "Equipment")
    private val start = clock.realMsFor(12_100.0)
    private val min = 60_000L

    private fun site(
        id: Long, place: String = "callisto/b", kind: String = "refinery", good: String = "aluminium",
        nominal: Double = 100.0, output: Double = 0.0, held: String = "input", limiting: String = "anorthite",
    ) = SiteLine(id, place, kind, good, nominal, output, held, limiting)

    private fun SiteWatcher.read(
        atMin: Long, sites: List<SiteLine>, crew: Map<String, Pair<Double, Double>>? = null,
        stock: Map<String, Double> = emptyMap(), keeps: Map<String, Double> = emptyMap(),
    ) = update(sites, keeps, stock, crew, names, places, clock, start + atMin * min)

    @Test
    fun aTrickleOfOutputIsNotStoppedAndPowerHeldSitesAtAWellPoweredPlaceAreLeftToThePowerAlert() {
        // Asgard, 24 Dec 2026: demand-limited sites made 0.08% to 0.98% of an inflated nominal and were called "stopped"
        val w = SiteWatcher()
        val trickle = site(1, nominal = 4212.0, output = 25.8, held = "power", limiting = "")
        val none = site(2, nominal = 100.0, output = 0.0, held = "power", limiting = "")
        val share = mapOf("callisto/b" to 0.97)
        fun read(at: Long, share: Map<String, Double>) = w.update(listOf(trickle, none), emptyMap(), emptyMap(), null, names, places, clock, start + at * min, emptyList(), emptyList(), share)
        read(0, share)
        read(5, share)
        assertTrue("97% power: no site list", read(10, share).isEmpty())
        // a real shortage (50%): the dead site is listed, the producing one is slowed, never "stopped"
        val low = mapOf("callisto/b" to 0.5)
        read(15, low); val a = read(20, low)
        assertTrue(a.toString(), a.isNotEmpty() && a.none { it.text.contains("Steel") })
        assertTrue(a.none { it.title.contains("stopped") && it.text.contains("4,212") })
    }

    @Test
    fun parseReadsSitesAndCrew() {
        val sites = SitesParse.sites(
            """{"sites":[{"siteId":461,"placeId":"atacama","kind":"refinery","goodId":"lithium","nominalPerDay":1940,"outputPerDay":1535.2,"heldBy":"input","limitingGood":"lithium_ore"},
               {"siteId":357,"placeId":"natal","kind":"mine","goodId":"fruit","nominalPerDay":32333,"outputPerDay":32333,"heldBy":null,"limitingGood":null},{"placeId":"x"},null]}""",
        )
        assertEquals(listOf(461L, 357L), sites.map { it.siteId })
        assertEquals("", sites[1].heldBy)
        assertEquals("lithium_ore", sites[0].limitingGood)
        val crew = CrewParse.byPlace("""{"sustainment":[{"placeId":"ganymede/c","crew":41.6,"needed":51},{"placeId":"moon","crew":null,"needed":3},{"crew":1,"needed":1}]}""")
        assertEquals(mapOf("ganymede/c" to (41.6 to 51.0)), crew)
    }

    @Test
    fun aStoppedSiteIsAnnouncedOnlyAfterTwoReadsInARowThenNotAgain() {
        val w = SiteWatcher()
        assertTrue(w.read(0, listOf(site(1, held = ""))).isEmpty()) // first look: nothing held
        assertTrue("one read is not enough", w.read(5, listOf(site(1))).isEmpty())
        val a = w.read(10, listOf(site(1)), stock = mapOf("callisto/b|anorthite" to 0.0)).single()
        assertEquals("site_stopped", a.kind)
        assertEquals(Priority.NORMAL, a.priority)
        assertEquals("Refinery (Aluminium) stopped at Callisto B", a.title)
        assertEquals("Out of Anorthite (stock 0.0).", a.text) // d36: a single site body is just the reason
        assertTrue("not again", w.read(15, listOf(site(1))).isEmpty())
        assertTrue(w.read(20, listOf(site(1))).isEmpty())
    }

    @Test
    fun aStallAlreadyThereAtTheFirstLookIsNotAnnounced() {
        val w = SiteWatcher()
        assertTrue(w.read(0, listOf(site(1), site(2, output = 40.0))).isEmpty())
        assertTrue(w.read(5, listOf(site(1), site(2, output = 40.0))).isEmpty())
        assertTrue(w.read(10, listOf(site(1), site(2, output = 40.0))).isEmpty())
    }

    @Test
    fun aSlowedSiteCountsOnlyBelow90PercentAndIsAnnouncedAgainOnlyWhenWorse() {
        val w = SiteWatcher()
        w.read(0, listOf(site(1, held = "")))
        assertTrue(w.read(5, listOf(site(1, output = 95.0))).isEmpty())
        assertTrue("95% is hardly slowed", w.read(10, listOf(site(1, output = 95.0))).isEmpty())
        // it has been held (input/slowed) for three reads in a row; the first read below 90% announces it
        val a = w.read(15, listOf(site(1, output = 50.0))).single()
        assertEquals("site_slowed", a.kind)
        assertEquals(Priority.LOW, a.priority)
        assertEquals("Refinery (Aluminium, 50%) slowed at Callisto B", a.title)
        assertTrue("same level: not again", w.read(20, listOf(site(1, output = 50.0))).isEmpty())
        assertTrue("slightly worse is not enough", w.read(25, listOf(site(1, output = 48.0))).isEmpty())
        assertEquals("10 points worse: again", 1, w.read(30, listOf(site(1, output = 38.0))).size)
    }

    @Test
    fun aSlowedSiteThatRecoveredForADayMayBeAnnouncedAgain() {
        val w = SiteWatcher()
        w.read(0, listOf(site(1, held = "")))
        w.read(5, listOf(site(1, output = 50.0)))
        assertEquals(1, w.read(10, listOf(site(1, output = 50.0))).size)
        w.read(15, listOf(site(1, held = ""))) // recovered
        assertTrue(w.read(20 + 24 * 60, listOf(site(1, held = ""))).isEmpty()) // a day later it is forgotten
        w.read(25 + 24 * 60, listOf(site(1, output = 50.0)))
        assertEquals(1, w.read(30 + 24 * 60, listOf(site(1, output = 50.0))).size)
    }

    @Test
    fun pausedAndKeepLimitSitesAreIgnoredAndStaffingAtTheKeepLimitIsNotCrew() {
        val w = SiteWatcher()
        w.read(0, emptyList())
        val keeps = mapOf("callisto/b|aluminium" to 1000.0)
        val atLimit = mapOf("callisto/b|aluminium" to 1000.0)
        val below = mapOf("callisto/b|aluminium" to 500.0)
        val held = listOf(site(1, held = "paused"), site(2, held = "keepLimit"), site(3, held = "staffing"))
        w.read(5, held, keeps = keeps, stock = atLimit)
        assertTrue("no alert for any of them", w.read(10, held, keeps = keeps, stock = atLimit).isEmpty())
        val w2 = SiteWatcher()
        w2.read(0, emptyList())
        w2.read(5, listOf(site(3, held = "staffing")), keeps = keeps, stock = below)
        assertEquals("below its limit the staffing label stands", 1, w2.read(10, listOf(site(3, held = "staffing")), keeps = keeps, stock = below).size)
    }

    @Test
    fun staffingIsExplainedWithTheCrewEvidence() {
        fun text(crew: Map<String, Pair<Double, Double>>?, output: Double): String {
            val w = SiteWatcher()
            w.read(0, emptyList())
            val s = listOf(site(1, held = "staffing", output = output))
            w.read(5, s, crew)
            return w.read(10, s, crew).single().text.lowercase()
        }
        val shortCrew = mapOf("callisto/b" to (41.6 to 51.0))
        assertTrue(text(shortCrew, 40.0), text(shortCrew, 40.0).contains("not enough crew (41.6 here, 51 needed)"))
        val stopped = text(shortCrew, 0.0)
        assertTrue(stopped, stopped.contains("crew is short (41.6 here, 51 needed), and something else is missing too (a short crew only slows a site)"))
        val full = text(mapOf("callisto/b" to (51.0 to 51.0)), 0.0)
        assertTrue(full, full.contains("the game says staffing, but the crew is enough (51 here, 51 needed): possibly a hazard hit or a walkout"))
        assertTrue(text(null, 0.0), text(null, 0.0).contains("the game says staffing (crew not checked)"))
    }

    @Test
    fun upkeepAndUnknownReasonsAreSaidPlainly() {
        val w = SiteWatcher()
        w.read(0, emptyList())
        val s = listOf(site(1, held = "upkeep", limiting = "equipment"), site(2, held = "mystery", limiting = ""))
        w.read(5, s)
        val a = w.read(10, s).single()
        assertTrue(a.text, a.text.contains("• Can't pay upkeep (Equipment): refinery (Aluminium)"))
        assertTrue(a.text, a.text.contains("• Mystery: refinery (Aluminium)"))
    }

    @Test
    fun sitesStoppingAtOnePlaceAreOneAlertGroupedByReasonAndAnotherPlaceGetsItsOwn() {
        val w = SiteWatcher()
        w.read(0, emptyList())
        val s = listOf(
            site(1), site(2, kind = "factory", good = "steel"), site(3, held = "upkeep", limiting = "equipment"),
            site(4, place = "ganymede/c", good = "steel"),
        )
        w.read(5, s)
        val out = w.read(10, s)
        assertEquals(2, out.size)
        val callisto = out.single { it.title.endsWith("Callisto B") }
        assertEquals("3 sites stopped at Callisto B", callisto.title)
        assertEquals(2, callisto.text.lines().size) // two reasons
        assertTrue(callisto.text, callisto.text.contains("Out of Anorthite") && callisto.text.contains("factory (Steel)"))
        assertEquals(2, out.map { it.key }.toSet().size)
    }

    @Test
    fun savedStateSurvivesARestartAndADamagedStateStartsQuiet() {
        val w = SiteWatcher()
        w.read(0, emptyList())
        w.read(5, listOf(site(1)))
        assertEquals(1, w.read(10, listOf(site(1))).size)
        val back = SiteWatcher.restore(w.snapshotJson())
        assertTrue("no repeat after a restart", back.read(15, listOf(site(1))).isEmpty())
        val fresh = SiteWatcher.restore("{ broken")
        assertTrue("damaged state: the first look is silent", fresh.read(0, listOf(site(1))).isEmpty())
        assertTrue(fresh.read(5, listOf(site(1))).isEmpty())
    }

    @Test
    fun withoutAClockNothingFiresAndKindsAreInTheAlertsScreen() {
        assertTrue(SiteWatcher().update(listOf(site(1)), emptyMap(), emptyMap(), null, names, places, null, 0L).isEmpty())
        for (id in listOf("site_stopped", "site_slowed")) assertTrue(id, AlertKinds.all.any { it.id == id })
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("site_stopped"))
        assertEquals("slowed sites are history only by default", NotifyLevel.NONE, AlertKinds.defaultLevel("site_slowed"))
    }

    // ---- through the runner ----

    private val goodsBody = """{"goods":[{"id":"aluminium","name":"Aluminium","category":"refined","unit":"t","massT":1},{"id":"anorthite","name":"Anorthite","category":"raw","unit":"t","massT":1}]}"""

    private fun flowsWith(held: String) = """{"asOfDay":12000,"stock":[],"sites":[{"siteId":1,"placeId":"callisto/b","kind":"refinery","goodId":"aluminium","nominalPerDay":100,"outputPerDay":0,"heldBy":${if (held.isEmpty()) "null" else "\"$held\""},"limitingGood":"anorthite"}]}"""

    @Test
    fun throughTheRunnerAStoppedSiteIsAnnouncedOnTheSecondReadAfterItStopped() {
        val s = Setup()
        var held = ""
        s.game.override = { path ->
            when (path) {
                "/industry" -> ok("""{"industry":{"stock":[{"regionId":"callisto/b","goodId":"anorthite","qty":0,"rate":0}],"stockRules":[]},"storageRoom":[]}""")
                "/industry/flows" -> ok(flowsWith(held))
                "/reference/goods" -> ok(goodsBody, etag = "\"g1\"")
                "/reference/places" -> ok("""{"places":[{"id":"callisto/b","name":"Callisto B","bodyId":"callisto"}]}""")
                else -> null
            }
        }
        val set = IntervalSet(mapOf(Check.INDUSTRY to 300))
        assertTrue(s.runner.step(set).alerts.isEmpty())
        s.advance(300_000)
        held = "input"
        assertTrue(s.runner.step(set).alerts.isEmpty())
        s.advance(300_000)
        val a = s.runner.step(set).alerts.single()
        assertEquals("site_stopped", a.kind)
        assertEquals("Refinery (Aluminium) stopped at Callisto B", a.title)
        assertTrue(a.text, a.text.contains("Out of Anorthite (stock 0.0)"))
        assertEquals("Industry", a.topic)
        s.advance(300_000)
        assertFalse(s.runner.step(set).alerts.isNotEmpty())
    }

    @Test
    fun theRealSavedRepliesGiveACountAndTheFirstLookIsSilent() {
        val ind = File("../../prototype/samples/industry.json")
        val fl = File("../../prototype/samples/industry_flows.json")
        val co = File("../../prototype/samples/company.json")
        assumeTrue("saved samples not on this PC", ind.exists() && fl.exists() && co.exists())
        val sites = SitesParse.sites(fl.readText())
        assertEquals(586, sites.size)
        val keeps = IndustryParse.keepLimits(ind.readText())
        val stock = IndustryParse.stock(ind.readText()).associate { "${it.placeId}|${it.goodId}" to it.qty }
        val crew = CrewParse.byPlace(co.readText())
        val w = SiteWatcher()
        assertTrue("first look is silent", w.update(sites, keeps, stock, crew, names, places, clock, start).isEmpty())
        val held = sites.filter { it.heldBy.isNotEmpty() && it.heldBy !in setOf("paused", "keepLimit") }
        val staffingAtLimit = held.count { it.heldBy == "staffing" && (keeps["${it.placeId}|${it.goodId}"]?.let { l -> (stock["${it.placeId}|${it.goodId}"] ?: 0.0) >= l - 0.01 } == true) }
        println("real sites: ${sites.size}; held for a game reason: ${held.size} (stopped ${held.count { it.output <= 0 }}); staffing but at our keep limit: $staffingAtLimit; crew known for ${crew.size} places")
        assertTrue(held.isNotEmpty())
    }
}
