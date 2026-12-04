package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d17: the widget's second research slot, break-in line, settings and the Mute button. */
class D17Test {
    private val clock = GameClock(epochRealMs = 0L, epochGameDay = GameDate.ANCHOR_DAY, timeScale = 24.0)
    private val now = clock.realMsFor(12500.0)

    private fun build(job2: ResearchJob? = null, slot2: Boolean = false, b: BreakIns? = null, next: Double? = null) =
        Glance.build(now, null, null, null, null, clock, job2 = job2, tech2Name = job2?.let { "Deep Space" }, slot2 = slot2, breakIns = b, nextTryDay = next, attention = listOf("A", "B")) { it }

    @Test
    fun secondSlotShowsOnlyWhenItExists() {
        assertFalse(build().slot2) // one slot: nothing shown
        assertNull(build().research2)
        val job = ResearchJob("deep_space_navigation", 12490.0, 12510.0, "")
        val g = build(job2 = job)
        assertTrue(g.slot2)
        assertEquals("Deep Space", g.research2!!.name)
        assertEquals(0.5, g.research2!!.progress!!, 1e-9)
        val idle = build(slot2 = true) // slot seen before, now empty
        assertTrue(idle.slot2)
        assertNull(idle.research2)
        assertEquals(listOf("A", "B"), g.attention)
    }

    @Test
    fun breakInGlanceCountsFilesAndTimesTheNextTry() {
        val b = BreakIns(listOf("a", "b", "c", "d", "e"), emptyList(), 0, 6, 5)
        val g = build(b = b, next = 12500.5).breakIn!!
        assertEquals(5, g.held)
        assertFalse(g.complete)
        assertEquals(clock.realMsFor(12500.5), g.nextTryMs)
        assertNull(build(b = b.copy(triesLeft = 1), next = 12500.5).breakIn!!.nextTryMs) // a try is ready
        assertTrue(build(b = b.copy(files = listOf("a", "b", "c", "d", "e", "f"))).breakIn!!.complete)
    }

    @Test
    fun theSecondSlotIsRememberedAcrossARestart() {
        val store = MemoryStore()
        val w = Research2Watch(store)
        assertFalse(w.slotSeen)
        w.update(ResearchJob("strike_craft", 12500.0, 12520.0, ""), TechNames(), clock, 0)
        assertTrue(w.slotSeen)
        assertTrue(Research2Watch(store).slotSeen)
        Research2Watch(store).update(null, TechNames(), clock, 1) // now idle: still known
        assertTrue(Research2Watch(store).slotSeen)
    }

    @Test
    fun widgetSettingsRoundTripAndOldOnesKeepTheDefaults() {
        val w = WidgetSettings(items = 4, showLogo = false, showBreakIn = false, showRefresh = false, showMute = false, showMoney = false, muteMode = MuteSpan.MORNING)
        assertEquals(w, WidgetSettings.fromJson(w.toJson()))
        val old = WidgetSettings.fromJson("""{"items":5,"showLogo":false}""")
        assertEquals(5, old.items)
        assertFalse(old.showLogo)
        assertTrue(old.showUrgent && old.showAttention && old.showNextEvent && old.showMoney && old.showResearch && old.showArrivals && old.showBreakIn && old.showRefresh && old.showMute)
    }

    @Test
    fun muteTurnsLoudAndGentleIntoSilentUntilItEnds() {
        var t = 1_000L
        val n = Notifier(NotifyPolicy(), NotificationSink { true }, nowMs = { t })
        val urgent = Alert("x_kind", Priority.URGENT, "Title", "text", 1.0, 1L, "k", "/x", "X")
        val before = n.plan(listOf(urgent), 0L)!!.level
        assertTrue(before == NotifyLevel.LOUD || before == NotifyLevel.GENTLE)
        n.muteUntilMs = 5_000L
        assertEquals(NotifyLevel.SILENT, n.plan(listOf(urgent), 0L)!!.level) // muted: still shown, without sound
        t = 5_000L
        assertEquals(before, n.plan(listOf(urgent), 0L)!!.level) // over
    }
}
