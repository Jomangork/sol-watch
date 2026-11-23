package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Game
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifierTest {
    private class Recorder : NotificationSink {
        val shown = ArrayList<PlannedNotification>()
        override fun show(n: PlannedNotification): Boolean { shown += n; return true }
    }

    private fun alert(kind: String, p: Priority, key: String = kind, ms: Long = 1_000, text: String = "$kind happened") =
        Alert(kind, p, "T-$kind", text, 1.0, ms, key, "/x", "X")

    private val rec = Recorder()
    private val notifier = Notifier(NotifyPolicy(), rec)

    @Test
    fun levelsAreLoudGentleSilentNoneInThatOrder() {
        assertEquals(listOf("Loud", "Gentle", "Silent", "None"), NotifyLevel.values().map { it.label })
        assertTrue(NotifyLevel.LOUD < NotifyLevel.GENTLE && NotifyLevel.GENTLE < NotifyLevel.SILENT && NotifyLevel.SILENT < NotifyLevel.NONE)
    }

    @Test
    fun theTimeShownOnANotificationIsKeptSaneBecauseAndroidDroppedOneStamped1970() {
        val now = 1_800_000_000_000L
        assertEquals(now - 5_000, NotificationTime.clamp(now - 5_000, now))
        assertEquals(now - NotificationTime.MAX_AGE_MS, NotificationTime.clamp(1L, now))
        assertEquals(now - NotificationTime.MAX_AGE_MS, NotificationTime.clamp(0L, now))
        assertEquals(now + NotificationTime.MAX_AHEAD_MS, NotificationTime.clamp(now + 10 * 24 * 3_600_000L, now))
    }

    @Test
    fun noAlertsMeansNoNotification() {
        assertNull(notifier.deliver(emptyList(), 0))
        assertTrue(rec.shown.isEmpty())
    }

    @Test
    fun oneAlertIsOneNotificationAtItsDefaultLevel() {
        val n = notifier.deliver(listOf(alert("a", Priority.URGENT)), 0)!!
        assertEquals(NotifyLevel.LOUD, n.level)
        assertEquals("T-a", n.title)
        assertEquals(listOf(n), rec.shown)
        assertEquals(NotifyLevel.GENTLE, notifier.plan(listOf(alert("b", Priority.NORMAL)), 0)!!.level)
    }

    @Test
    fun silentAlertsSendNothingButOthersStillDo() {
        assertNull(notifier.deliver(listOf(alert("low", Priority.LOW)), 0))
        val n = notifier.deliver(listOf(alert("low", Priority.LOW), alert("n", Priority.NORMAL)), 0)!!
        assertEquals("T-n", n.title)
        assertEquals(1, n.lines.size)
    }

    @Test
    fun theUserCanSetAnyKindToAnyLevel() {
        val p = NotifyPolicy().with("research_idle", NotifyLevel.LOUD).with("research_started", NotifyLevel.GENTLE)
        assertEquals(NotifyLevel.LOUD, p.levelFor(alert("research_idle", Priority.NORMAL)))
        assertEquals(NotifyLevel.GENTLE, p.levelFor(alert("research_started", Priority.LOW)))
        val silent = p.with("research_idle", NotifyLevel.NONE)
        assertNull(Notifier(silent, rec).deliver(listOf(alert("research_idle", Priority.NORMAL)), 0))
        assertEquals("clearing goes back to the default", NotifyLevel.GENTLE, silent.with("research_idle", null).levelFor(alert("research_idle", Priority.NORMAL)))
    }

    @Test
    fun severalAlertsMakeOneBundleAtTheLoudestLevel() {
        val n = notifier.deliver(
            listOf(alert("a", Priority.NORMAL, ms = 10), alert("b", Priority.URGENT, ms = 30), alert("c", Priority.NORMAL, ms = 20)), 0,
        )!!
        assertEquals(1, rec.shown.size)
        assertEquals(NotifyLevel.LOUD, n.level)
        assertEquals("3 SOL alerts", n.title)
        assertEquals(3, n.lines.size)
        assertEquals(30L, n.whenMs)
        assertFalse(n.catchUp)
    }

    @Test
    fun aLongGapWithSeveralAlertsGivesOneWhileYouWereAwaySummary() {
        val alerts = listOf(alert("a", Priority.URGENT, ms = 5), alert("b", Priority.NORMAL, ms = 9))
        val n = notifier.deliver(alerts, gapMs = 3_600_000)!!
        assertTrue(n.catchUp)
        assertEquals("While you were away", n.title)
        assertEquals("2 things happened", n.text)
        assertEquals("its own level (Silent by default), not the loudest alert's", NotifyLevel.SILENT, n.level)
        assertEquals(1, rec.shown.size)
    }

    @Test
    fun theSummaryCanBeTurnedNoneAndAShortGapOrSingleAlertIsNotASummary() {
        val alerts = listOf(alert("a", Priority.NORMAL), alert("b", Priority.NORMAL, key = "b"))
        assertNull(Notifier(NotifyPolicy().with(Notifier.CATCH_UP, NotifyLevel.NONE), rec).deliver(alerts, 3_600_000))
        assertFalse(notifier.plan(alerts, gapMs = 60_000)!!.catchUp)
        assertFalse(notifier.plan(listOf(alert("a", Priority.NORMAL)), gapMs = 3_600_000)!!.catchUp)
    }

    @Test
    fun theSavedPolicyRoundTripsAndADamagedOneFallsBackToDefaults() {
        val p = NotifyPolicy().with("x", NotifyLevel.SILENT).with("y", NotifyLevel.LOUD)
        assertEquals(p, NotifyPolicy.fromJson(p.toJson()))
        assertEquals(NotifyPolicy(), NotifyPolicy.fromJson("{ broken"))
        assertEquals(NotifyPolicy(), NotifyPolicy.fromJson(null))
        assertEquals(NotifyPolicy(), NotifyPolicy.fromJson("""{"x":"VERY_LOUD"}"""))
    }

    @Test
    fun theMostSpecificChoiceWins_kindThenCategoryThenBuiltIn() {
        val idle = alert("research_idle", Priority.NORMAL)
        val incoming = alert("incoming_fleet", Priority.URGENT)
        val chat = alert("chat_global", Priority.NORMAL)
        val p = NotifyPolicy()
        assertEquals("built-in: a normal kind follows its category, which starts at Gentle", NotifyLevel.GENTLE, p.levelFor(idle))
        assertEquals("built-in: an urgent kind is Loud", NotifyLevel.LOUD, p.levelFor(incoming))
        assertEquals("built-in: chat starts at Silent", NotifyLevel.SILENT, p.levelFor(chat))
        val cat = p.withCategory("Research", NotifyLevel.NONE)
        assertEquals("the category choice beats the built-in", NotifyLevel.NONE, cat.levelFor(idle))
        assertEquals("a category does not touch other categories", NotifyLevel.LOUD, cat.levelFor(incoming))
        val own = cat.with("research_idle", NotifyLevel.LOUD)
        assertEquals("the kind's own choice beats the category", NotifyLevel.LOUD, own.levelFor(idle))
        assertEquals("the other research kinds still follow the category", NotifyLevel.NONE, own.levelFor(alert("research_finished", Priority.NORMAL)))
        assertEquals("clearing the own choice goes back to the category", NotifyLevel.NONE, own.with("research_idle", null).levelFor(idle))
        assertEquals("clearing the category goes back to the built-in", NotifyLevel.GENTLE, cat.withCategory("Research", null).levelFor(idle))
    }

    @Test
    fun anUnknownKindFollowsItsPriority() {
        assertEquals(NotifyLevel.LOUD, NotifyPolicy().levelFor(alert("zzz", Priority.URGENT)))
        assertEquals(NotifyLevel.GENTLE, NotifyPolicy().levelFor(alert("zzz", Priority.NORMAL)))
        assertEquals(NotifyLevel.NONE, NotifyPolicy().levelFor(alert("zzz", Priority.LOW)))
    }

    @Test
    fun anOldSavedPolicyIsMovedDownOneStepOnceAndTheNewFormatIsLeftAlone() {
        // version 1 (no "v"): Loud stays, Gentle (no sound) becomes Silent, Silent (no notification) becomes None
        val old = """{"research_finished":"LOUD","chat_global":"GENTLE","craft_launched":"SILENT"}"""
        val migrated = NotifyPolicy.fromJson(old)
        assertEquals(NotifyLevel.LOUD, migrated.overrides["research_finished"])
        assertEquals(NotifyLevel.SILENT, migrated.overrides["chat_global"])
        assertEquals(NotifyLevel.NONE, migrated.overrides["craft_launched"])
        assertTrue(migrated.categories.isEmpty())
        // after saving, the new format has a version, so loading it again does not move anything a second time
        assertEquals(migrated, NotifyPolicy.fromJson(migrated.toJson()))
        assertTrue(migrated.toJson().contains("\"v\":2"))
        // category choices are saved too
        val withCat = migrated.withCategory("Chat", NotifyLevel.NONE)
        assertEquals(withCat, NotifyPolicy.fromJson(withCat.toJson()))
    }

    // ---- with the runner: the gap after a restart ----

    private val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY })

    @Test
    fun theFirstStepAfterARestartReportsHowLongTheAppWasOff() {
        val st = MemoryStore()
        val s = Setup(store = st)
        assertEquals("a brand new install has no gap", 0L, s.runner.step(set).gapMs)
        s.game.research = Game.research(listOf("x", "a"), null, 0.0, 0.0)
        s.game.etag = 2
        s.advance(2 * 3_600_000L)
        val back = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, st)
        val step = back.step(set)
        assertTrue("gap about 2 h, was ${step.gapMs}", step.gapMs in 2 * 3_600_000L - 60_000..2 * 3_600_000L)
        assertEquals("only the first step", 0L, run { s.advance(61_000); back.step(set).gapMs })
        assertNotNull(st.loadState("meta"))
    }

    @Test
    fun aRestartAfterAGapAnnouncesWhatHappenedAsOneSummary() {
        val st = MemoryStore()
        val s = Setup(store = st)
        s.runner.step(set)
        // two techs finish while the app is off (Alpha was running; Beta appears too)
        s.game.research = Game.research(listOf("x", "a", "b"), null, 0.0, 0.0)
        s.game.etag = 2
        s.advance(3 * 3_600_000L)
        val step = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, st).step(set)
        assertTrue(step.alerts.isNotEmpty())
        val n = Notifier(NotifyPolicy().with("research_idle", NotifyLevel.LOUD), rec).deliver(step)
        assertNotNull(n)
        assertEquals(1, rec.shown.size)
    }
}
