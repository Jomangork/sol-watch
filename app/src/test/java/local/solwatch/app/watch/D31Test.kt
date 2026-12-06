package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A failure investigation is never listed as finished: when it runs to its due time and the next project starts, say "finished", not "Stopped". */
class D31Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val names = TechNames(mapOf("b" to "Deep-Space Navigation"))
    private fun at(day: Double) = clock.realMsFor(day)
    private fun job(id: String, start: Double, complete: Double) = ResearchJob(id, start, complete, "normal")
    private fun ResearchWatcher.upd(known: Set<String>, j: ResearchJob?, nowMs: Long) = update(ResearchSnapshot(known, j), emptyList(), names, clock, nowMs)

    @Test
    fun aNameIsFailureInvestigationNotTheRawId() {
        assertEquals("Failure investigation", names.name("investigation:179"))
    }

    @Test
    fun anInvestigationThatRanItsCourseThenAnotherStartedSaysFinished() {
        val w = ResearchWatcher()
        w.upd(emptySet(), job("investigation:179", 12_000.0, 12_010.0), at(12_001.0))
        // the due time passes; the next project starts; the investigation is not in the finished list
        val first = w.upd(emptySet(), job("b", 12_010.0, 12_036.0), at(12_010.01))
        val late = first + w.tick(at(12_010.01) + 180_001, names, clock)
        assertEquals(listOf("research_finished"), late.map { it.kind })
        assertTrue(late[0].text, late[0].text.startsWith("Failure investigation finished. Started Deep-Space Navigation."))
        assertTrue(late.none { it.text.contains("Stopped") })
    }

    @Test
    fun aProjectReplacedWellBeforeItsDueTimeStillSaysStopped() {
        val w = ResearchWatcher()
        w.upd(emptySet(), job("investigation:179", 12_000.0, 12_010.0), at(12_001.0))
        w.upd(emptySet(), job("b", 12_005.0, 12_031.0), at(12_005.0))
        val late = w.tick(at(12_005.0) + 180_001, names, clock)
        assertEquals(listOf("research_switched"), late.map { it.kind })
        assertTrue(late[0].text, late[0].text.startsWith("Stopped Failure investigation. Started Deep-Space Navigation."))
    }

    @Test
    fun anInvestigationThatEndsWithNothingNextSaysTheLabIsIdle() {
        val w = ResearchWatcher()
        w.upd(emptySet(), job("investigation:179", 12_000.0, 12_010.0), at(12_001.0))
        w.upd(emptySet(), null, at(12_010.01))
        val late = w.tick(at(12_010.01) + 180_001, names, clock)
        assertEquals(listOf("research_idle"), late.map { it.kind })
        assertTrue(late[0].text, late[0].text.startsWith("Failure investigation finished and nothing else started."))
    }

    @Test
    fun theDueTimeSurvivesARestart() {
        val w1 = ResearchWatcher()
        w1.upd(emptySet(), job("investigation:179", 12_000.0, 12_010.0), at(12_001.0))
        w1.upd(emptySet(), job("b", 12_010.0, 12_036.0), at(12_010.01))
        val w2 = ResearchWatcher.restore(w1.snapshotJson())
        val late = w2.tick(at(12_010.01) + 180_001, names, clock)
        assertEquals(listOf("research_finished"), late.map { it.kind })
    }
}
