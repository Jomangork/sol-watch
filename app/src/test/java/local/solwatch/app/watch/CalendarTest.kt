package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class CalendarTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private fun at(day: Double) = clock.realMsFor(day)
    private val names = TechNames(mapOf("a" to "Alpha"))

    @Test
    fun theLandingRulesAreAlwaysThereWithoutAnyData() {
        val e = Calendar.build(clock, at(12_100.0), null, null, names).single { it.id == "landing_rules" } // the fixed fight date is there too
        assertEquals("landing_rules", e.id)
        assertEquals(12_590.0, e.day, 0.0)
        assertTrue(e.major && e.kind == "world")
        assertEquals(at(12_590.0), e.atMs)
    }

    @Test
    fun buildKeepsPassedEntriesBecauseTheBookDecidesWhatStays() {
        assertEquals(2, Calendar.build(clock, at(12_590.0 + 500.0), null, null, names).size) // landing rules + the fixed fight date
    }

    @Test
    fun companyDatesGiveRelayModuleRuleAndBuildEntries() {
        val body = """{"relayBurnInDay":12075.0,"modulePartsDay":12111.0,"berthRulesDay":12300.5,
            "deep":{"a":{"landingRulesDay":12400.0,"b":{"c":{"tooDeepRulesDay":1}}}},
            "mixGraceDay":12500.0,"someDay":12600.0,
            "workBills":[{"kind":"habitat","ref":"LEO","what":"level 12 of the habitat","where":"at our station","readyDay":12174.6},{"kind":"x"}]}"""
        val company = CompanyDates.parse(body)
        assertEquals(setOf("berthRulesDay", "deep.a.landingRulesDay"), company.ruleDays.map { it.first }.toSet())
        assertEquals(1, company.workBills.size)
        val entries = Calendar.build(clock, at(12_100.0), company, null, names)
        val titles = entries.map { it.title }
        assertTrue(titles.toString(), "Relay rules start phasing in" in titles && "Relay rules in full" in titles)
        assertTrue("New ship module parts" in titles) // 12111 is still ahead of now (12100)
        assertTrue("New game rule: Berth" in titles)
        assertTrue("New game rule: Landing" in titles)
        assertTrue("Ready: Level 12 of the habitat" in titles)
        assertEquals("sorted by time", entries.sortedBy { it.atMs }, entries)
        val relay = entries.first { it.id == "relay_rules_start" }
        assertEquals("15 real days after the burn-in", 12_075.0 + 15 * 24, relay.day, 1e-9)
    }

    @Test
    fun researchDoneIsAnOursEntryWithTheTechName() {
        val job = ResearchJob("a", 12_000.0, 12_010.0, "normal")
        val e = Calendar.build(clock, at(12_001.0), null, job, names).first { it.kind == "ours" }
        assertEquals("Research done: Alpha", e.title)
        assertEquals(12_010.0, e.day, 0.0)
        assertFalse(e.major)
    }

    @Test
    fun brokenOrMissingFieldsDoNotCrash() {
        val c = CompanyDates.parse("""{"relayBurnInDay":null,"modulePartsDay":"soon","workBills":[null,{"readyDay":null}]}""")
        assertNull(c.relayBurnInDay)
        assertNull(c.modulePartsDay)
        assertTrue(c.workBills.isEmpty())
        assertEquals(2, Calendar.build(clock, at(12_000.0), c, null, names).size) // just the landing rules and the fixed fight date
    }

    @Test
    fun fieldNamesBecomeReadableTitles() {
        assertEquals("Berth", Calendar.tidyField("berthRulesDay"))
        assertEquals("Landing", Calendar.tidyField("deep.landing.rulesDay"))
        assertEquals("Fuel", Calendar.tidyField("fuelRulesDay"))
        assertEquals("Rules", Calendar.tidyField("rulesDay"))
    }

    @Test
    fun theRealSavedCompanyReplyParses() {
        val f = File("../../prototype/samples/company.json")
        assumeTrue("saved sample not on this PC", f.exists())
        val c = CompanyDates.parse(f.readText())
        assertTrue(c.relayBurnInDay != null && c.modulePartsDay != null)
        assertTrue("work bills found", c.workBills.isNotEmpty())
        val entries = Calendar.build(clock, at(12_000.0), c, null, names)
        assertTrue(entries.any { it.id == "landing_rules" })
        println("real company reply: ${c.ruleDays.size} rule days ${c.ruleDays.map { it.first }}, ${c.workBills.size} work bills, ${entries.size} entries")
    }
}
