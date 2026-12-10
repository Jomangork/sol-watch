package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** d37 (item 2): the warning ladder 72/48/24/12/6/1, loud from 12 h, storage skip rule, 15-minute critical warnings, quiet-hours setting. */
class D58Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private fun at(day: Double) = clock.realMsFor(day)
    private val places = mapOf("lapland" to "Lapland", "moon/aristarchus" to "Aristarchus", "io/outpost1" to "Outpost One")

    @Test fun theSharedLadderIsNowSixHoursNotFour() {
        assertEquals(listOf(72, 48, 24, 12, 6, 1), CountdownWatcher.LEGACY_MARKS)
        assertEquals(listOf(72, 24, 12, 6, 1), CountdownWatcher.DEFAULT_MARKS) // the calendar ladder is unchanged
    }

    @Test fun anOldCountdownStateWithNoMarksStillMeansTheOldFourHourLadder() {
        // saved before d32 (no marks in it): index 4 was the 4 h mark; in the 72/24/12/6/1 ladder that is the 6 h mark (index 3)
        val w = CountdownWatcher.restore("""{"late@12620.000":4}""")
        assertEquals(3, org.json.JSONObject(w.snapshotJson()).getInt("late@12620.000"))
    }

    // ---- storage: gentle from 72 to 24, loud from 12, and the skip rule
    private fun room(now: Double, hoursToFull: Double) = listOf(StorageRoom("lapland", "dry", 320_000.0, 50_000.0, 270_000.0, 33_222.6, now + hoursToFull))
    private fun StorageWatcher.read(now: Double, h: Double) = update(room(now, h), places, clock, at(now))

    @Test fun storageIsGentleAt24AndLoudFrom12() {
        val w = StorageWatcher()
        w.read(12_100.0, 100.0)
        fun twice(h: Double): Alert { w.read(12_100.5, h); return w.read(12_100.6, h - 0.1).single() }
        val a24 = twice(23.0)
        assertEquals("storage_filling", a24.kind)
        assertEquals(Priority.NORMAL, a24.priority)
        val a12 = twice(11.0)
        assertEquals("storage_filling_soon", a12.kind)
        assertEquals(Priority.URGENT, a12.priority)
        assertTrue(twice(5.0).text.contains("(6 h warning)"))
    }

    @Test fun storageSkipsAMarkWhenTheNextIsUnderAnHourAway() {
        val w = StorageWatcher()
        w.read(12_100.0, 100.0)
        w.read(12_100.1, 12.5) // 12.5 h: the 24 h mark is crossed, the 12 h mark is half an hour away
        assertTrue("24 h skipped", w.read(12_100.2, 12.4).isEmpty())
        w.read(12_100.3, 11.0)
        assertEquals("12 h says it", "storage:lapland|dry:0:12", w.read(12_100.4, 10.9).single().key)
    }

    // ---- power fuel: 15-minute critical warning, once per run-down
    private fun power(qty: Double) = PowerState(
        listOf(PowerPlant(1, "moon/aristarchus", "fusion", 1, null)), listOf(PowerPlace("moon/aristarchus", 1.0, 1.0)), 12_411.0,
        mapOf("moon/aristarchus|he3" to qty), mapOf("moon/aristarchus|he3" to 0.0),
    )

    @Test fun powerFuelGetsOneCriticalWarningAtAboutFifteenMinutes() {
        val w = PowerWatcher()
        w.update(power(1000.0), places, clock, at(12_000.0))
        // one fusion level burns 0.05 t an hour: 0.2 t lasts 4 h, 0.01 t lasts 12 min
        assertTrue(w.update(power(0.2), places, clock, at(12_000.1)).none { it.critical })
        val crit = w.update(power(0.011), places, clock, at(12_000.2)).single { it.critical }
        assertEquals("power_fuel_critical", crit.kind)
        assertEquals(Priority.URGENT, crit.priority)
        assertTrue(crit.title, crit.title == "Helium-3 runs out at Aristarchus in 15 minutes")
        assertTrue("only once", w.update(power(0.010), places, clock, at(12_000.3)).none { it.critical })
        // survives a restart
        val r = PowerWatcher.restore(w.snapshotJson())
        assertTrue(r.update(power(0.009), places, clock, at(12_000.4)).none { it.critical })
        // refuelled, then running down again: a new episode
        w.update(power(1000.0), places, clock, at(12_001.0))
        assertEquals(1, w.update(power(0.011), places, clock, at(12_001.1)).count { it.critical })
    }

    @Test fun theFirstLookInsideFifteenMinutesStaysSilent() {
        val w = PowerWatcher()
        assertTrue(w.update(power(0.011), places, clock, at(12_000.0)).isEmpty())
    }

    // ---- mechanical supplies / Helium-3 stock
    private val goods = mapOf("supplies" to GoodInfo("Mechanical supplies", "refined", 1.0), "steel" to GoodInfo("Steel", "refined", 1.0))

    /** One read of both goods at Lapland (a read that leaves a good out drops its memory, as the app's real reads never do). */
    private fun stockRead(w: StockWatcher, day: Double, supplies: Double, steel: Double) = w.update(
        listOf(StockLine("lapland", "supplies", supplies, -1.0), StockLine("lapland", "steel", steel, -1.0)),
        mapOf("lapland|supplies" to FlowLine(-1.0, 0.0), "lapland|steel" to FlowLine(-1.0, 0.0)), goods, places, clock, at(day),
    )

    @Test fun mechanicalSuppliesGetTheCriticalWarningButOtherGoodsDoNot() {
        val w = StockWatcher()
        stockRead(w, 12_000.0, 100.0, 100.0)
        val crit = stockRead(w, 12_000.1, 0.2, 0.2).single() // 12 min at 1 t an hour; steel at the same level says nothing
        assertEquals("stock_critical", crit.kind)
        assertEquals("Mechanical supplies runs out at Lapland in 15 minutes", crit.title)
        assertTrue(crit.critical)
        assertTrue("once", stockRead(w, 12_000.15, 0.15, 0.15).isEmpty())
    }

    // ---- organic supplies
    private fun company(netDays: Double) =
        """{"sustainment":[{"placeId":"io/outpost1","crew":26,"supplies":{"held":1,"drawPerDay":0.027,"netDaysLeft":$netDays}}]}"""

    @Test fun organicSuppliesGetTheCriticalWarningOnlyWhenNothingLandsInTime() {
        val w = SupplyOutlook()
        val now = at(12_500.0)
        assertTrue(w.update(company(100.0), emptyList(), places, clock, now).isEmpty())
        val out = w.update(company(0.2), emptyList(), places, clock, now)
        val crit = out.single { it.critical }
        assertEquals("supplies_critical", crit.kind)
        assertEquals("Organic supplies run out at Outpost One in 15 minutes", crit.title)
        assertTrue(w.update(company(0.15), emptyList(), places, clock, now).none { it.critical })
        // a big delivery that lands in time: no critical warning
        val w2 = SupplyOutlook()
        w2.update(company(100.0), emptyList(), places, clock, now)
        val covered = w2.update(company(0.2), listOf(Delivery("io/outpost1", 12_500.1, 400.0, "pod")), places, clock, now)
        assertTrue(covered.none { it.critical })
    }

    @Test fun organicSuppliesAreGentleAbove12HoursAndLoudBelow() {
        val now = at(12_500.0)
        val w = SupplyOutlook()
        w.update(company(100.0), emptyList(), places, clock, now)
        assertEquals("supplies_gap_early", w.update(company(23.0), emptyList(), places, clock, now).single().kind)
        val loud = w.update(company(11.0), emptyList(), places, clock, now).single()
        assertEquals("supplies_gap", loud.kind)
        assertEquals(Priority.URGENT, loud.priority)
    }

    // ---- quiet hours setting
    private val zone = TimeZone.getTimeZone("Europe/London")
    private fun night(h: Int): Long = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.MARCH, 10, h, 0, 0) }.timeInMillis

    @Test fun criticalWarningsBreakThroughQuietHoursOnlyWhenTheSettingIsOn() {
        val q = QuietHours(enabled = true, startMin = 22 * 60, endMin = 7 * 60)
        assertFalse("default off", q.criticalBreaksThrough)
        assertEquals(NotifyLevel.SILENT, q.apply(NotifyLevel.LOUD, night(23), zone, critical = true))
        val on = q.copy(criticalBreaksThrough = true)
        assertEquals(NotifyLevel.LOUD, on.apply(NotifyLevel.LOUD, night(23), zone, critical = true))
        assertEquals("an ordinary Loud alert is still quietened", NotifyLevel.SILENT, on.apply(NotifyLevel.LOUD, night(23), zone, critical = false))
        assertEquals("Gentle never breaks through", NotifyLevel.SILENT, on.apply(NotifyLevel.GENTLE, night(23), zone, critical = true))
        // the main switch still mutes everything it did before: off means no quiet window at all
        assertEquals(NotifyLevel.LOUD, on.copy(enabled = false).apply(NotifyLevel.LOUD, night(23), zone, critical = false))
    }

    @Test fun theSettingIsSavedAndTheNotifierHonoursIt() {
        val q = QuietHours(enabled = true, criticalBreaksThrough = true)
        assertEquals(q, QuietHours.fromJson(q.toJson()))
        assertFalse(QuietHours.fromJson("""{"enabled":true}""").criticalBreaksThrough)
        val shown = ArrayList<PlannedNotification>()
        val sink = object : NotificationSink { override fun show(n: PlannedNotification): Boolean { shown += n; return true } }
        val n = Notifier(NotifyPolicy(), sink, nowMs = { night(23) }, zone = zone)
        n.quiet = QuietHours(enabled = true, startMin = 22 * 60, endMin = 7 * 60, criticalBreaksThrough = true)
        val crit = Alert("power_fuel_critical", Priority.URGENT, "T", "text", 1.0, 1L, "k1", "/x", "Power", critical = true)
        val plain = Alert("power_fuel_soon", Priority.URGENT, "T", "text", 1.0, 1L, "k2", "/x", "Power")
        assertEquals(NotifyLevel.LOUD, n.deliver(listOf(crit), 0)!!.level)
        assertEquals(NotifyLevel.SILENT, n.deliver(listOf(plain), 0)!!.level)
        n.quiet = n.quiet.copy(criticalBreaksThrough = false)
        assertEquals(NotifyLevel.SILENT, n.deliver(listOf(crit), 0)!!.level)
    }

    @Test fun theCriticalKindsAreInTheAlertsScreenAndLoudByDefault() {
        for (id in listOf("power_fuel_critical", "stock_critical", "supplies_critical", "supplies_gap_early")) assertTrue(id, AlertKinds.all.any { it.id == id })
        for (id in listOf("power_fuel_critical", "stock_critical", "supplies_critical")) assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel(id))
    }
}
