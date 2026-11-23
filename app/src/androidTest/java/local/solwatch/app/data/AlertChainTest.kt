package local.solwatch.app.data

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.solwatch.app.watch.AndroidNotifier
import local.solwatch.app.watch.ToneChoice
import local.solwatch.app.watch.NotifyLevel
import local.solwatch.app.watch.Check
import local.solwatch.app.watch.IntervalSet
import local.solwatch.app.watch.Notifier
import local.solwatch.app.watch.NotifyPolicy
import local.solwatch.app.watch.Preset
import local.solwatch.app.watch.Presets
import local.solwatch.app.watch.Runner
import local.solwatch.app.watch.SqliteStore
import local.solwatch.app.watch.WatchLoop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The whole alert path on a real Android runtime with a PRETEND game (no network, no key): a research job finishes,
 * and the alert must reach the real SQLite history and a real notification, once, even across a restart.
 * Needs the notification permission (`adb shell pm grant local.solwatch.app android.permission.POST_NOTIFICATIONS`).
 */
@RunWith(AndroidJUnit4::class)
class AlertChainTest {
    private class ManualTime(var now: Long = 1_800_000_000_000L) : TimeSource {
        override fun nowMs() = now
    }

    private var finished = false
    private var etag = 1

    private val transport = object : Transport {
        override fun get(url: String, headers: Map<String, String>): RawResponse {
            val path = url.substringAfter("/api/v1")
            return when (path) {
                "/clock" -> RawResponse(200, emptyMap(), """{"gameDay":12000.0,"clock":{"epochRealMs":1800000000000,"epochGameDay":12000.0,"timeScale":24}}""", 100)
                "/research" -> {
                    val body = if (finished) """{"techs":["x","a"],"research":null}""" else
                        """{"techs":["x"],"research":{"techId":"a","startDay":12000.0,"completeDay":12010.0,"pace":"normal"}}"""
                    RawResponse(200, mapOf("etag" to "\"r$etag\""), body, body.length)
                }
                "/company" -> RawResponse(200, emptyMap(), """{"queues":[]}""", 20)
                "/reference/techs" -> RawResponse(200, emptyMap(), """{"techs":[{"id":"a","name":"Alpha Drive"}]}""", 40)
                else -> RawResponse(404, emptyMap(), "", 0)
            }
        }
    }

    @Test
    fun aFinishedResearchReachesTheHistoryAndTheNotificationShadeOnceEvenAfterARestart() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val notifier = AndroidNotifier(ctx)
        assumeTrue("notifications not allowed for the app", notifier.canPost())
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancelAll()
        ctx.deleteDatabase("chain-test.db")
        val store = SqliteStore(ctx, "chain-test.db")
        val time = ManualTime()
        val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY })
        fun makeLoop(): WatchLoop {
            val api = SolApi("https://solthegame.com/api/v1", { "fake-key" }, transport, MemoryEtagCache(), RateLimiter(time), time)
            return WatchLoop(Runner(api, time, { time.now }, store), Notifier(NotifyPolicy(), notifier), { set }, time, { time.now }) {}
        }

        try {
            val first = makeLoop()
            first.runOnce() // baseline: Alpha Drive is running
            assertEquals("nothing yet", 0, store.recentAlerts(10).size)

            finished = true
            etag = 2
            time.now += 61_000
            first.runOnce()
            val rows = store.recentAlerts(10)
            assertEquals(listOf("research_idle"), rows.map { it.alert.kind })
            assertTrue(rows[0].alert.text, rows[0].alert.text.contains("Alpha Drive"))

            var active = nm.activeNotifications
            val deadline = System.currentTimeMillis() + 3_000
            while (active.none { it.packageName == ctx.packageName } && System.currentTimeMillis() < deadline) {
                Thread.sleep(100)
                active = nm.activeNotifications
            }
            val mine = active.filter { it.notification.channelId == AndroidNotifier.channelFor(NotifyLevel.GENTLE, ToneChoice()) }
            assertEquals("one Gentle notification showing", 1, mine.size)
            assertEquals("Research lab idle", mine[0].notification.extras.getCharSequence("android.title").toString())

            // the app is restarted: new runner, same database. The same finish must not come again.
            nm.cancelAll()
            time.now += 61_000
            val restarted = makeLoop()
            restarted.runOnce()
            time.now += 61_000
            restarted.runOnce()
            assertEquals("still one alert in the history", 1, store.recentAlerts(10).size)
            Thread.sleep(500)
            assertEquals("and no new notification", 0, nm.activeNotifications.count { it.notification.channelId == AndroidNotifier.channelFor(NotifyLevel.GENTLE, ToneChoice()) })
        } finally {
            store.close()
            ctx.deleteDatabase("chain-test.db")
            nm.cancelAll()
        }
    }
}
