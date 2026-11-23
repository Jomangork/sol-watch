package local.solwatch.app.watch

import local.solwatch.app.data.ok
import local.solwatch.app.watch.RunnerTest.Setup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class CraftTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val hour = 3_600_000L
    private fun at(day: Double) = clock.realMsFor(day)

    private fun mission(id: Int, status: String, arrive: Double = 12_010.0, name: String = "Coyote-$id", outcome: String? = null, queued: Boolean = false, company: Int = 22) =
        """{"id":$id,"companyId":$company,"name":"$name","status":"$status","destinationId":"callisto","launchDay":12000.0,"arriveDay":$arrive,"endDay":${if (status == "transit") "null" else "12009.0"},"outcome":${if (outcome == null) "null" else "\"$outcome\""},"rangeQueued":$queued,"launchRegion":"guiana"}"""

    private fun craft(vararg missions: String, losses: String = "[]", safe: String = "[]", capsules: String = "[]") =
        CraftParse.parse("""{"missions":[${missions.joinToString(",")}],"losses":$losses,"safeMode":$safe,"capsules":$capsules}""")

    private fun seeded(vararg missions: String): CraftWatcher = CraftWatcher().also { it.update(craft(*missions), 22, clock, at(12_001.0)) }

    @Test
    fun theFirstLookRecordsEverythingAndSendsNothing() {
        val w = CraftWatcher()
        val a = w.update(craft(mission(1, "transit"), mission(2, "active"), losses = """[{"id":5,"name":"Old","cause":"x"}]"""), 22, clock, at(12_001.0))
        assertTrue(a.isEmpty())
    }

    @Test
    fun arrivalCompletionAndFailureEachGiveOneAlertWithTheRightKindAndPriority() {
        val w = seeded(mission(1, "transit"), mission(2, "transit"), mission(3, "transit"))
        val a = w.update(
            craft(mission(1, "active", outcome = "Entered orbit around Callisto, earning 120 RP"), mission(2, "complete", outcome = "Delivered 64 crew"), mission(3, "failed", outcome = "Engine failure")),
            22, clock, at(12_011.0),
        )
        assertEquals(listOf("craft_arrived", "craft_completed", "craft_failed"), a.map { it.kind })
        assertEquals("Coyote-1 arrived at Callisto and is operating. Entered orbit around Callisto, earning 120 RP.", a[0].text)
        assertEquals(Priority.NORMAL, a[0].priority)
        assertEquals(Priority.URGENT, a[2].priority)
        assertTrue(a.all { it.topic == "Craft" && it.source == "/craft" })
        assertTrue("never twice", w.update(craft(mission(1, "active"), mission(2, "complete"), mission(3, "failed")), 22, clock, at(12_012.0)).isEmpty())
    }

    @Test
    fun aLaunchOfOursNewCraftAndADecommissionAreNotAnnouncedButAPadAndOtherChangesAre() {
        val w = seeded(mission(1, "preparing", queued = true), mission(2, "active"), mission(3, "derelict"), mission(4, "active"))
        val a = w.update(
            craft(
                mission(1, "preparing", queued = false), mission(2, "complete", outcome = "Decommissioned by us"), mission(3, "active"),
                mission(4, "safe_waiting"), mission(9, "transit"),
            ),
            22, clock, at(12_002.0),
        )
        assertEquals(listOf("craft_on_pad", "craft_status"), a.map { it.kind })
        assertTrue(a[1].text, a[1].text.contains("is now safe_waiting (was active)"))
        val launched = w.update(craft(mission(1, "transit"), mission(2, "complete"), mission(3, "active"), mission(4, "safe_waiting"), mission(9, "transit")), 22, clock, at(12_003.0))
        assertEquals(listOf("craft_launched"), launched.map { it.kind })
        assertEquals(Priority.LOW, launched[0].priority)
    }

    @Test
    fun safeModeFromAHazardIsOneLinePerHazardAndOneWeSetIsPerCraft() {
        val w = seeded(mission(1, "active"), mission(2, "active"), mission(3, "active"))
        val a = w.update(
            craft(mission(1, "active"), mission(2, "active"), mission(3, "active"), safe = """[{"eventId":77,"missionId":1},{"eventId":77,"missionId":2},{"eventId":null,"missionId":3}]"""),
            22, clock, at(12_002.0),
        )
        assertEquals(2, a.size)
        assertTrue(a.any { it.text == "2 craft entered safe mode because of a hazard." })
        assertTrue(a.any { it.text == "Coyote-3 entered safe mode." })
        val again = w.update(craft(mission(1, "active"), mission(2, "active"), mission(3, "active"), safe = """[{"eventId":77,"missionId":1},{"eventId":77,"missionId":2},{"eventId":77,"missionId":4},{"eventId":null,"missionId":3}]"""), 22, clock, at(12_003.0))
        assertTrue("the same hazard is not announced again: ${again.map { it.text }}", again.isEmpty())
    }

    @Test
    fun aNewLossIsAnnouncedWithItsDetailsAndOnlyOnce() {
        val w = CraftWatcher()
        w.update(craft(mission(1, "active"), losses = """[{"id":5,"name":"Old","cause":"x"}]"""), 22, clock, at(12_001.0)) // the baseline already has loss 5
        val loss = """[{"id":5,"name":"Old","cause":"x"},{"id":6,"name":"Hackney-5","type":"Crew pod","cause":"The Colossus failed during ascent","crewLost":3,"crewSaved":1,"valueLost":1234.5,"day":12002.0}]"""
        val a = w.update(craft(mission(1, "active"), losses = loss), 22, clock, at(12_003.0))
        assertEquals(listOf("craft_lost"), a.map { it.kind })
        assertEquals("Hackney-5 (Crew pod) lost: The Colossus failed during ascent. Crew lost 3, saved 1. Value lost \$1.23B.", a[0].text)
        assertEquals(Priority.URGENT, a[0].priority)
        assertTrue(w.update(craft(mission(1, "active"), losses = loss), 22, clock, at(12_004.0)).isEmpty())
    }

    @Test
    fun escapeCapsulesAreAnnouncedWhenTheyAppearEvenAtTheFirstLookAndWhenTheyGo() {
        val w = CraftWatcher()
        val first = w.update(craft(mission(1, "active"), capsules = """[{"id":3,"placeId":"callisto"}]"""), 22, clock, at(12_001.0))
        assertEquals(listOf("escape_capsule"), first.map { it.kind })
        assertTrue(first[0].text.contains("Callisto"))
        assertTrue(w.update(craft(mission(1, "active"), capsules = """[{"id":3,"placeId":"callisto"}]"""), 22, clock, at(12_002.0)).isEmpty())
        assertEquals(listOf("escape_capsule_gone"), w.update(craft(mission(1, "active")), 22, clock, at(12_003.0)).map { it.kind })
    }

    @Test
    fun onlyOurOwnMissionsCount() {
        val w = seeded(mission(1, "transit"))
        val a = w.update(craft(mission(1, "transit"), mission(8, "failed", company = 5)), 22, clock, at(12_002.0))
        assertTrue(a.isEmpty())
    }

    @Test
    fun theNextDueTimeIsJustAfterTheEarliestArrivalAndALateCraftIsRetriedAFewTimes() {
        val w = seeded(mission(1, "transit", arrive = 12_005.0), mission(2, "transit", arrive = 12_003.0), mission(3, "active"))
        assertEquals(at(12_003.0) + 5_000, w.nextDueMs(at(12_001.0), clock))
        // the time has passed and the craft is still in transit: look again in a minute, a few times, then leave it to the slow read
        var now = at(12_003.0) + 6_000
        w.update(craft(mission(1, "transit", arrive = 12_005.0), mission(2, "transit", arrive = 12_003.0)), 22, clock, now)
        assertEquals(now + 60_000, w.nextDueMs(now, clock))
        repeat(6) { now += 60_000; w.update(craft(mission(1, "transit", arrive = 12_005.0), mission(2, "transit", arrive = 12_003.0)), 22, clock, now) }
        assertEquals("craft 1 is still ahead", at(12_005.0) + 5_000, w.nextDueMs(now, clock))
        now = at(12_005.0) + 10_000
        repeat(7) { now += 60_000; w.update(craft(mission(1, "transit", arrive = 12_005.0), mission(2, "transit", arrive = 12_003.0)), 22, clock, now) }
        assertNull("given up: left to the safety read", w.nextDueMs(now, clock))
        assertNull(seeded(mission(1, "active")).nextDueMs(at(12_001.0), clock))
    }

    @Test
    fun theStateSurvivesARestartSoAnArrivalWhileOffIsAnnouncedOnceAndRepeatsNothing() {
        val w = seeded(mission(1, "transit"))
        val back = CraftWatcher.restore(w.snapshotJson())
        val a = back.update(craft(mission(1, "active")), 22, clock, at(12_020.0))
        assertEquals(listOf("craft_arrived"), a.map { it.kind })
        assertTrue(CraftWatcher.restore(back.snapshotJson()).update(craft(mission(1, "active")), 22, clock, at(12_021.0)).isEmpty())
        assertTrue("a damaged state starts quiet", CraftWatcher.restore("{ broken").update(craft(mission(1, "active")), 22, clock, at(12_021.0)).isEmpty())
    }

    @Test
    fun theRealSavedReplyParsesSeedsQuietlyAndGivesDueTimes() {
        val f = File("../../prototype/samples/craft.json")
        assumeTrue("saved sample not on this PC", f.exists())
        val data = CraftParse.parse(f.readText())
        assertTrue("a long list of our missions (it was exactly 200 once and 196 later, so it is not a fixed cap): ${data.missions.size}", data.missions.size > 100)
        assertTrue(data.missions.any { it.status == "transit" })
        val w = CraftWatcher()
        val now = clock.realMsFor(12_165.0)
        assertTrue(w.update(data, 22, clock, now).isEmpty())
        val due = w.nextDueMs(now, clock)
        assertTrue("a due time exists", due != null && due > now)
        println("real craft: ${data.missions.count { it.status == "transit" }} in transit, next due in ${(due!! - now) / 60_000.0} min; losses ${data.losses.size}")
    }

    // ---- through the runner: the arrival timer ----

    @Test
    fun theTimerReadsJustAfterAnArrivalEvenWhenTheNormalReadIsOnceADay() {
        val s = Setup()
        var body = """{"missions":[${mission(1, "transit", arrive = 12_002.0)}],"losses":[],"safeMode":[],"capsules":[]}"""
        s.game.override = { path ->
            when (path) {
                "/me" -> ok("""{"id":22}""")
                "/craft" -> ok(body)
                else -> null
            }
        }
        val daily = IntervalSet(mapOf(Check.CRAFT to 86_400))
        val first = s.runner.step(daily)
        assertTrue(first.alerts.isEmpty())
        val crafts = { s.paths().count { it == "/craft" } }
        assertEquals(1, crafts())
        val arrivalWake = first.nextWakeMs!!
        assertEquals("wakes 2 h + 5 s after the start", s.rig.time.now + 2 * hour + 5_000, arrivalWake)

        s.advance(hour)
        s.runner.step(daily)
        assertEquals("nothing read an hour in: the daily read is far off", 1, crafts())

        body = """{"missions":[${mission(1, "active", arrive = 12_002.0, outcome = "Entered orbit around Callisto")}],"losses":[],"safeMode":[],"capsules":[]}"""
        s.advance(hour + 5_000)
        val at = s.runner.step(daily)
        assertEquals("one read at the arrival time", 2, crafts())
        assertEquals(listOf("craft_arrived"), at.alerts.map { it.kind })
        assertNull("nothing left in transit: no more timers, the next wake is the daily read", null)
        assertTrue(at.nextWakeMs!! >= s.rig.time.now + 86_000_000L)
    }
}
