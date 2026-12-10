package local.solwatch.app.watch

import local.solwatch.app.data.PathStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun alert(i: Int, text: String = "text $i") =
        StoredAlert(i.toLong(), Alert("research_finished", Priority.NORMAL, "Title $i", text, 1.0, now - i * 1000L, "k$i", "/research", "Research"), now)

    private fun input(
        status: LoopStatus? = LoopStatus(now - 30_000, 4, 1, null, null, null, 120),
        stats: Map<String, PathStats> = mapOf("/research" to PathStats(10, 9, 30_000), "/company" to PathStats(2, 0, 25_000)),
        alerts: List<StoredAlert> = listOf(alert(1), alert(2)),
        calendar: List<CalendarEntry> = emptyList(),
        key: Boolean = true,
        started: Long? = now - 2 * hour,
    ) = ReportInput(
        now, "1.0 (1)", "Android 17", metered = false, running = true, startedAtMs = started, status = status, stats = stats,
        network = NetworkSettings(), chatGlobal = true, chatAlliance = false, ignore = IgnoreSettings(companies = listOf("#93")),
        policy = NotifyPolicy().with("research_started", NotifyLevel.LOUD), calendar = calendar, recentAlerts = alerts,
        events = listOf("1 Jan 00:00:01 turn: 4 reads, 1 alerts"), keyPresent = key,
    )

    @Test
    fun theReportHasEverySectionAndTheNumbersAClaudeNeeds() {
        val r = ReportBuilder.build(input())
        for (h in listOf("SOL WATCH REPORT", "== Watching ==", "== Reads by path", "== Settings ==", "== Calendar ==", "== Recent alerts", "== Recent activity")) {
            assertTrue("missing $h", r.contains(h))
        }
        assertTrue(r.contains("Running: yes, for 120 min") || r.contains("Running: yes, for 2 h 0 min"))
        assertTrue(r, r.contains("TOTAL: 12 reads, 9 unchanged, 0.05 MiB"))
        assertTrue(r.contains("Chat: global on, alliance off."))
        assertTrue(r.contains("companies [#93]"))
        assertTrue("a changed level is listed", r.contains("research_started=Loud"))
        assertTrue(r.contains("Network now: Wi-Fi (not metered)"))
        assertTrue(r, r.contains("About") || r.contains("At this rate"))
    }

    @Test
    fun datesUseEnglishMonthNamesAndTheNoTurnLineAppearsOnlyWhenThereIsNoTurn() {
        val r = ReportBuilder.build(input())
        assertTrue(r, Regex("""\d{1,2} (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) 20\d\d \d\d:\d\d:\d\d""").containsMatchIn(r))
        assertFalse("no month number like M11", Regex("""\sM\d""").containsMatchIn(r))
        assertFalse(r.contains("No turn has run yet."))
        assertTrue(r.contains("Last turn:"))
    }

    @Test
    fun thePowerSectionIsInTheReportOnlyWhenThereAreLines() {
        val with = ReportInput(
            now, "1.0 (1)", "Android 17", metered = false, running = true, startedAtMs = now - 2 * hour, status = null, stats = emptyMap(),
            network = NetworkSettings(), chatGlobal = true, chatAlliance = true, ignore = IgnoreSettings(), policy = NotifyPolicy(), calendar = emptyList(),
            recentAlerts = emptyList(), events = emptyList(), keyPresent = true, powerLines = listOf("Last 24 hours: nothing recorded.", "Android's own figure for the app: not entered."),
        )
        val r = ReportBuilder.build(with)
        assertTrue(r.contains("== Power (what the app itself caused"))
        assertTrue(r.contains("Last 24 hours: nothing recorded."))
        assertFalse(ReportBuilder.build(input()).contains("== Power"))
    }

    @Test
    fun theDailyRateIsOnlyGivenAfterTenMinutesOfRunning() {
        assertFalse(ReportBuilder.build(input(started = now - 5 * 60_000)).contains("At this rate"))
        assertTrue(ReportBuilder.build(input(started = now - 2 * hour)).contains("At this rate"))
    }

    @Test
    fun theKeyNeverAppearsEvenIfItLeaksIntoAnAlertTextOrALogLine() {
        val key = "sol_ABCDEF1234567890"
        val leaky = input(alerts = listOf(alert(1, "oops the key is $key"), alert(2, "header was Authorization: Bearer $key")))
        val r = ReportBuilder.build(leaky, secrets = listOf(key))
        assertFalse(r.contains(key))
        assertTrue(r.contains("[key removed]"))
        // even without being told the key, a Bearer token is removed
        val r2 = ReportBuilder.build(leaky)
        assertFalse(r2.contains("Bearer $key"))
        assertTrue("and it says whether a key is saved without showing it", ReportBuilder.build(input(key = false)).contains("API key saved: NO"))
    }

    @Test
    fun problemsAreImpossibleToMiss() {
        val r = ReportBuilder.build(input(status = LoopStatus(now, 0, 0, "key rejected: check the key", "IllegalStateException", "Boom", 5)))
        assertTrue(r.contains("HELD BACK: key rejected"))
        assertTrue(r.contains("SAVE PROBLEM: IllegalStateException"))
        assertTrue(r.contains("ERROR: Boom"))
    }

    @Test
    fun anEmptyRunStillMakesASensibleReport() {
        val r = ReportBuilder.build(input(status = null, stats = emptyMap(), alerts = emptyList(), started = null))
        assertTrue(r.contains("No turn has run yet."))
        assertTrue(r.contains("== Reads by path (this run) ==\nNone."))
    }

    @Test
    fun alertsAndCalendarAreBounded() {
        val many = (1..60).map { alert(it) }
        val r = ReportBuilder.build(input(alerts = many))
        assertEquals(25, r.lines().count { it.contains("[research_finished]") })
        val cal = (1..9).map { CalendarEntry("e$it", 1.0, now + it * hour, "world", "Event $it", "", false, "", "") } +
            CalendarEntry("old", 1.0, now - hour, "ours", "Old one", "", false, "", "")
        val c = ReportBuilder.build(input(calendar = cal))
        assertTrue(c.contains("10 entries: 1 passed in the last 24 hours (they clear themselves), 9 coming up."))
        assertEquals(5, c.lines().count { it.contains("  Event ") })
    }

    @Test
    fun theEventLogKeepsOnlyTheNewestAndSkipsQuietTurns() {
        val log = EventLog(max = 3)
        log.recordStatus(LoopStatus(now, 0, 0, null, null, null, 0)) // quiet: not recorded
        assertTrue(log.lines().isEmpty())
        repeat(5) { log.recordStatus(LoopStatus(now + it * 1000L, it + 1, 0, null, null, null, 0)) }
        assertEquals(3, log.lines().size)
        assertTrue(log.lines().last().contains("5 reads"))
        log.recordStatus(LoopStatus(now, 0, 0, "paused: OWN_RATE_LIMIT", null, null, 0))
        assertTrue(log.lines().last().contains("held back: paused: OWN_RATE_LIMIT"))
    }
}
