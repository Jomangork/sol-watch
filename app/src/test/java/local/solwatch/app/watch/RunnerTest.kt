package local.solwatch.app.watch

import local.solwatch.app.data.RawResponse
import local.solwatch.app.data.Rig
import local.solwatch.app.data.ok
import local.solwatch.app.data.status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RunnerTest {
    private val set = IntervalSet(Presets.set(Preset.BALANCED).seconds.filterKeys { it == Check.RESEARCH || it == Check.COMPANY })

    internal class Game {
        var research = research(listOf("x"), "a", 12_000.0, 12_010.0)
        var company = company(emptyList())
        var etag = 1
        var fail = false
        var override: ((String) -> RawResponse?)? = null

        companion object {
            fun research(known: List<String>, job: String?, start: Double, complete: Double): String {
                val j = if (job == null) "null" else """{"techId":"$job","startDay":$start,"completeDay":$complete,"pace":"normal"}"""
                return """{"techs":[${known.joinToString(",") { "\"$it\"" }}],"research":$j}"""
            }

            fun company(queued: List<String>): String =
                """{"queues":[${queued.withIndex().joinToString(",") { """{"id":${it.index + 1},"list":"research","action":{"kind":"research","techId":"${it.value}"},"createdDay":11990.0,"reason":"waiting"}""" }}]}"""
        }
    }

    internal class Setup(val game: Game = Game(), store: Store? = null) {
        val rig = Rig()
        val runner: Runner

        init {
            val start = rig.time.now
            rig.transport.handler = { url, headers ->
                val path = url.substringAfter("/api/v1")
                val custom = game.override?.invoke(path)
                when {
                    custom != null -> custom
                    game.fail -> throw IOException("down")
                    path == "/clock" -> ok("""{"gameDay":12000.0,"clock":{"epochRealMs":$start,"epochGameDay":12000.0,"timeScale":24}}""")
                    path == "/research" ->
                        if (headers["If-None-Match"] == "\"r${game.etag}\"") status(304) else ok(game.research, etag = "W/\"r${game.etag}\"")
                    path == "/company" -> ok(game.company)
                    path == "/reference/techs" -> ok("""{"techs":[{"id":"a","name":"Alpha"},{"id":"b","name":"Beta"}]}""", etag = "\"t1\"")
                    else -> status(404)
                }
            }
            runner = Runner(rig.api, rig.time, { rig.time.now }, store)
        }

        fun paths() = rig.transport.requests.map { it.first.substringAfter("/api/v1") }
        fun advance(ms: Long) = rig.time.advance(ms)
    }

    @Test
    fun theFirstStepReadsWhatItNeedsAndSendsNothing() {
        val s = Setup()
        val step = s.runner.step(set)
        assertTrue(step.alerts.isEmpty())
        assertNull(step.stoppedBecause)
        assertEquals(setOf("/clock", "/reference/techs", "/research", "/company"), s.paths().toSet())
        assertNotNull(step.nextWakeMs)
        assertEquals("company is downloaded once, not twice", 1, s.paths().count { it == "/company" })
        assertEquals(4, step.reads)
    }

    @Test
    fun aQuietStepReadsResearchOnlyAndNeverTheBigCompanyRead() {
        val s = Setup()
        s.runner.step(set)
        val before = s.paths().size
        s.advance(61_000)
        val step = s.runner.step(set)
        assertEquals(listOf("/research"), s.paths().drop(before))
        assertEquals(1, step.reads)
        assertTrue(step.alerts.isEmpty())
    }

    @Test
    fun aFinishWithNothingQueuedGivesOneIdleAlertAndOnlyOnce() {
        val s = Setup()
        s.runner.step(set)
        s.game.research = Game.research(listOf("x", "a"), null, 0.0, 0.0)
        s.game.etag = 2
        s.advance(61_000)
        val step = s.runner.step(set)
        assertEquals(listOf("research_idle"), step.alerts.map { it.kind })
        assertTrue(step.alerts[0].text, step.alerts[0].text.contains("Alpha"))
        s.advance(61_000)
        assertTrue("fire once", s.runner.step(set).alerts.isEmpty())
    }

    @Test
    fun theFiveMinuteWarningComesFromTheDueTimeNotFromExtraReads() {
        val s = Setup()
        s.runner.step(set)
        s.advance(10 * 3_600_000L - 4 * 60_000L) // 4 minutes before day 12010
        val step = s.runner.step(set)
        assertEquals(listOf("research_ending_soon"), step.alerts.map { it.kind })
        assertTrue(step.alerts[0].text.contains("Alpha"))
        assertNull("nothing left waiting", s.runner.watcher.nextDueMs())
    }

    @Test
    fun nextWakeIsTheEarlierOfTheIntervalAndTheWatcherTimer() {
        val s = Setup()
        val step = s.runner.step(set)
        assertEquals(s.rig.time.now + 60_000, step.nextWakeMs) // warning is about 10 h away, so the interval wins
    }

    @Test
    fun offChecksAreNeverRead() {
        val s = Setup()
        val step = s.runner.step(IntervalSet(emptyMap()))
        assertEquals(0, step.reads)
        assertTrue(s.paths().isEmpty())
        assertNull(step.nextWakeMs)
    }

    @Test
    fun checksWithoutAHandlerAreNotReadEvenWhenOn() {
        val s = Setup()
        s.runner.step(Presets.set(Preset.FAST))
        assertTrue(s.paths().none { it in setOf("/craft", "/defense") }) // not wired yet (Industry was wired 2026-11-19); /me is read by the chat and combat checks
    }

    @Test
    fun aKeyLockoutStopsEverythingAndNothingIsReadUntilItEnds() {
        val s = Setup()
        s.game.override = { path ->
            if (path == "/clock") status(429, """{"error":"Too many bad keys. Try again in 5 min."}""", "retry-after" to "300") else null
        }
        val step = s.runner.step(set)
        assertTrue(step.stoppedBecause!!.contains("locked out"))
        assertEquals(1, s.paths().size)
        s.advance(60_000)
        s.runner.step(set)
        assertEquals("no retry loop", 1, s.paths().size)
        s.game.override = null
        s.advance(300_000)
        s.runner.step(set)
        assertTrue(s.paths().size > 1)
    }

    @Test
    fun aRejectedKeyGivesOneLoudAlertSendsNothingMoreAndRecoversWhenANewKeyIsSaved() {
        val s = Setup()
        s.game.override = { path -> if (path == "/clock") status(401, """{"error":"Bad key"}""") else null }
        val first = s.runner.step(set)
        val alert = first.alerts.single { it.kind == "key_rejected" }
        assertEquals(Priority.URGENT, alert.priority)
        assertEquals("Server", alert.topic)
        assertTrue(first.stoppedBecause!!.contains("key rejected"))
        assertEquals(1, s.paths().size)
        assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel("key_rejected"))

        s.advance(61_000)
        val second = s.runner.step(set)
        assertEquals("no request and no repeat alert while it is the same key", 1, s.paths().size)
        assertTrue(second.alerts.none { it.kind == "key_rejected" })
        assertTrue(second.stoppedBecause!!.contains("key rejected"))

        s.game.override = null
        s.rig.key = "sol_A_NEW_KEY"
        s.advance(61_000)
        val third = s.runner.step(set)
        assertTrue("reading starts again by itself", s.paths().size > 1)
        assertNull(third.stoppedBecause)
    }

    @Test
    fun aSectionTheKeyCannotReadIsAnnouncedOnceAndAgainOnlyAfterItReadsFineInBetween() {
        val s = Setup()
        val refuse: (String) -> RawResponse? = { path ->
            if (path == "/research") status(403, """{"error":"This key can't read Research. Its sections are changed in Settings › Account › API keys."}""") else null
        }
        s.game.override = refuse
        val all = ArrayList<Alert>()
        all += s.runner.step(set).alerts
        val first = all.single { it.kind == "key_section_missing" }
        assertEquals("Your key cannot read Research", first.title)
        assertEquals("Server", first.topic)
        repeat(3) { s.advance(601_000); all += s.runner.step(set).alerts }
        assertEquals("said once", 1, all.count { it.kind == "key_section_missing" })

        s.game.override = null // the key now has the section
        s.advance(601_000)
        s.runner.step(set)
        s.game.override = refuse // and loses it again
        s.advance(601_000)
        assertEquals(1, s.runner.step(set).alerts.count { it.kind == "key_section_missing" })
    }

    @Test
    fun aShortServerOutageGivesNoAlert() {
        val s = Setup()
        s.game.fail = true
        val all = ArrayList<Alert>()
        repeat(6) {
            all += s.runner.step(set).alerts
            s.advance(61_000)
        }
        assertEquals("no 90-second server alert any more (d47)", emptyList<String>(), all.map { it.kind })
        s.game.fail = false
        assertEquals(emptyList<String>(), s.runner.step(set).alerts.map { it.kind })
    }

    @Test
    fun brokenJsonDoesNotCrashAndSendsNothing() {
        val s = Setup()
        s.game.research = "not json"
        val step = s.runner.step(set)
        assertTrue(step.alerts.isEmpty())
        assertFalse(s.paths().isEmpty())
    }

    @Test
    fun theKeyNeverAppearsInAnAlert() {
        val s = Setup()
        s.game.fail = true
        val text = (1..5).flatMap { s.advance(61_000); s.runner.step(set).alerts }.joinToString { it.title + it.text }
        assertFalse(text.contains("SECRET"))
    }
}
