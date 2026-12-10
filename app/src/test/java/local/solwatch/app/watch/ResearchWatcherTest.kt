package local.solwatch.app.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchWatcherTest {
    // 1 game day = 1 real hour = 3,600,000 ms
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val names = TechNames(mapOf("a" to "Alpha", "b" to "Beta", "c" to "Gamma"))
    private fun at(day: Double) = clock.realMsFor(day)
    private fun job(id: String, start: Double, complete: Double) = ResearchJob(id, start, complete, "normal")
    private fun snap(known: Set<String>, job: ResearchJob?) = ResearchSnapshot(known, job)
    private fun queued(id: Long, tech: String, reason: String? = null) = QueuedTech(id, tech, 11_990.0, reason)
    private fun ResearchWatcher.upd(s: ResearchSnapshot, q: List<QueuedTech>, nowMs: Long) = update(s, q, names, clock, nowMs)
    private fun ResearchWatcher.tk(nowMs: Long) = tick(nowMs, names, clock)

    /** A watcher that has already seen "Alpha is running, done at day 12010" at day 12001. */
    private fun seededWithAlpha(): ResearchWatcher = ResearchWatcher(warnMs = 300_000).also {
        it.upd(snap(emptySet(), job("a", 12_000.0, 12_010.0)), emptyList(), at(12_001.0))
    }

    @Test
    fun theFirstUpdateOnlyRecordsABaselineAndSendsNothing() {
        val w = ResearchWatcher(warnMs = 300_000)
        val alerts = w.upd(snap(setOf("x", "y"), job("a", 12_000.0, 12_010.0)), listOf(queued(1, "b")), at(12_001.0))
        assertTrue(alerts.isEmpty())
        assertEquals("the 5-minute warning is scheduled", at(12_010.0) - 300_000, w.nextDueMs())
    }

    @Test
    fun aFinishAndANewJobGiveOneCombinedAlertAndNoIdleAlert() {
        val w = seededWithAlpha()
        val alerts = w.upd(snap(setOf("a"), job("b", 12_010.0, 12_020.0)), listOf(queued(1, "c")), at(12_010.1))
        assertEquals(listOf("research_finished"), alerts.map { it.kind })
        assertEquals("Alpha finished. Started Beta. Done in about 10 hours.", alerts[0].text)
        assertEquals("research:finished:a", alerts[0].key)
        assertTrue(alerts.all { it.topic == "Research" && it.source == "/research" })
    }

    @Test
    fun aStartSeenBeforeTheFinishIsHeldAndGoesOutWithItAsOneAlert() {
        val w = seededWithAlpha()
        val first = w.upd(snap(emptySet(), job("b", 12_010.0, 12_020.0)), listOf(queued(1, "c")), at(12_010.05))
        assertTrue("nothing yet: the finish has not shown", first.isEmpty())
        val second = w.upd(snap(setOf("a"), job("b", 12_010.0, 12_020.0)), listOf(queued(1, "c")), at(12_010.1))
        assertEquals(listOf("research_finished"), second.map { it.kind })
        assertTrue(second[0].text, second[0].text.startsWith("Alpha finished. Started Beta."))
        assertTrue("and the held start is gone, not sent again", w.tk(at(12_010.1) + 400_000).none { it.kind == "research_started" })
    }

    @Test
    fun aStartWithoutAFinishGoesOutOnItsOwnAfterTheGracePeriod() {
        val w = seededWithAlpha()
        w.upd(snap(emptySet(), job("b", 12_005.0, 12_020.0)), emptyList(), at(12_005.0))
        assertNotNull(w.nextDueMs())
        assertTrue(w.tk(at(12_005.0) + 60_000).none { it.kind == "research_started" })
        val late = w.tk(at(12_005.0) + 180_001)
        assertEquals(listOf("research_switched"), late.map { it.kind })
        assertTrue(late[0].text.startsWith("Stopped Alpha. Started Beta."))
    }

    @Test
    fun aHeldStartSurvivesARestart() {
        val w1 = seededWithAlpha()
        w1.upd(snap(emptySet(), job("b", 12_010.0, 12_020.0)), listOf(queued(1, "c")), at(12_010.05))
        val w2 = ResearchWatcher.restore(w1.snapshotJson())
        val a = w2.upd(snap(setOf("a"), job("b", 12_010.0, 12_020.0)), listOf(queued(1, "c")), at(12_010.1))
        assertEquals(listOf("research_finished"), a.map { it.kind })
        assertTrue(a[0].text, a[0].text.contains("Started Beta."))
    }

    @Test
    fun aFinishWithNothingQueuedGivesOneIdleAlertAtOnce() {
        val w = seededWithAlpha()
        val alerts = w.upd(snap(setOf("a"), null), emptyList(), at(12_010.1))
        assertEquals(listOf("research_idle"), alerts.map { it.kind })
        assertTrue(alerts[0].text.contains("Alpha finished and nothing else started"))
        assertNull("nothing is waiting on the clock", w.nextDueMs())
    }

    @Test
    fun aFinishWithSomethingQueuedWaitsForTheGracePeriodThenNamesTheQueueHead() {
        val w = seededWithAlpha()
        val t1 = at(12_010.1)
        val first = w.upd(snap(setOf("a"), null), listOf(queued(1, "b", "The lab is busy"), queued(2, "c")), t1)
        assertEquals("finish is announced at once", listOf("research_finished"), first.map { it.kind })
        assertEquals(t1 + 180_000, w.nextDueMs())

        assertTrue("just before the grace period", w.tk(t1 + 179_999).isEmpty())
        val idle = w.tk(t1 + 180_000)
        assertEquals(listOf("research_idle"), idle.map { it.kind })
        val text = idle[0].text
        assertTrue(text, text.contains("3 min after Alpha finished"))
        assertTrue(text, text.contains("Beta is next in the queue (2 queued) but hasn't started: The lab is busy."))
        assertTrue("only once", w.tk(t1 + 400_000).isEmpty())
        assertNull(w.nextDueMs())
    }

    @Test
    fun aJobThatStartsDuringTheGracePeriodCancelsTheIdleAlert() {
        val w = seededWithAlpha()
        val t1 = at(12_010.1)
        w.upd(snap(setOf("a"), null), listOf(queued(1, "b")), t1)
        val started = w.upd(snap(setOf("a"), job("b", 12_010.12, 12_020.0)), emptyList(), t1 + 60_000)
        assertEquals(listOf("research_started"), started.map { it.kind })
        assertTrue(w.tk(t1 + 600_000).none { it.kind == "research_idle" })
    }

    @Test
    fun theQueueEmptyingDuringTheGracePeriodGivesTheIdleAlertAtOnce() {
        val w = seededWithAlpha()
        val t1 = at(12_010.1)
        w.upd(snap(setOf("a"), null), listOf(queued(1, "b")), t1)
        val alerts = w.upd(snap(setOf("a"), null), emptyList(), t1 + 60_000)
        assertEquals(listOf("research_idle"), alerts.map { it.kind })
        assertTrue(alerts[0].text.contains("The queue has emptied since."))
    }

    @Test
    fun aJobVanishingWithoutAFinishIsReportedAsStopped() {
        val w = seededWithAlpha()
        assertTrue("held a little first", w.upd(snap(emptySet(), null), emptyList(), at(12_005.0)).isEmpty())
        val alerts = w.tk(at(12_005.0) + 180_001)
        assertEquals(listOf("research_stopped"), alerts.map { it.kind })
        assertTrue(alerts[0].text.contains("Alpha"))
        assertTrue("staying idle is not repeated", w.upd(snap(emptySet(), null), emptyList(), at(12_006.0)).isEmpty() && w.tk(at(12_006.0) + 400_000).isEmpty())
    }

    @Test
    fun stoppingOneProjectAndStartingAnotherIsOneSwitchedAlert() {
        val w = seededWithAlpha()
        assertTrue(w.upd(snap(emptySet(), null), emptyList(), at(12_005.0)).isEmpty())
        val a = w.upd(snap(emptySet(), job("b", 12_005.1, 12_020.0)), emptyList(), at(12_005.1))
        assertEquals(listOf("research_switched"), a.map { it.kind })
        assertTrue(a[0].text, a[0].text.startsWith("Stopped Alpha. Started Beta."))
        assertTrue("no stopped alert later", w.tk(at(12_005.1) + 400_000).none { it.kind == "research_stopped" })
    }

    @Test
    fun replacingTheRunningProjectInOneStepIsOneSwitchedAlertAfterAShortWait() {
        val w = seededWithAlpha()
        assertTrue(w.upd(snap(emptySet(), job("b", 12_005.0, 12_020.0)), emptyList(), at(12_005.0)).isEmpty())
        val a = w.tk(at(12_005.0) + 180_001)
        assertEquals(listOf("research_switched"), a.map { it.kind })
        assertTrue(a[0].text, a[0].text.startsWith("Stopped Alpha. Started Beta."))
    }

    @Test
    fun aFinishListedLateAfterTheJobVanishedIsNotReportedAsStopped() {
        val w = seededWithAlpha()
        assertTrue(w.upd(snap(emptySet(), null), listOf(queued(1, "c")), at(12_010.0)).isEmpty())
        val a = w.upd(snap(setOf("a"), null), listOf(queued(1, "c")), at(12_010.02))
        assertTrue(a.none { it.kind == "research_stopped" })
        assertTrue(w.tk(at(12_010.02) + 400_000).none { it.kind == "research_stopped" })
    }

    @Test
    fun theHeldStopSurvivesARestart() {
        val w1 = seededWithAlpha()
        w1.upd(snap(emptySet(), null), emptyList(), at(12_005.0))
        val w2 = ResearchWatcher.restore(w1.snapshotJson())
        val a = w2.upd(snap(emptySet(), job("b", 12_005.1, 12_020.0)), emptyList(), at(12_005.1))
        assertEquals(listOf("research_switched"), a.map { it.kind })
    }

    @Test
    fun theWarningFiresOnceFiveMinutesBeforeTheJobCompletes() {
        val w = seededWithAlpha()
        val complete = at(12_010.0)
        assertEquals(complete - 300_000, w.nextDueMs())
        assertTrue("six minutes before", w.tk(complete - 360_000).isEmpty())
        val soon = w.tk(complete - 240_000)
        assertEquals(listOf("research_ending_soon"), soon.map { it.kind })
        assertTrue(soon[0].text, soon[0].text.contains("Alpha completes in about 4 minutes"))
        assertTrue("never twice", w.tk(complete - 200_000).isEmpty())
        assertTrue(w.tk(complete + 60_000).isEmpty())
        assertNull(w.nextDueMs())
    }

    @Test
    fun aJobChangeCancelsTheOldWarningAndSetsANewOne() {
        val w = seededWithAlpha()
        w.upd(snap(emptySet(), job("b", 12_005.0, 12_020.0)), emptyList(), at(12_005.0))
        assertTrue("Alpha's warning is gone", w.tk(at(12_010.0) - 240_000).none { it.kind == "research_ending_soon" })
        val soon = w.tk(at(12_020.0) - 240_000)
        assertEquals(listOf("research_ending_soon"), soon.map { it.kind })
        assertTrue(soon[0].text.contains("Beta"))
    }

    @Test
    fun aWarningThatWasMissedIsNeverAnnouncedLate() {
        val w = seededWithAlpha()
        assertTrue("first look is after completion", w.tk(at(12_011.0)).isEmpty())
        w.upd(snap(emptySet(), job("a", 12_000.0, 12_010.0)), emptyList(), at(12_011.1))
        assertNull("and it is not re-armed by the next read", w.nextDueMs())
    }

    @Test
    fun theStateSurvivesARestartIncludingWhatWasWaitingAndWhatAlreadyFired() {
        val w = seededWithAlpha()
        val t1 = at(12_010.1)
        w.upd(snap(setOf("a"), null), listOf(queued(1, "b", "reason")), t1)

        val restarted = ResearchWatcher.restore(w.snapshotJson())
        assertEquals(t1 + 180_000, restarted.nextDueMs())
        val idle = restarted.tk(t1 + 180_000)
        assertEquals(listOf("research_idle"), idle.map { it.kind })
        assertTrue(idle[0].text.contains("Beta is next in the queue"))

        val again = ResearchWatcher.restore(restarted.snapshotJson())
        assertTrue("fired keys came back, so it is not repeated", again.tk(t1 + 400_000).isEmpty())
        assertTrue("and the same finish is not announced again", again.upd(snap(setOf("a"), null), emptyList(), t1 + 500_000).isEmpty())
    }

    @Test
    fun severalTechsFinishingTogetherGiveOneAlertNotAFlood() {
        val w = ResearchWatcher(warnMs = 300_000).also { it.upd(snap(emptySet(), job("c", 12_000.0, 12_010.0)), emptyList(), at(12_001.0)) }
        val alerts = w.upd(snap(setOf("a", "b"), job("c", 12_005.0, 12_030.0)), emptyList(), at(12_005.0))
        assertEquals(listOf("research_finished"), alerts.map { it.kind })
        assertEquals("2 research projects finished", alerts[0].title)
        assertTrue(alerts[0].text, alerts[0].text.startsWith("Alpha, Beta finished. Started Gamma."))
    }

    @Test
    fun theFiredMemoryIsBounded() {
        val w = ResearchWatcher(maxFired = 3)
        w.upd(snap(emptySet(), null), emptyList(), at(12_000.0))
        val known = HashSet<String>()
        for (i in 1..6) {
            known += "t$i"
            assertEquals(1, w.upd(snap(HashSet(known), null), emptyList(), at(12_000.0 + i)).size)
        }
        assertEquals(3, JSONObject(w.snapshotJson()).getJSONArray("fired").length())
    }

    @Test
    fun missingDaysDoNotCrashOrBreakTheSavedState() {
        val w = ResearchWatcher(warnMs = 300_000)
        w.upd(snap(emptySet(), ResearchJob("a", Double.NaN, Double.NaN, "")), listOf(QueuedTech(1, "b", Double.NaN, null)), at(12_000.0))
        assertNull("no warning without a completion day", w.nextDueMs())
        val back = ResearchWatcher.restore(w.snapshotJson())
        assertNull(back.nextDueMs())
    }

    @Test
    fun anUpdateReplayedAfterARestartCannotFireTheSameAlertTwice() {
        val before = seededWithAlpha()
        val finishUpdate = snap(setOf("a"), null)
        assertEquals(1, before.upd(finishUpdate, emptyList(), at(12_010.1)).size)
        // pretend the baseline (known techs) was lost but the fired keys were kept
        val json = JSONObject(before.snapshotJson()).put("known", org.json.JSONArray()).toString()
        val restarted = ResearchWatcher.restore(json)
        assertTrue(restarted.upd(finishUpdate, emptyList(), at(12_010.2)).isEmpty())
    }

    @Test
    fun durationTextReadsInRealHoursAndDays() {
        assertEquals("30 min", ResearchWatcher.durationText(0.5))
        assertEquals("about 1 hour", ResearchWatcher.durationText(1.0))
        assertEquals("about 1 hour", ResearchWatcher.durationText(1.3))
        assertEquals("about 10 hours", ResearchWatcher.durationText(10.3))
        assertEquals("about 2.5 days", ResearchWatcher.durationText(60.0))
    }
}
