package local.solwatch.app.watch

import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.3.1d2: failed reads are retried at once when the network is reported back; pauses and rate limits are not. */
class D33Test {
    private val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY })

    @Test fun aFailureDelayIsDroppedWhenTheNetworkIsBackButARateLimitHoldStays() {
        val sch = Scheduler()
        sch.postponeAfterFailure(Check.RESEARCH, 100_000)
        sch.postpone(Check.COMPANY, 100_000)
        assertTrue(sch.due(50_000, set).none { it == Check.RESEARCH || it == Check.COMPANY })
        sch.clearFailureHolds()
        val due = sch.due(50_000, set)
        assertTrue("research is due again: $due", Check.RESEARCH in due)
        assertTrue("the rate limit still holds company: $due", Check.COMPANY !in due)
    }

    @Test fun theRunnerReadsAgainAtOnceAfterNetworkBackInsteadOfWaitingOutTheDelay() {
        val s = Setup()
        s.game.fail = true
        val r = Runner(s.rig.api, s.rig.time, { s.rig.time.now }, null)
        r.step(set) // reads fail; each failed check waits 30 s
        s.game.fail = false
        s.advance(5_000)
        assertEquals("still inside the delay", 0, r.step(set).reads)
        r.networkBack()
        assertTrue("reads again straight away", r.step(set).reads > 0)
    }
}
