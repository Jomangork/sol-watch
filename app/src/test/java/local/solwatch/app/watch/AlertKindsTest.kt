package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Game
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertKindsTest {
    @Test
    fun everyKindHasAUniqueIdAndReadableText() {
        val ids = AlertKinds.all.map { it.id }
        assertEquals(ids.toSet().size, ids.size)
        assertTrue(AlertKinds.all.all { it.label.isNotBlank() && it.about.isNotBlank() })
    }

    @Test
    fun theDefaultsFollowThePriorityTheWatchersUse() {
        assertEquals(NotifyLevel.NONE, AlertKinds.defaultLevel("research_started")) // LOW
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("research_finished")) // NORMAL
        assertEquals(NotifyLevel.SILENT, AlertKinds.defaultLevel(Notifier.CATCH_UP))
        assertEquals("chat starts quiet", NotifyLevel.SILENT, AlertKinds.defaultLevel("chat_global"))
        assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel("incoming_fleet")) // URGENT
        assertEquals(NotifyLevel.GENTLE, AlertKinds.defaultLevel("something_new"))
    }

    @Test
    fun theTableMatchesTheRealPolicyForEveryKindTheWatchersProduce() {
        // run the real watchers through their kinds and compare their priority-based level with the table
        val seen = LinkedHashMap<String, Alert>()
        val s = Setup()
        val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY })
        s.runner.step(set)
        s.game.research = Game.research(listOf("x", "a"), "b", 12_010.0, 12_020.0)
        s.game.etag = 2
        s.advance(61_000)
        s.runner.step(set).alerts.forEach { seen[it.kind] = it }
        s.advance(9 * 3_600_000L + 55 * 60_000L)
        s.runner.step(set).alerts.forEach { seen[it.kind] = it }
        s.game.fail = true
        repeat(8) { s.advance(61_000); s.runner.step(set).alerts.forEach { seen[it.kind] = it } } // the server verdict is held for 90 s
        assertTrue("saw ${seen.keys}", seen.keys.containsAll(listOf("research_finished", "server_unreachable")))
        val policy = NotifyPolicy()
        for ((kind, alert) in seen) {
            assertTrue("kind $kind is in the table", AlertKinds.all.any { it.id == kind })
            assertEquals(kind, AlertKinds.defaultLevel(kind), policy.levelFor(alert))
        }
    }

    @Test
    fun everyKindBelongsToAKnownCategory() {
        assertTrue(AlertKinds.all.all { it.category in AlertKinds.categories })
        assertTrue("every category has at least one kind", AlertKinds.categories.all { c -> AlertKinds.all.any { it.category == c } })
    }

    @Test
    fun aChosenLevelOverridesTheDefaultAndResetGoesBack() {
        val p = NotifyPolicy().with("research_started", NotifyLevel.LOUD)
        assertEquals(NotifyLevel.LOUD, p.overrides["research_started"])
        assertEquals(NotifyLevel.NONE, p.with("research_started", null).overrides["research_started"] ?: AlertKinds.defaultLevel("research_started"))
    }
}
