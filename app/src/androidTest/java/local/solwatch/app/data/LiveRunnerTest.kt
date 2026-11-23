package local.solwatch.app.data

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.solwatch.app.watch.Check
import local.solwatch.app.watch.IntervalSet
import local.solwatch.app.watch.Preset
import local.solwatch.app.watch.Presets
import local.solwatch.app.watch.Runner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * LIVE run of the whole chain (fetch layer + scheduler + research watcher) on a real Android runtime:
 * two steps about 65 s apart, Balanced intervals for research and company only. About 8 reads in all.
 * Needs a key in the app's private folder (files/sol_key.txt), put there for the run and removed afterwards;
 * skipped without it. The key is never logged.
 */
@RunWith(AndroidJUnit4::class)
class LiveRunnerTest {
    @Test
    fun twoLiveStepsSeedQuietlyThenReadResearchAs304() {
        val keyFile = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "sol_key.txt")
        assumeTrue("No key file, test skipped", keyFile.exists())
        val key = keyFile.readText().trim()
        assumeTrue("Key file is empty", key.isNotEmpty())

        val api = SolApi(
            baseUrl = "https://solthegame.com/api/v1",
            keyProvider = { key },
            transport = HttpTransport(),
            cache = MemoryEtagCache(),
            limiter = RateLimiter(MonotonicTime),
            time = MonotonicTime,
            userAgent = "SolWatch-remake-livetest",
        )
        val runner = Runner(api, MonotonicTime, { System.currentTimeMillis() })
        val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it in Runner.HANDLED })

        val first = runner.step(set)
        Log.i("SolLive", "step1 reads=${first.reads} alerts=${first.alerts.size} stopped=${first.stoppedBecause} nextInMs=${first.nextWakeMs?.minus(MonotonicTime.nowMs())}")
        assertNull("first step stopped: ${first.stoppedBecause}", first.stoppedBecause)
        Log.i("SolLive", "step1 alerts: ${first.alerts.map { it.kind + ' ' + it.text }}")
        assertTrue("research, chat and calendar are silent on the first look", first.alerts.none { it.kind.startsWith("research") || it.kind.startsWith("chat") || it.kind == "calendar_countdown" })
        val landing = runner.calendar.firstOrNull { it.id == "landing_rules" }
        assertTrue("landing date is in the calendar", landing != null)
        Log.i("SolLive", "calendar entries=${runner.calendar.size} landing in %.1f h; titles=${runner.calendar.map { it.title }}".format((landing!!.atMs - System.currentTimeMillis()) / 3_600_000.0))
        assertTrue("first step read the game", first.reads >= 3)

        Thread.sleep(65_000)
        val second = runner.step(set)
        Log.i("SolLive", "step2 reads=${second.reads} alerts=${second.alerts.size} kinds=${second.alerts.map { it.kind }} stopped=${second.stoppedBecause}")
        assertNull(second.stoppedBecause)

        val stats = api.statsSnapshot()
        stats.forEach { (path, st) -> Log.i("SolLive", "$path reads=${st.reads} notModified=${st.notModified} wireBytes=${st.wireBytes}") }
        assertEquals("research read twice", 2, stats["/research"]?.reads)
        assertEquals("second research read was a 304", 1, stats["/research"]?.notModified)
        assertEquals("company is not re-read on a quiet minute", 1, stats["/company"]?.reads)
        assertEquals("clock read once: the calendar reuses it", 1, stats["/clock"]?.reads)
    }
}
