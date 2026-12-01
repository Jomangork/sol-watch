package local.solwatch.app.watch

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2d9: raw evidence for "why did my fleet fight?", the turned-back wording and the report section. */
class BattleEvidenceTest {
    private fun alert(kind: String, title: String) = Alert(kind, Priority.NORMAL, title, "text", 1.0, 1L, "k$kind$title", "/fleets", "Craft")

    @Test fun ourFightsAndFleetsHeadingForAPointInOpenSpaceAreTriggers() {
        assertTrue(BattleEvidence.isTrigger(alert("our_combat", "Our fleet is in battle")))
        assertTrue(BattleEvidence.isTrigger(alert("battle_ours", "Battle involving us")))
        assertTrue(BattleEvidence.isTrigger(alert("combat_ours", "Combat involving us")))
        assertTrue(BattleEvidence.isTrigger(alert("fleet_left", "Our fleet left LEO station for Pt:sun:1.065:121.92:0.016")))
        assertTrue(BattleEvidence.isTrigger(alert("fleet_rerouted", "Our fleet now heads for Pt:sun:1.065:121.92:0.016")))
    }

    @Test fun ordinaryFlightsAndOtherAlertsAreNot() {
        assertFalse(BattleEvidence.isTrigger(alert("fleet_left", "Our fleet left LEO station for Ganymede orbit station")))
        assertFalse(BattleEvidence.isTrigger(alert("fleet_rerouted", "Our fleet now heads for Moon orbit")))
        assertFalse(BattleEvidence.isTrigger(alert("fleet_soon", "Our fleet lands at Pt:sun:1.065:121.92:0.016 soon")))
        assertFalse(BattleEvidence.isTrigger(alert("battle_ally", "Allied battle")))
        assertFalse(BattleEvidence.isTrigger(alert("our_combat_over", "Battle over")))
    }

    private val fleets = """{"fleetMoves":[{"id":"m1","toId":"pt:sun:1.065:121.92:0.016","reason":"intercept"}],"doctrines":[{"placeId":"leo","stance":"defend"}],
        "engagementOrders":[],"jointIntercepts":[],"ourSieges":[],"duels":[],"fleetPlans":[{"id":"p1"}],"fleets":[{"secret":"not copied"}]}"""
    private val map = """{"battles":[{"attackerId":15,"defenderId":5}],"engagements":[],"sieges":[],"wrecks":[{"x":1}],"fleets":[{"other":"not copied"}]}"""

    @Test fun theBlockHasTheTimeTheReasonAndTheRawItemsOfEachList() {
        val t = BattleEvidence.build("25 Nov 2026 23:02:52", "fleet_left: Our fleet left LEO station for Pt:sun:1.065", fleets, map)
        assertTrue(t, t.startsWith("[25 Nov 2026 23:02:52] fleet_left: Our fleet left LEO"))
        assertTrue(t, t.contains("/fleets fleetMoves (1 entry):"))
        assertTrue(t, t.contains("\"reason\":\"intercept\""))
        assertTrue(t, t.contains("/fleets doctrines (1 entry):") && t.contains("\"stance\":\"defend\""))
        assertTrue(t, t.contains("/fleets engagementOrders (0 entries)"))
        assertTrue(t, t.contains("/fleets/map battles (1 entry):") && t.contains("\"attackerId\":15"))
    }

    @Test fun listsThatAreNotAskedForAreNotCopied() {
        val t = BattleEvidence.build("x", "y", fleets, map)
        assertFalse(t.contains("not copied"))
        assertFalse(t.contains("wrecks"))
    }

    @Test fun aMissingOrBrokenReplyIsSaidSoAndNothingCrashes() {
        val t = BattleEvidence.build("x", "y", null, "{ broken")
        assertTrue(t, t.contains("/fleets: not read yet"))
        assertTrue(t, t.contains("/fleets/map: could not be read"))
    }

    @Test fun longItemsAndLongListsAreCutShort() {
        val big = "x".repeat(5_000)
        val many = (1..10).joinToString(",") { """{"n":$it,"big":"$big"}""" }
        val t = BattleEvidence.build("x", "y", """{"doctrines":[$many]}""", null)
        assertTrue(t, t.contains("...(cut)"))
        assertTrue(t, t.contains("... 4 more"))
        assertTrue(t.length < 12_000)
    }

    @Test fun theFileKeepsTheNewestBlocksAndStartsAtABlock() {
        val f = File.createTempFile("evidence", ".txt")
        try {
            val e = EvidenceFile(f, maxChars = 600, keepChars = 300)
            for (i in 1..30) e.append("[t$i] why $i\n  /fleets: not read yet\n")
            val lines = e.lines()
            assertTrue(lines.isNotEmpty())
            assertTrue("starts at a block: ${lines.first()}", lines.first().startsWith("[t"))
            assertTrue(lines.any { it.startsWith("[t30]") })
            assertFalse(lines.any { it.startsWith("[t1]") })
            assertTrue(f.length() <= 700)
        } finally { f.delete() }
    }

    @Test fun aFileThatIsNotThereGivesNoLines() {
        assertEquals(emptyList<String>(), EvidenceFile(File("no-such-folder-xyz/none.txt")).lines())
    }

    private fun reportInput(evidence: List<String>) = ReportInput(
        1_800_000_000_000L, "1.0 (1)", "Android 17", metered = false, running = true, startedAtMs = null, status = null, stats = emptyMap(),
        network = NetworkSettings(), chatGlobal = true, chatAlliance = true, ignore = IgnoreSettings(), policy = NotifyPolicy(), calendar = emptyList(),
        recentAlerts = emptyList(), events = emptyList(), keyPresent = true, evidenceLines = evidence,
    )

    @Test fun theReportShowsTheSectionOnlyWhenThereIsEvidence() {
        assertFalse(ReportBuilder.build(reportInput(emptyList())).contains("Battle evidence"))
        val r = ReportBuilder.build(reportInput(listOf("[25 Nov 2026 23:02:52] our_combat: x", "  /fleets doctrines (1 entry):")))
        assertTrue(r, r.contains("== Battle evidence"))
        assertTrue(r, r.contains("[25 Nov 2026 23:02:52] our_combat: x"))
    }

    @Test fun shipBuildsAndFireLogsAreReducedToCounts() {
        val el = """{"fleetElements":[{"id":455,"name":"LEO station 14","duty":{"status":"chasing"},"groups":[{"moveId":null,"ships":[{"name":"P-1","loadout":{"mods":[1,2,3]}},{"name":"P-2","loadout":{"mods":[1]}}]}]}],"fleetMoves":[{"id":1,"interceptId":2121}]}"""
        val bat = """{"battles":[{"id":10,"attackerId":22,"defenderId":5,"passes":[{"fire":[1,2,3],"attackLayout":{"x":1}}]}]}"""
        val t = BattleEvidence.build("x", "y", el, bat)
        assertTrue(t, t.contains("\"ships\":\"2 ships\"") && t.contains("\"status\":\"chasing\"") && t.contains("interceptId"))
        assertFalse(t, t.contains("loadout") || t.contains("attackLayout"))
        assertTrue(t, t.contains("\"attackerId\":22") && t.contains("\"passes\":\"1 items\""))
    }
}
