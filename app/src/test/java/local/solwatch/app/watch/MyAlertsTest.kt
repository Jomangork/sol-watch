package local.solwatch.app.watch

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MyAlertsTest {
    private val names = MyNames(mapOf("tros" to "Tros"), mapOf("steel" to "Steel"))
    private var t = 0L
    private fun run(e: MyAlertsEngine, rules: List<MyRule>, v: MyValues) = e.update(rules, v, names, 12_000.0, 1_800_000_000_000L + (t++) * 60_000L)

    private val below = MyRule("a", MyRule.MONEY_BELOW, value = 20_000.0)
    private val above = MyRule("b", MyRule.MONEY_ABOVE, value = 60_000.0, level = NotifyLevel.LOUD)

    @Test
    fun aNewRuleAlreadyPastItsLineStaysQuietUntilItCrossesAgain() {
        val e = MyAlertsEngine()
        assertTrue(run(e, listOf(above), MyValues(money = 92_800.0)).isEmpty())
        assertTrue(run(e, listOf(above), MyValues(money = 93_000.0)).isEmpty())
        assertTrue(run(e, listOf(above), MyValues(money = 50_000.0)).isEmpty()) // went back under: re-armed
        val a = run(e, listOf(above), MyValues(money = 61_000.0)).single()
        assertEquals("my_alert_loud", a.kind)
        assertEquals(Priority.URGENT, a.priority)
        assertEquals("My alerts", a.topic)
        assertTrue(a.text, a.text.contains("Money is \$61.00B, over your line of \$60.00B."))
        assertTrue("once only", run(e, listOf(above), MyValues(money = 62_000.0)).isEmpty())
    }

    @Test
    fun aMoneyFigureThatReadsTheSameAsTheLineGetsMoreDigits() {
        val e = MyAlertsEngine()
        val r = MyRule("m", MyRule.MONEY_ABOVE, value = 93_720.0)
        run(e, listOf(r), MyValues(money = 93_710.0))
        val a = run(e, listOf(r), MyValues(money = 93_723.4)).single()
        assertTrue(a.text, a.text.contains("Money is \$93.723B, over your line of \$93.72B."))
    }

    @Test
    fun belowRulesFireOnTheWayDownAndAgainOnlyAfterRecovery() {
        val e = MyAlertsEngine()
        run(e, listOf(below), MyValues(money = 25_000.0))
        assertEquals("my_alert_gentle", run(e, listOf(below), MyValues(money = 19_000.0)).single().kind)
        assertTrue(run(e, listOf(below), MyValues(money = 18_000.0)).isEmpty())
        run(e, listOf(below), MyValues(money = 21_000.0))
        assertEquals(1, run(e, listOf(below), MyValues(money = 19_999.0)).size)
    }

    @Test
    fun incomeBelowZeroMeansTurnsNegative() {
        val e = MyAlertsEngine()
        val r = MyRule("i", MyRule.INCOME_BELOW, value = 0.0, level = NotifyLevel.SILENT)
        run(e, listOf(r), MyValues(income = 12.0))
        val a = run(e, listOf(r), MyValues(income = -3.0)).single()
        assertEquals("my_alert_silent", a.kind)
        assertEquals("Income turned negative", a.title)
        assertEquals("Income turns negative", e.describe(r, names))
    }

    @Test
    fun stockSuppliesAndResearchUseTheirOwnFigures() {
        val e = MyAlertsEngine()
        val rules = listOf(
            MyRule("s", MyRule.STOCK_HOURS, value = 4.0, place = "tros", good = "steel"),
            MyRule("c", MyRule.SUPPLIES_HOURS, value = 24.0, place = "tros"),
            MyRule("r", MyRule.RESEARCH_MINUTES, value = 5.0),
        )
        run(e, rules, MyValues(stockHours = mapOf("tros|steel" to 10.0), supplyHours = mapOf("tros" to 100.0), researchMinutes = 30.0, researchName = "Decoys"))
        val out = run(e, rules, MyValues(stockHours = mapOf("tros|steel" to 3.0), supplyHours = mapOf("tros" to 20.0), researchMinutes = 4.0, researchName = "Decoys"))
        assertEquals(3, out.size)
        assertTrue(out.any { it.title == "Steel running low at Tros" && it.text.contains("about 3 hours") })
        assertTrue(out.any { it.title == "Organic supplies low at Tros" })
        assertTrue(out.any { it.text.startsWith("Decoys finishes in about 4 min") })
    }

    @Test
    fun aStockThatStopsFallingIsReArmedAndShownAsNotRunningDown() {
        val e = MyAlertsEngine()
        val s = MyRule("s", MyRule.STOCK_HOURS, value = 4.0, place = "tros", good = "steel")
        run(e, listOf(s), MyValues(stockHours = mapOf("tros|steel" to 10.0)))
        assertEquals(1, run(e, listOf(s), MyValues(stockHours = mapOf("tros|steel" to 2.0))).size)
        // other stocks are falling but this one is not any more: re-armed
        val other = MyValues(stockHours = mapOf("tros|ice" to 50.0))
        assertTrue(run(e, listOf(s), other).isEmpty())
        run(e, listOf(s), MyValues(stockHours = mapOf("tros|steel" to 9.0)))
        assertEquals(1, run(e, listOf(s), MyValues(stockHours = mapOf("tros|steel" to 3.0))).size)
        assertEquals("Not running down now", e.status(s, other, names))
    }

    @Test
    fun anUnknownFigureChangesNothing() {
        val e = MyAlertsEngine()
        run(e, listOf(below), MyValues(money = 25_000.0))
        assertTrue(run(e, listOf(below), MyValues()).isEmpty())
        assertEquals("the state was kept", 1, run(e, listOf(below), MyValues(money = 10_000.0)).size)
    }

    @Test
    fun aSwitchedOffRuleIsQuietAndComesBackAsANewRule() {
        val e = MyAlertsEngine()
        run(e, listOf(below), MyValues(money = 25_000.0))
        assertTrue(run(e, listOf(below.copy(on = false)), MyValues(money = 10_000.0)).isEmpty())
        assertTrue("switched on while already past: quiet", run(e, listOf(below), MyValues(money = 10_000.0)).isEmpty())
    }

    @Test
    fun theListLineShowsTheLiveValueAndPastItsLine() {
        val e = MyAlertsEngine()
        assertEquals("Waiting for the first read", e.status(above, MyValues(), names))
        assertEquals("Now \$92.80B (past its line)", e.status(above, MyValues(money = 92_800.0), names))
        assertEquals("Now \$50.00B", e.status(above, MyValues(money = 50_000.0), names))
        val r = MyRule("r", MyRule.RESEARCH_MINUTES, value = 5.0)
        assertEquals("No research running", e.status(r, MyValues(), names))
        assertEquals("Cluster Warheads: about 49 min left", e.status(r, MyValues(researchMinutes = 49.0, researchName = "Cluster Warheads"), names))
        assertEquals("Money above \$60.00B", e.describe(above, names))
        assertEquals("Steel at Tros runs out within 4 h", e.describe(MyRule("s", MyRule.STOCK_HOURS, value = 4.0, place = "tros", good = "steel"), names))
    }

    @Test
    fun rulesRoundTripThroughJsonAndBadEntriesAreSkipped() {
        val rules = listOf(below, above, MyRule("s", MyRule.STOCK_HOURS, false, 2.5, "tros", "steel", NotifyLevel.SILENT))
        val back = MyRule.listFromJson(MyRule.listToJson(rules))
        assertEquals(rules, back)
        val bad = JSONArray("""[{"id":"x","kind":"nonsense","value":1},{"kind":"money_below","value":1},{"id":"y","kind":"money_below"},{"id":"z","kind":"money_below","value":5,"level":"NONE"}]""")
        val out = MyRule.listFromJson(bad)
        assertEquals(listOf("z"), out.map { it.id })
        assertEquals(NotifyLevel.GENTLE, out[0].level)
        assertTrue(MyRule.listFromJson(null).isEmpty())
    }

    @Test
    fun engineStateSurvivesARestartAndLevelKindsAreRegistered() {
        val e = MyAlertsEngine()
        run(e, listOf(below), MyValues(money = 25_000.0))
        val back = MyAlertsEngine.restore(e.snapshotJson())
        assertEquals(1, run(back, listOf(below), MyValues(money = 10_000.0)).size)
        assertTrue(run(MyAlertsEngine.restore("garbage"), listOf(below), MyValues(money = 10_000.0)).isEmpty())
        for (id in listOf("my_alert_loud", "my_alert_gentle", "my_alert_silent")) assertTrue(AlertKinds.all.any { it.id == id })
        // each rule's own level is the default; a level the user sets for the whole category overrides it
        val loud = Alert("my_alert_loud", Priority.URGENT, "t", "x", 1.0, 1L, "k", "s", "My alerts")
        assertEquals(NotifyLevel.LOUD, NotifyPolicy().levelFor(loud))
        assertEquals(NotifyLevel.NONE, NotifyPolicy(categories = mapOf("My alerts" to NotifyLevel.NONE)).levelFor(loud))
        assertTrue("My alerts" in AlertKinds.categories)
    }
}
