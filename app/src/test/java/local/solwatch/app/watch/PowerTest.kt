package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerTest {
    private val hour = 3_600_000L
    private val t0 = 1_800_000_000_000L / hour * hour // on an hour boundary

    @Test
    fun turnsInTheSameHourAddUpAndAnotherHourIsAnotherBucket() {
        val log = PowerLog()
        log.record(t0 + 10, cpuMs = 200, wakeMs = 1_000, reads = 4, notModified = 3, bytes = 10_000, mobile = false, upMs = 30_000)
        log.record(t0 + 20 * 60_000, cpuMs = 100, wakeMs = 500, reads = 1, notModified = 1, bytes = 1_000, mobile = true, upMs = 30_000)
        log.record(t0 + hour + 5, cpuMs = 50, wakeMs = 100, reads = 2, notModified = 0, bytes = 2_000, mobile = false, upMs = 30_000)
        val b = log.buckets()
        assertEquals(2, b.size)
        assertEquals(300L, b[0].cpuMs)
        assertEquals(1_500L, b[0].wakeMs)
        assertEquals(2, b[0].turns)
        assertEquals(5, b[0].reads)
        assertEquals(10_000L, b[0].wifiBytes)
        assertEquals("mobile data counted apart from Wi-Fi", 1_000L, b[0].mobileBytes)
        assertEquals(60_000L, b[0].upMs)
        val all = log.totals(t0)
        assertEquals(7, all.reads)
        assertEquals(3, all.turns)
    }

    @Test
    fun negativeNumbersAreIgnoredAndOnlyTheNewestEightDaysAreKept() {
        val log = PowerLog(keepHours = 3)
        log.record(t0, -5, -5, -1, -1, -100, false, -9)
        assertEquals(0L, log.buckets().single().cpuMs)
        for (i in 1..5) log.record(t0 + i * hour, 1, 1, 1, 0, 1, false, 1)
        assertEquals(3, log.buckets().size)
        assertEquals(t0 / hour + 5, log.buckets().last().hour)
    }

    @Test
    fun totalsCoverOnlyTheRequestedPeriod() {
        val log = PowerLog()
        log.record(t0, 10, 0, 1, 0, 0, false, 0)
        log.record(t0 + 30 * hour, 20, 0, 2, 0, 0, false, 0)
        assertEquals(2, log.totals(t0 + 24 * hour).reads)
        assertEquals(3, log.totals(t0).reads)
    }

    @Test
    fun theLogSurvivesSavingAndADamagedSaveStartsEmpty() {
        val log = PowerLog()
        log.record(t0, 10, 20, 3, 1, 400, true, 30)
        assertEquals(log.buckets(), PowerLog.restore(log.snapshotJson()).buckets())
        assertTrue(PowerLog.restore("{ broken").buckets().isEmpty())
        assertTrue(PowerLog.restore(null).buckets().isEmpty())
    }

    // ---- screen-off windows ----

    @Test
    fun aWindowGivesPercentPerHourAndOnlyLongUnchargedOnesCount() {
        val w = ScreenWindowLog()
        w.screenOff(t0, 90, charging = false, profile = "Balanced")
        w.screenOn(t0 + 5 * hour, 85, charging = false)
        w.screenOff(t0 + 6 * hour, 85, charging = false, profile = "Balanced")
        w.screenOn(t0 + 6 * hour + 20 * 60_000L, 84, charging = false) // too short
        w.screenOff(t0 + 7 * hour, 84, charging = true, profile = "Balanced")
        w.screenOn(t0 + 12 * hour, 100, charging = true) // on the charger: not counted
        w.screenOff(t0 + 13 * hour, 100, charging = false, profile = "Saver")
        w.screenOn(t0 + 15 * hour, 98, charging = false)
        val usable = w.usable()
        assertEquals(listOf("Balanced", "Saver"), usable.map { it.profile })
        val s = w.summaryByProfile()
        assertEquals(1.0, s.getValue("Balanced").second, 1e-9) // 5 % in 5 hours
        assertEquals(1.0, s.getValue("Saver").second, 1e-9) // 2 % in 2 hours
        assertEquals(1, s.getValue("Balanced").first)
    }

    @Test
    fun aStaleOpenWindowIsDroppedAndTheLogSurvivesARestart() {
        val w = ScreenWindowLog()
        w.screenOff(t0, 80, false, "A")
        w.screenOff(t0 + hour, 79, false, "B") // the first never closed (app killed): dropped
        assertEquals(1, w.windows().size)
        w.screenOn(t0 + 3 * hour, 77, false)
        val back = ScreenWindowLog.restore(w.snapshotJson())
        assertEquals(w.windows(), back.windows())
        assertEquals(1, back.usable().size)
        assertTrue(ScreenWindowLog.restore("{ broken").windows().isEmpty())
        w.screenOn(t0 + 4 * hour, 70, false) // no open window: nothing happens
        assertEquals(1, w.windows().size)
    }

    @Test
    fun aRiseInBatteryLevelIsNotCountedAsDrain() {
        val w = ScreenWindowLog()
        w.screenOff(t0, 50, false, "A")
        w.screenOn(t0 + 3 * hour, 60, false) // the level went up (reading error or a late charge)
        assertTrue(w.usable().isEmpty())
    }

    // ---- the words ----

    @Test
    fun theReportLinesSayWhatTheAppDidAndKeepTheTwoKindsOfDrainApart() {
        val log = PowerLog()
        log.record(t0 + 2 * hour, 4_000, 120_000, 40, 30, 3_000_000, false, 3_600_000)
        val w = ScreenWindowLog()
        w.screenOff(t0, 90, false, "Wi-Fi Balanced / mobile Saver")
        w.screenOn(t0 + 6 * hour, 84, false)
        val lines = PowerText.lines(log, w, t0 + 3 * hour, "Android says 2% over 24 h")
        val text = lines.joinToString("\n")
        assertTrue(text, text.contains("Last 24 hours: running 60m 0s, CPU 4s, kept awake 2m 0s, 1 turns, 40 reads (75% unchanged), data 2.86 MiB"))
        assertTrue(text.contains("the PHONE's total, not the app's share"))
        assertTrue(text, text.contains("Wi-Fi Balanced / mobile Saver: 1.00% an hour over 1 window(s), 6.0 hours"))
        assertTrue(text.contains("Android says 2% over 24 h"))
        assertTrue(text.contains("Busiest hour"))
    }

    @Test
    fun anEmptyLogStillGivesSensibleLines() {
        val text = PowerText.lines(PowerLog(), ScreenWindowLog(), t0, "").joinToString("\n")
        assertTrue(text.contains("Last 24 hours: nothing recorded."))
        assertTrue(text.contains("none long enough yet"))
        assertTrue(text.contains("Android's own figure for the app: not entered."))
        assertFalse(text.contains("Busiest hour"))
    }

    @Test
    fun spansReadNaturally() {
        assertEquals("45s", PowerText.span(45_000))
        assertEquals("3m 5s", PowerText.span(185_000))
        assertEquals("2h 10m", PowerText.span(7_800_000))
    }
}
