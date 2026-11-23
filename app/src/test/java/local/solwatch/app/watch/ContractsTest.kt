package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ContractsTest {
    private val ME = 22L
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun offer(id: String, money: Double = 100.0, rp: Double = 0.0, tier: String? = null, title: String = "Deliver 5 t steel to Natal", kind: String = "deliver", target: Long? = null, standing: Boolean = false) =
        "{\"id\":\"$id\",\"kind\":\"$kind\",\"client\":\"Concord\",\"title\":\"$title\",\"reward\":{\"money\":$money,\"rp\":$rp}," +
            (if (tier != null) "\"tier\":\"$tier\"," else "") + (if (target != null) "\"targetCompanyId\":$target," else "") +
            (if (standing) "\"factionId\":\"concord\",\"standing\":{\"gain\":10,\"rival\":5}," else "") + "\"expiresDay\":null}"

    private fun body(offers: List<String> = emptyList(), won: List<String> = emptyList(), alliance: List<String> = emptyList()) =
        "{\"offers\":[${offers.joinToString(",")}],\"won\":[${won.joinToString(",")}],\"allianceContracts\":[${alliance.joinToString(",")}]}"

    private fun wonRow(id: String, company: Long, title: String, money: Double) =
        "{\"contractId\":\"$id\",\"companyId\":$company,\"title\":\"$title\",\"reward\":{\"money\":$money,\"rp\":0}}"

    private fun job(id: String, money: Double, won: Boolean = false) =
        "{\"id\":\"$id\",\"title\":\"Survey $id\",\"reward\":{\"money\":$money,\"rp\":60}," + (if (won) "\"wonBy\":1" else "\"wonBy\":null") + "}"

    private fun run(w: ContractWatcher, b: String, filter: ContractFilter = ContractFilter(), at: Long = now) =
        w.update(ContractsParse.parse(b), ME, filter, null, at)

    @Test
    fun first_look_is_silent_then_one_digest_for_the_new_offers() {
        val w = ContractWatcher()
        assertTrue(run(w, body(listOf(offer("a")))).isEmpty())
        val out = run(w, body(listOf(offer("a"), offer("b", 300.0), offer("c", 50.0))))
        assertEquals(1, out.size) // never one alert per offer
        assertEquals("contract_digest", out[0].kind)
        assertEquals("Contracts", out[0].topic)
        assertTrue(out[0].title, out[0].title.startsWith("2 new contracts"))
        assertTrue(out[0].text.indexOf("$300.0M") < out[0].text.indexOf("$50.0M")) // best first
        assertTrue(run(w, body(listOf(offer("a"), offer("b", 300.0), offer("c", 50.0)))).isEmpty()) // nothing new
    }

    @Test
    fun the_filters_combine_and_each_ticked_one_must_pass() {
        val offers = listOf(
            offer("lo", 20.0, tier = "mid"), offer("hi", 500.0, tier = "mid"), offer("hirp", 500.0, rp = 50.0, tier = "leader"),
            offer("none", 500.0, rp = 50.0, tier = null),
        )
        fun digestFor(f: ContractFilter): List<String> {
            val w = ContractWatcher(); run(w, body())
            val o = run(w, body(offers), f)
            return if (o.isEmpty()) emptyList() else o[0].key.removePrefix("contract_digest:").split(",")
        }
        assertEquals(listOf("lo", "hi", "hirp", "none").sorted(), digestFor(ContractFilter()).sorted())
        assertEquals(listOf("hi", "hirp", "none"), digestFor(ContractFilter(minRewardM = 100.0)).sorted())
        assertEquals(listOf("hirp", "none"), digestFor(ContractFilter(requireRp = true)).sorted())
        assertEquals(listOf("hirp"), digestFor(ContractFilter(minRewardM = 100.0, requireRp = true, tiers = setOf("leader"))))
        assertEquals(listOf("none"), digestFor(ContractFilter(tiers = setOf(ContractFilter.NO_TIER), requireRp = true)))
        assertEquals(emptyList<String>(), digestFor(ContractFilter(minRewardM = 9999.0)))
    }

    @Test
    fun kinds_won_before_use_the_first_word_of_our_won_titles() {
        val w = ContractWatcher()
        val won = listOf(wonRow("1", ME, "Launch an Orbital Observation Satellite", 50.0), wonRow("2", 5, "Survey Ceres", 10.0))
        run(w, body(won = won))
        val out = run(w, body(listOf(offer("x", title = "Launch a probe"), offer("y", title = "Survey Titan"), offer("z", title = "Deliver steel")), won), ContractFilter(wonKindsOnly = true))
        assertEquals("contract_digest:x", out.single().key) // only "Launch" was won by us; the Survey was somebody else's
    }

    @Test
    fun repair_offers_are_not_in_the_digest_and_have_their_own_kinds() {
        val w = ContractWatcher(); run(w, body())
        val out = run(w, body(listOf(
            offer("r1", 90.0, title = "Repair Foehn-12 (Dynamics Reaction)", kind = "repair", target = 5),
            offer("r2", 120.0, title = "Repair Ravine II-3", kind = "repair", target = ME),
            offer("n", 70.0),
        )))
        assertEquals(setOf("contract_repair_other", "contract_repair_ours", "contract_digest"), out.map { it.kind }.toSet())
        assertEquals("contract_digest:n", out.first { it.kind == "contract_digest" }.key)
    }

    @Test
    fun our_results_are_announced_once_and_only_ours() {
        val w = ContractWatcher()
        run(w, body(won = listOf(wonRow("1", ME, "Old job", 10.0))))
        val out = run(w, body(won = listOf(wonRow("1", ME, "Old job", 10.0), wonRow("2", ME, "Deliver 260 t of space food to Natal", 35.0), wonRow("3", 5, "Someone else's", 99.0))))
        assertEquals(1, out.size)
        assertEquals("contract_result", out[0].kind)
        assertTrue(out[0].text, out[0].text.contains("+$35.0M"))
        assertTrue(run(w, body(won = listOf(wonRow("2", ME, "Deliver 260 t of space food to Natal", 35.0)))).isEmpty())
    }

    @Test
    fun alliance_jobs_come_as_one_digest_at_most_every_twelve_hours() {
        val w = ContractWatcher()
        run(w, body(alliance = listOf(job("a", 100.0))))
        val first = run(w, body(alliance = listOf(job("a", 100.0), job("b", 300.0), job("c", 200.0))), at = now + hour)
        assertEquals(1, first.size)
        assertEquals("alliance_jobs", first[0].kind)
        assertTrue(first[0].title.startsWith("2 new alliance jobs"))
        // two more arrive 2 hours later: held back until 12 hours have passed
        val held = run(w, body(alliance = listOf(job("a", 100.0), job("b", 300.0), job("c", 200.0), job("d", 50.0))), at = now + 3 * hour)
        assertTrue(held.isEmpty())
        val later = run(w, body(alliance = listOf(job("a", 100.0), job("b", 300.0), job("c", 200.0), job("d", 50.0))), at = now + 14 * hour)
        assertEquals(1, later.size)
        assertTrue(later[0].title, later[0].title.startsWith("New alliance job"))
    }

    @Test
    fun the_watcher_survives_a_restart_without_repeating() {
        val w = ContractWatcher()
        run(w, body(listOf(offer("a"))))
        run(w, body(listOf(offer("a"), offer("b"))))
        val again = ContractWatcher.restore(w.snapshotJson())
        assertTrue(run(again, body(listOf(offer("a"), offer("b")))).isEmpty())
        assertEquals(1, run(again, body(listOf(offer("a"), offer("b"), offer("c")))).size)
        assertTrue(ContractWatcher.restore("{ not json").let { run(it, body(listOf(offer("q")))).isEmpty() }) // damaged state = first look = silent
    }

    @Test
    fun standing_is_shown_in_the_digest() {
        val w = ContractWatcher(); run(w, body())
        val out = run(w, body(listOf(offer("s", standing = true))))
        assertTrue(out[0].text, out[0].text.contains("Standing +10 with Concord, rivals -5"))
    }

    @Test
    fun the_filter_is_saved_and_restored() {
        val f = ContractFilter(250.0, true, setOf("mid", ContractFilter.NO_TIER), true)
        assertEquals(f, ContractFilter.fromJson(f.toJson()))
        assertTrue(ContractFilter().isOff)
        assertFalse(f.isOff)
        assertEquals(ContractFilter(), ContractFilter.fromJson(null))
    }

    @Test
    fun the_real_saved_contracts_reply_parses() {
        val f = File("../../prototype/samples/contracts.json")
        assumeTrue("saved samples not on this PC", f.exists())
        val s = ContractsParse.parse(f.readText())
        assertTrue(s.offers.size > 10)
        assertTrue(s.won.isNotEmpty())
        assertNotNull(s.offers.firstOrNull { it.standingGain != null })
        assertTrue(s.alliance.any { it.open })
    }

    @Test
    fun real_reply_digest_in_plain_words() {
        val f = File("../../prototype/samples/contracts.json")
        assumeTrue("saved samples not on this PC", f.exists())
        val real = ContractsParse.parse(f.readText())
        val w = ContractWatcher()
        // first look with all but three offers, then the three arrive
        val known = real.offers.dropLast(3)
        w.update(ContractsState(known, real.won, real.alliance), ME, ContractFilter(), null, now)
        val out = w.update(real, ME, ContractFilter(minRewardM = 0.0), null, now + hour)
        File("build/real_digest.txt").writeText(out.joinToString(" // ") { it.kind + " | " + it.title + " | " + it.text })
        assertTrue(out.size <= 1)
    }
}
