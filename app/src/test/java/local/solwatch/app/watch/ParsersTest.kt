package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ParsersTest {
    @Test
    fun readsTheClockAndConvertsBothWays() {
        val c = Parsers.clock("""{"gameDay":12207.3,"serverNowMs":1,"clock":{"epochRealMs":1000000,"epochGameDay":12000.0,"timeScale":24}}""")
        assertEquals(GameClock(1_000_000, 12_000.0, 24.0), c)
        assertEquals(1_000_000L + 3_600_000L, c.realMsFor(12_001.0)) // 1 game day = 1 real hour
        assertEquals(12_001.0, c.gameDayAt(1_000_000L + 3_600_000L), 1e-9)
        assertEquals(12_123.456, c.gameDayAt(c.realMsFor(12_123.456)), 1e-6)
    }

    @Test
    fun readsTheResearchJobAndKnownTechs() {
        val s = Parsers.research(
            """{"techs":["a","b"],"techKnowers":{"a":3},"research":{"techId":"c","startDay":1.5,"completeDay":9.5,"pace":"normal"},"labPace":"normal","investigations":[]}""",
        )
        assertEquals(setOf("a", "b"), s.known)
        assertEquals(ResearchJob("c", 1.5, 9.5, "normal"), s.job)
    }

    @Test
    fun anIdleLabHasNoJobWhateverWayTheGameSaysSo() {
        assertNull(Parsers.research("""{"techs":["a"],"research":null}""").job)
        assertNull(Parsers.research("""{"techs":["a"]}""").job)
        assertNull(Parsers.research("""{"techs":["a"],"research":{}}""").job)
        assertNull(Parsers.research("""{"techs":["a"],"research":{"techId":""}}""").job)
        assertEquals(emptySet<String>(), Parsers.research("""{"research":null}""").known)
    }

    @Test
    fun readsOnlyTheResearchQueueFromTheCompanyReply() {
        val queue = Parsers.researchQueue(
            """{"queues":[
                {"id":1,"list":"research","action":{"kind":"research","techId":"b"},"createdDay":10.5,"reason":"The lab is researching A","notified":false},
                {"id":2,"list":"site:3627","action":{"kind":"x","siteId":3627},"createdDay":11.0,"reason":"no"},
                {"id":3,"list":"research","action":{"kind":"research","techId":"c"},"createdDay":12.0,"reason":null},
                {"id":4,"list":"research","action":{"kind":"research"},"createdDay":13.0},
                {"id":5,"list":"research"}
            ]}""",
        )
        assertEquals(
            listOf(QueuedTech(1, "b", 10.5, "The lab is researching A"), QueuedTech(3, "c", 12.0, null)),
            queue,
        )
        assertTrue(Parsers.researchQueue("""{"facilities":{}}""").isEmpty())
        assertTrue(Parsers.researchQueue("""{"queues":[]}""").isEmpty())
    }

    @Test
    fun techNamesComeFromTheReferenceTableWithATidyFallback() {
        val names = Parsers.techNames(
            """{"rulesVersion":"x","techs":[{"id":"light_launcher","name":"Light Launch Vehicle","cost":0},{"id":"no_name"},{"name":"no id"}]}""",
        )
        assertEquals("Light Launch Vehicle", names.name("light_launcher"))
        assertEquals("Build methods 7", names.name("build_methods__7"))
        assertEquals("Kinetic kill missiles", names.name("kinetic_kill_missiles"))
        assertEquals("No name", names.name("no_name"))
        assertEquals("Anything", Parsers.techNames("""{"rulesVersion":"x"}""").name("anything"))
    }

    // ---- with the real saved replies, when they are on this PC (they are git-ignored) ----

    private fun sample(name: String): String? =
        File("../../prototype/samples/$name.json").takeIf { it.exists() }?.readText()

    @Test
    fun theRealSavedRepliesParseAndSeedTheWatcherQuietly() {
        val research = sample("research")
        val company = sample("company")
        val techs = sample("reference_techs")
        val clockJson = sample("clock")
        assumeTrue("saved samples not on this PC", research != null && company != null && techs != null && clockJson != null)

        val snapshot = Parsers.research(research!!)
        val queue = Parsers.researchQueue(company!!)
        val names = Parsers.techNames(techs!!)
        val clock = Parsers.clock(clockJson!!)

        assertTrue("known techs found", snapshot.known.size > 50)
        val job = snapshot.job
        assertNotNull("a job was running when the sample was saved", job)
        assertTrue("a readable name, not an id", !names.name(job!!.techId).contains('_'))
        assertTrue("queue parsed", queue.isNotEmpty())
        assertTrue(queue.all { it.techId.isNotEmpty() })

        val watcher = ResearchWatcher()
        val alerts = watcher.update(snapshot, queue, names, clock, clock.realMsFor(job.startDay + 1.0))
        assertTrue("seeding sends nothing", alerts.isEmpty())
        assertNotNull("a warning is scheduled for the running job", watcher.nextDueMs())
    }
}
