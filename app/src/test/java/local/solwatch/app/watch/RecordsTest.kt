package local.solwatch.app.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class RecordsTest {
    private val me = 1L
    private fun row(c: Long, b: String, day: Double = 100.0, first: Boolean = false) = BadgeRow(c, b, day, first)
    private fun names(id: Long) = "Co$id"
    private fun run(w: BadgeWatcher, rows: List<BadgeRow>) = w.update(rows, me, ::names, 1_000L)

    @Test
    fun badgeNamesAreMadeFromTheId() {
        assertEquals("Frequent Flyer II", RecordsParse.badgeName("frequent_flyer_ii"))
        assertEquals("Eyes In The Sky", RecordsParse.badgeName("eyes_in_the_sky"))
        assertEquals("Liftoff", RecordsParse.badgeName("liftoff"))
    }

    @Test
    fun theFirstLookIsSilentAndANewOwnBadgeIsAnnouncedOnce() {
        val w = BadgeWatcher()
        assertTrue(run(w, listOf(row(1, "liftoff"), row(2, "liftoff"))).isEmpty())
        val out = run(w, listOf(row(1, "liftoff"), row(1, "trader", 101.0), row(2, "liftoff")))
        assertEquals(listOf("badge_earned"), out.map { it.kind })
        assertEquals("Badge earned: Trader", out[0].title)
        assertTrue(out[0].text.contains("merit"))
        assertTrue(run(w, listOf(row(1, "liftoff"), row(1, "trader"))).isEmpty())
    }

    @Test
    fun ourOwnFirstInSolHasABiggerTitle() {
        val w = BadgeWatcher()
        run(w, listOf(row(2, "liftoff")))
        val out = run(w, listOf(row(2, "liftoff"), row(1, "veteran", 102.0, first = true)))
        assertEquals("First in Sol: Veteran", out.single().title)
    }

    @Test
    fun aRivalFirstIsAnnouncedOnceAndNotWhenWeAlreadyHoldTheFirst() {
        val w = BadgeWatcher()
        run(w, listOf(row(2, "liftoff", first = true)))
        val out = run(w, listOf(row(2, "liftoff", first = true), row(3, "zero_day", 105.0, first = true), row(4, "liftoff")))
        assertEquals(listOf("badge_rival_first"), out.map { it.kind })
        assertEquals("Co3 is the first company in Sol to earn Zero Day.", out[0].text)
        assertTrue(run(w, listOf(row(3, "zero_day", first = true))).isEmpty())
    }

    @Test
    fun anEmptyListOrUnknownCompanyIsNotNews() {
        val w = BadgeWatcher()
        assertTrue(w.update(emptyList(), me, ::names, 0).isEmpty())
        assertTrue(w.update(listOf(row(1, "liftoff")), null, ::names, 0).isEmpty())
        assertTrue(run(w, listOf(row(1, "liftoff"))).isEmpty()) // the null look did not count as the first look
    }

    @Test
    fun stateSurvivesARestartAndGarbageStartsFresh() {
        val w = BadgeWatcher()
        run(w, listOf(row(1, "liftoff"), row(2, "veteran", first = true)))
        val back = BadgeWatcher.restore(w.snapshotJson())
        assertTrue(run(back, listOf(row(1, "liftoff"), row(2, "veteran", first = true))).isEmpty())
        assertEquals(1, run(back, listOf(row(1, "trader"))).size)
        assertTrue(run(BadgeWatcher.restore("garbage"), listOf(row(1, "trader"))).isEmpty()) // fresh: silent first look
    }

    private fun news(id: Long, kind: String, text: String, company: Long? = null) = NewsRow(id, company, kind, text, 50.0)

    @Test
    fun newsNamingUsIsAnnouncedAfterTheFirstLookOnly() {
        val w = NewsWatcher()
        assertTrue(w.update(listOf(news(10, "strike", "Saboteurs cut power to an outpost of Acme at X.", 1)), me, "Acme", 0).isEmpty())
        val out = w.update(
            listOf(
                news(10, "strike", "old", 1),
                news(11, "strike", "Saboteurs emptied part of a warehouse of Acme in Y.", me),
                news(12, "strike", "Saboteurs cut power to an outpost of Other at Z.", 9),
                news(13, "crew_lost", "3 of Acme's crew died aboard Ark when its organic supplies ran out.", me),
                news(14, "siege_laid", "Rival laid siege to Acme's outpost.", 9),
                news(15, "project_honor", "Acme delivered the most to Skyhook and earns Pillar of the Skyhook.", me),
            ),
            me, "Acme", 0,
        )
        assertEquals(listOf("news_hit", "news_hit", "news_honor"), out.map { it.kind })
        assertEquals(listOf("Sabotage against us", "Crew lost", "Project honour"), out.map { it.title })
        assertTrue(w.update(listOf(news(15, "project_honor", "again", me)), me, "Acme", 0).isEmpty())
    }

    @Test
    fun aLineWithNoCompanyTagIsMatchedByOurNameAndWithoutANameOnlyByTheTag() {
        val w = NewsWatcher()
        w.update(listOf(news(1, "raid", "x")), me, "Acme", 0)
        val raid = news(2, "raid", "Thieves boarded Acme's station and flew off with the ship.")
        assertEquals(1, w.update(listOf(raid), me, "Acme", 0).size)
        val w2 = NewsWatcher()
        w2.update(listOf(news(1, "raid", "x")), me, null, 0)
        assertTrue(w2.update(listOf(raid), me, null, 0).isEmpty())
    }

    @Test
    fun newsStateSurvivesARestart() {
        val w = NewsWatcher()
        w.update(listOf(news(5, "strike", "x", 1)), me, "Acme", 0)
        val back = NewsWatcher.restore(w.snapshotJson())
        assertEquals(1, back.update(listOf(news(6, "strike", "Acme hit", me)), me, "Acme", 0).size)
        assertTrue(NewsWatcher.restore("{ nope").update(listOf(news(9, "strike", "Acme hit", me)), me, "Acme", 0).isEmpty())
    }

    private val walk = "Crews at Acme’s Uruk Sulcus outpost walked off the job in support of Clear Sky. Its output stops until 2034-02-07."

    @Test
    fun aWalkOffAtOurOutpostIsAnnouncedAndRememberedForTheSiteStoppedAlert() {
        val w = NewsWatcher()
        w.update(listOf(news(1, "raid", "x")), me, "Acme", 1_000)
        val out = w.update(listOf(news(2, "clear_sky", walk, me)), me, "Acme", 2_000)
        assertEquals("Crews walked off the job", out.single().title)
        val note = w.walkOffNote("Mine (Anorthite) stopped at Uruk Sulcus", 3_000)!!
        assertTrue(note, note.contains("2034-02-07") && note.contains("not a supply problem"))
        assertEquals(null, w.walkOffNote("Mine stopped at Elsewhere", 3_000))
        assertEquals(null, w.walkOffNote("Mine stopped at Uruk Sulcus", 2_000 + NewsWatcher.WALK_OFF_KEEP_MS + 1)) // a day later it is no longer the explanation
    }

    @Test
    fun aWalkOffSeenAtTheFirstLookIsRememberedAndSurvivesARestart() {
        val w = NewsWatcher()
        assertTrue(w.update(listOf(news(5, "clear_sky", walk, me)), me, "Acme", 1_000).isEmpty()) // silent first look
        val back = NewsWatcher.restore(w.snapshotJson())
        assertTrue(back.walkOffNote("stopped at Uruk Sulcus", 2_000) != null)
    }

    @Test
    fun otherCompaniesWalkOffsAndSegmentAnnouncementsAreNotAboutUs() {
        val w = NewsWatcher()
        w.update(listOf(news(1, "raid", "x")), me, "Acme", 0)
        val other = "Crews at Other’s Argadnel outpost walked off the job in support of Clear Sky."
        val out = w.update(
            listOf(
                news(2, "clear_sky", other, 9),
                news(3, "segment", "Acme announced a 1% tax and \$5M entry permits in Areostationary orbit.", me),
                news(4, "segment", "Acme’s claim on High Nemesis orbit lapsed because nobody is left there.", me),
            ),
            me, "Acme", 0,
        )
        assertEquals(listOf("Claim lapsed"), out.map { it.title })
        assertEquals(null, w.walkOffNote("stopped at Argadnel", 1))
    }

    @Test
    fun realSavedRepliesParse() {
        val base = File("../../../api-samples")
        fun latest(d: String): String? = File(base, d).listFiles { f -> f.name.endsWith(".json") }?.maxByOrNull { it.name }
            ?.let { JSONObject(it.readText()).get("body").toString() }
        val r = latest("records"); val n = latest("news")
        assumeTrue(r != null && n != null)
        val rows = RecordsParse.badges(r!!)
        assertTrue(rows.size > 500)
        assertTrue(rows.any { it.first })
        assertTrue(NewsParse.rows(n!!).size >= 10)
    }
}
