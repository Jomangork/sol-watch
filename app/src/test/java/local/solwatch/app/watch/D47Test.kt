package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Test

/** d26/d27: the research queue under the Research card on Home, and the company name as Home's title. */
class D47Test {
    private val companyJson = """{"queues":[
        {"id":1,"list":"habitat:mars/gale","action":{"kind":"habitat","placeId":"mars/gale"},"createdDay":1.0,"reason":"Level 5 is being built"},
        {"id":2,"list":"research","action":{"kind":"research","techId":"longevity__8"},"createdDay":2.0,"reason":"The lab is researching Cryo Storage"},
        {"id":3,"list":"research","action":{"kind":"research","techId":"investigation:180"},"createdDay":3.0,"reason":null}]}"""

    @Test fun queueKeepsGameOrderAndOnlyResearch() {
        val q = Parsers.researchQueue(companyJson)
        assertEquals(listOf("longevity__8", "investigation:180"), q.map { it.techId })
        val names = TechNames(mapOf("longevity__8" to "Longevity 8"))
        assertEquals(listOf("Longevity 8", "Failure investigation"), q.map { names.name(it.techId) })
    }

    @Test fun glanceCarriesQueueAndCompany() {
        val me = MeInfo(22, "Joman-Nomos Conglomerate", 100.0, 1.0, 1.0, 1.0)
        val g = Glance.build(0L, me, null, null, null, null, queue = listOf(QueuedGlance("Longevity 8", 3_600_000L))) { it }
        assertEquals(listOf(QueuedGlance("Longevity 8", 3_600_000L)), g.researchQueue)
        assertEquals("Joman-Nomos Conglomerate", g.company)
        assertEquals(emptyList<String>(), Glance.build(0L, null, null, null, null, null) { it }.researchQueue)
    }

    // ---- d27: queue time estimates ----
    private val names = Parsers.techNames("""{"techs":[
        {"id":"cryo_storage","name":"Cryo Storage","days":30},
        {"id":"entangled_router","name":"Entangled Router","days":45},
        {"id":"longevity__8","name":"Longevity 8","days":3.58},
        {"id":"long_haul_radiation_lining","name":"Long-Haul Radiation Lining","days":30}]}""")
    // the real 6-7 Dec jobs: both run at 86% of their listed time
    private val jobs = listOf(
        ResearchJob("cryo_storage", 12566.20802638889, 12592.005015277779, "normal"),
        ResearchJob("entangled_router", 12572.714143888888, 12611.41414388889, "normal"),
    )

    @Test fun speedUpMeasuredFromRunningJobs() {
        assertEquals(0.86, ResearchQueueEstimate.factor(jobs, names), 0.001)
        assertEquals(1.0, ResearchQueueEstimate.factor(listOf(null, ResearchJob("investigation:1", 1.0, 2.0, "normal")), names), 0.0)
    }

    @Test fun queueTimesInRealTime() {
        val q = listOf(
            QueuedTech(1, "long_haul_radiation_lining", 1.0, null), QueuedTech(2, "longevity__8", 2.0, null),
            QueuedTech(3, "investigation:180", 3.0, null), QueuedTech(4, "unknown_tech", 4.0, null),
        )
        val out = ResearchQueueEstimate.build(q, jobs, names, timeScale = 24.0)
        assertEquals(listOf("Long-Haul Radiation Lining", "Longevity 8", "Failure investigation", "Unknown tech"), out.map { it.name })
        assertEquals("1d 2h", ResearchQueueEstimate.short(out[0].takesMs!!)) // 30 x 0.86 = 25.8 game days = 25.8 real hours
        assertEquals("3h 5m", ResearchQueueEstimate.short(out[1].takesMs!!))
        assertEquals("1h", ResearchQueueEstimate.short(out[2].takesMs!!))
        assertEquals(null, out[3].takesMs)
        assertEquals(null, ResearchQueueEstimate.build(q, jobs, names, timeScale = null)[0].takesMs)
    }

    @Test fun shortWording() {
        assertEquals("45m", ResearchQueueEstimate.short(45 * 60_000L))
        assertEquals("2h", ResearchQueueEstimate.short(2 * 3_600_000L))
        assertEquals("2d", ResearchQueueEstimate.short(48 * 3_600_000L))
    }

    // ---- d27: the Break-ins card hides when nothing is left ----
    @Test fun breakInsDoneOnlyWhenAllHeldAndNoLockout() {
        val done = """{"triesLeft":1,"files":6,"total":6,"lockouts":[],"cameronMissing":[]}"""
        assertEquals(true, local.solwatch.app.ui.breakInsDone(done, 100.0))
        assertEquals(false, local.solwatch.app.ui.breakInsDone(done.replace("\"files\":6", "\"files\":5"), 100.0))
        assertEquals(false, local.solwatch.app.ui.breakInsDone(done.replace("[]}", "[\"Warships\"]}"), 100.0))
        assertEquals(false, local.solwatch.app.ui.breakInsDone(done.replace("\"lockouts\":[]", "\"lockouts\":[{\"stationId\":\"x\",\"untilDay\":101.0}]"), 100.0))
        assertEquals(true, local.solwatch.app.ui.breakInsDone(done.replace("\"lockouts\":[]", "\"lockouts\":[{\"stationId\":\"x\",\"untilDay\":99.0}]"), 100.0))
        assertEquals(false, local.solwatch.app.ui.breakInsDone(done.replace("\"total\":6", "\"total\":null"), 100.0))
        assertEquals(false, local.solwatch.app.ui.breakInsDone(null, 100.0))
    }
}
