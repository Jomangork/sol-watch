package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanyWatcherTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val t0 = clock.realMsFor(12_000.0)
    private val names = mapOf("callisto/a" to "Callisto A")

    private fun body(
        hq: Int = 13,
        queues: String = "[]",
        days: Double? = 500.0,
        crew: Double = 80.0,
    ): String {
        val d = days?.toString() ?: "null"
        return """{"facilities":{"hq":$hq,"launch_complex":8},"queues":$queues,
            "sustainment":[{"placeId":"callisto/a","crew":$crew,"supplies":{"netDaysLeft":$d}}]}"""
    }

    private fun run(w: CompanyWatcher, b: String, day: Double = 12_000.0) = w.update(b, names, clock, clock.realMsFor(day))

    private val launch = """[{"id":5,"list":"launch","action":{"kind":"launch","request":{"name":"Footman-11","statement":"Crew for an outpost"}},"reason":"Mission Control is at capacity"}]"""

    @Test
    fun theFirstLookSaysNothing() {
        val w = CompanyWatcher()
        assertTrue(run(w, body(queues = launch, days = 5.0)).isEmpty())
    }

    @Test
    fun aFacilityLevelRiseIsOneAlertOnce() {
        val w = CompanyWatcher()
        run(w, body())
        val a = run(w, body(hq = 14)).single()
        assertEquals("facility_upgraded", a.kind)
        assertEquals("Hq is now level 14.", a.text)
        assertEquals("Company", a.topic)
        assertTrue(run(w, body(hq = 14)).isEmpty())
    }

    @Test
    fun aBlockedLaunchIsAnnouncedOnceWithItsNameAndReason() {
        val w = CompanyWatcher()
        run(w, body())
        val a = run(w, body(queues = launch)).single()
        assertEquals("queue_blocked", a.kind)
        assertEquals("Queued launch Footman-11 (Crew for an outpost): Mission Control is at capacity", a.text)
        assertTrue(run(w, body(queues = launch)).isEmpty())
    }

    @Test
    fun aChangedReasonIsAnnouncedAgainAndPlainBuildReasonsAreIgnored() {
        val w = CompanyWatcher()
        run(w, body())
        val ignored = """[{"id":1,"list":"habitat:x","action":{"kind":"habitat"},"reason":"Level 8 is being built"},
            {"id":2,"list":"research","action":{"kind":"research"},"reason":"The lab is researching X"}]"""
        assertTrue(run(w, body(queues = ignored)).isEmpty())
        run(w, body(queues = launch))
        val other = launch.replace("Mission Control is at capacity", "Waiting for parts")
        assertTrue(run(w, body(queues = other)).single().text.endsWith("Waiting for parts"))
    }

    @Test
    fun aBlockThatClearsAndComesBackIsAnnouncedAgain() {
        val w = CompanyWatcher()
        run(w, body())
        run(w, body(queues = launch))
        run(w, body())
        assertEquals(1, run(w, body(queues = launch)).size)
    }

    @Test
    fun suppliesWarnAtTheMarkOnceAndTheSoonKindIsUrgent() {
        val w = CompanyWatcher()
        run(w, body(days = 100.0)) // first look: silent
        assertTrue(run(w, body(days = 80.0)).isEmpty())
        val a = run(w, body(days = 70.0)).single() // crossed 72
        assertEquals("supplies_low", a.kind)
        assertEquals(Priority.NORMAL, a.priority)
        assertTrue(a.text, a.text.startsWith("Organic supplies at Callisto A run out in about 70 hours (72 h warning)."))
        assertTrue(run(w, body(days = 69.0)).isEmpty())
        val early = run(w, body(days = 20.0)).single() // crossed 24 (48 skipped): still the normal kind (d37)
        assertEquals("supplies_low", early.kind)
        val soon = run(w, body(days = 11.0)).single() // crossed 12
        assertEquals("supplies_low_soon", soon.kind)
        assertEquals(Priority.URGENT, soon.priority)
    }

    @Test
    fun aRefillStartsTheWarningsAgain() {
        val w = CompanyWatcher()
        run(w, body(days = 100.0))
        run(w, body(days = 50.0))
        run(w, body(days = 500.0))
        assertEquals("supplies_low", run(w, body(days = 70.0)).single().kind)
    }

    @Test
    fun placesWithNoCrewOrNoFigureAreIgnored() {
        val w = CompanyWatcher()
        run(w, body(days = 100.0))
        assertTrue(run(w, body(days = 10.0, crew = 0.0)).isEmpty())
        assertTrue(run(w, body(days = null)).isEmpty())
    }

    @Test
    fun stateSurvivesARestartAndABadBodyIsHarmless() {
        val w = CompanyWatcher()
        run(w, body(days = 100.0))
        val back = CompanyWatcher.restore(w.snapshotJson())
        assertEquals("facility_upgraded", run(back, body(hq = 14)).single().kind)
        assertTrue(run(back, "not json").isEmpty())
        assertTrue(back.update(body(), names, null, t0).isEmpty())
        // a damaged saved state starts fresh (silent first look)
        assertTrue(run(CompanyWatcher.restore("garbage"), body(hq = 99)).isEmpty())
    }

    @Test
    fun theKindsAreRegisteredInTheCompanyCategory() {
        for (id in listOf("facility_upgraded", "queue_blocked", "supplies_low", "supplies_low_soon")) {
            assertTrue(id, AlertKinds.all.any { it.id == id && it.category == "Company" })
        }
        assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel("supplies_low_soon"))
    }
}
