package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class D8Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 13_000.0, timeScale = 24.0)
    private val t0 = 1_800_000_000_000L
    private fun hrs(h: Double) = t0 + (h * 3_600_000L).toLong()

    // ---- research: the game moves the second project up when the first finishes (25 Dec 2026, Tempo 10)
    @Test
    fun aSecondSlotProjectMovedUpIsNotCalledDone() {
        val names = TechNames()
        val w = Research2Watch(MemoryStore())
        val tempo = ResearchJob("research_tempo__10", 13_000.0, 13_008.0, "")
        w.update(tempo, names, clock, t0, ResearchJob("research_reliability__9", 12_990.0, 12_998.0, ""))
        val a = w.update(null, names, clock, hrs(1.0), tempo)
        assertEquals(1, a.size)
        assertTrue(a.single().title, a.single().title.contains("free"))
        assertTrue(a.single().text, a.single().text.contains("moved up") && !a.single().text.contains("done or stopped"))
        assertTrue(a.single().text, a.single().text.contains("left"))
    }

    @Test
    fun aReallyFinishedSecondSlotStillSaysIdle() {
        val names = TechNames()
        val w = Research2Watch(MemoryStore())
        val tempo = ResearchJob("research_tempo__10", 13_000.0, 13_008.0, "")
        w.update(tempo, names, clock, t0, null)
        val a = w.update(null, names, clock, hrs(8.0), null)
        assertEquals("Second research slot is idle", a.single().title)
    }

    @Test
    fun aProjectAlreadyRunningSaysTimeLeftNotItsFullLength() {
        val w = ResearchWatcher()
        val names = TechNames()
        val rel = ResearchJob("research_reliability__9", 12_990.0, 13_001.0, "")
        w.update(ResearchSnapshot(setOf("a"), rel), emptyList(), names, clock, t0)
        // reliability finishes; tempo (started 1 game hour ago... long ago) is now first, 1.5 h left of 8
        val tempo = ResearchJob("research_tempo__10", 12_996.5, 13_001.5, "")
        val out = w.update(ResearchSnapshot(setOf("a", "research_reliability__9"), tempo), emptyList(), names, clock, hrs(1.0))
        val text = out.joinToString { it.text }
        assertTrue(text, text.contains("Already running"))
        assertTrue(text, !text.contains("Started"))
    }

    // ---- codex finds
    private fun find(id: String, rec: Double? = null, done: Double? = null) = CodexFind(id, "a notice board", "Astraea", "astraea/a", 12_995.0, rec, done)

    @Test
    fun parsesCodexFindsAndTips() {
        val f = CodexParse.finds("""{"codex":{"finds":[{"storyId":"story-18","what":"a board","where":"Astraea","placeId":"astraea/a","foundDay":12995.08,"recoverEndDay":null,"recoveredDay":null},{"storyId":"story-02","recoveredDay":12154.6,"foundDay":11970}]}}""")!!
        assertEquals(2, f.size); assertTrue(!f[0].done && !f[0].recovering); assertTrue(f[1].done)
        assertEquals(null, CodexParse.finds("""{"features":[]}"""))
        val o = ContractsParse.parse("""{"offers":[{"id":"1","kind":"codex_recover","title":"Recover a board","storyId":"story-41","placeId":"beatrix/a","reward":{"money":1,"rp":1},"expiresDay":13203},{"id":"2","kind":"survey","title":"x"}]}""")
        assertEquals(listOf("story-41"), CodexParse.tips(o.offers).map { it.storyId })
    }

    @Test
    fun firstLookIsSilentThenANewOpenFindAlertsOnceAndAWaitingOneIsRemindedOnce() {
        val w = CodexWatcher()
        assertTrue(w.update(listOf(find("s1", done = 1.0), find("s2")), clock, t0).isEmpty())
        val a = w.update(listOf(find("s1", done = 1.0), find("s2"), find("s3")), clock, hrs(0.5))
        assertEquals(1, a.size); assertEquals("codex_find", a.single().kind)
        assertTrue(a.single().text, a.single().text.contains("Waiting"))
        assertTrue(w.update(listOf(find("s1", done = 1.0), find("s2"), find("s3")), clock, hrs(1.0)).isEmpty())
        val r = w.update(listOf(find("s1", done = 1.0), find("s2"), find("s3")), clock, hrs(7.0))
        assertEquals(listOf("codex_waiting"), r.map { it.kind }) // s3 only: s2 was already waiting at the first look
        assertTrue(w.update(listOf(find("s1", done = 1.0), find("s2"), find("s3")), clock, hrs(9.0)).isEmpty())
        assertEquals(1, w.attentionLines(listOf(find("s3"))).size)
        assertEquals(0, w.attentionLines(listOf(find("s3", rec = 13_010.0))).size) // being recovered: no line
    }

    @Test
    fun aFindThatIsAlreadyRecoveringSaysWhenItIsDoneAndStateSurvivesARestart() {
        val w = CodexWatcher()
        w.update(listOf(find("s1", done = 1.0)), clock, t0)
        val a = w.update(listOf(find("s1", done = 1.0), find("s2", rec = 13_003.0)), clock, hrs(1.0))
        assertTrue(a.single().text, a.single().text.contains("done in"))
        val back = CodexWatcher.restore(w.snapshotJson())
        assertTrue(back.update(listOf(find("s1", done = 1.0), find("s2", rec = 13_003.0)), clock, hrs(1.2)).isEmpty())
    }

    @Test
    fun aFactionTipIsQuietFirstLookThenOnceAndNeverForOneOfOurFinds() {
        val w = CodexWatcher()
        w.update(listOf(find("story-18")), clock, t0)
        assertTrue(w.tips(listOf(CodexTip("story-41", "Recover a board at Beatrix", 13_203.0)), clock, t0).isEmpty())
        val t = w.tips(listOf(CodexTip("story-41", "x", null), CodexTip("story-46", "Recover a board in the galley", null), CodexTip("story-18", "ours already", null)), clock, hrs(1.0))
        assertEquals(listOf("codex_tip"), t.map { it.kind }) // story-46 only
        assertTrue(t.single().text.contains("cannot be completed"))
        assertTrue(w.tips(listOf(CodexTip("story-46", "x", null)), clock, hrs(2.0)).isEmpty())
    }

    // ---- ship organics: what the place holds, and a delivery on its way
    @Test
    fun theShipAlertCarriesTheHereNote() {
        val w = ShipOrganicsWatcher()
        val s = ShipPantry("QS-2", "orbit/callisto", 36, 36 * 0.001 * 10, true)
        val a = w.update(listOf(s), { it }, clock, t0, { "This place holds 0 t of organics." })
        assertTrue(a.single().text, a.single().text.contains("This place holds 0 t of organics."))
        assertTrue(w.attentionLines(listOf(s), { it }, clock, { "NOTE" }).single().text.contains("NOTE"))
    }

    // ---- repeat stalls: 1st loud, 2nd quiet "again", the 3rd and later fold into one card line
    @Test
    fun repeatStopsAreFoldedIntoOneCardLineAfterTheSecond() {
        val names = mapOf("natural_gas" to "Natural gas")
        val places = mapOf("carajas" to "Carajas")
        val w = SiteWatcher()
        val start = clock.realMsFor(13_100.0)
        val min = 60_000L
        fun site(out: Double, held: String) = SiteLine(1, "carajas", "refinery", "steel", 100.0, out, held, if (held == "input") "natural_gas" else "")
        val kinds = ArrayList<String>()
        var at = 0L
        fun read(s: SiteLine) { kinds += w.update(listOf(s), emptyMap(), emptyMap(), null, names, places, clock, start + at * min).map { it.kind }; at += 5 }
        read(site(100.0, "")) // first look: seeds
        repeat(4) {
            read(site(0.0, "input")); read(site(0.0, "input")); read(site(0.0, "input"))
            read(site(100.0, "")); at += 6 * 60 + 30 // runs again, and 6.5 hours pass (the 6 hour guard)
            read(site(100.0, ""))
        }
        val stops = kinds.filter { it.startsWith("site_stopped") }
        assertEquals(kinds.toString(), listOf("site_stopped", "site_stopped_again"), stops)
        assertEquals(1, w.repeatLines(start + at * min).size)
        assertTrue(w.repeatLines(start + at * min).single().text.contains(" times in 24 hours"))
    }

    @Test
    fun billionsRollIntoTrillionsAtOneThousandBillion() {
        assertEquals("$2.67T", MoneyText.amount(2_669_000.0))
        assertEquals("$999B", MoneyText.amount(999_000.0))
        assertEquals("$1.00T", MoneyText.amount(999_600.0)) // never "$1000B"
        assertEquals("$12.30T", MoneyText.amount(12_300_000.0))
        assertEquals("$2.67T", MoneyText.rate(2_669_000.0))
    }
}
