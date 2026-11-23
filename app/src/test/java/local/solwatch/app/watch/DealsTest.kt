package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class DealsTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val places = mapOf("arkhangelsk" to "Arkhangelsk", "mars/d" to "Mars, site D")
    private val goods = mapOf("steel" to "Steel")

    /** A clock where game day 100 is [now] and a game day is a real hour. */
    private val clock = GameClock(now, 100.0, 24.0)

    private fun deal(id: Int, status: String = "open", turn: String = "a", fromParty: Boolean = true, round: Int = 1, expiresIn: Double? = 24.0) =
        "{\"id\":$id,\"status\":\"$status\",\"us\":\"a\",\"with\":{\"party\":\"faction\",\"id\":\"zvezda\",\"name\":\"Zvezda\"}," +
            "\"terms\":{\"a\":[{\"kind\":\"goods\",\"placeId\":\"arkhangelsk\",\"goodId\":\"steel\",\"qty\":5832.74}],\"b\":[{\"kind\":\"money\",\"amount\":7.29}]}," +
            "\"turn\":\"$turn\",\"round\":$round,\"fromParty\":$fromParty," + (if (expiresIn != null) "\"expiresDay\":${100.0 + expiresIn}" else "\"expiresDay\":null") + "}"

    private fun body(deals: List<String> = emptyList(), listings: List<String> = emptyList()) =
        "{\"deals\":[${deals.joinToString(",")}],\"shipbroker\":[${listings.joinToString(",")}]}"

    private fun listing(sid: Int) = "{\"sid\":$sid,\"name\":\"Fair Wind\",\"unitId\":\"cruiser\",\"price\":11107.88}"

    private fun run(w: DealWatcher, b: String, at: Long = now) = w.update(FactionsParse.parse(b), places, goods, clock, at)

    @Test
    fun a_new_offer_to_us_is_announced_in_plain_words_but_the_first_look_is_silent() {
        val w = DealWatcher()
        assertTrue(run(w, body(listOf(deal(1)))).isEmpty())
        val out = run(w, body(listOf(deal(1), deal(2))))
        assertEquals(1, out.size)
        assertEquals("deal_offer", out[0].kind)
        assertEquals("Contracts", out[0].topic)
        assertTrue(out[0].title, out[0].title.contains("Zvezda"))
        assertTrue(out[0].text, out[0].text.contains("you give 5,833 t Steel at Arkhangelsk, they give $7.3M"))
        assertTrue(out[0].text, out[0].text.contains("left"))
    }

    @Test
    fun our_own_accept_is_never_an_alert() {
        val w = DealWatcher()
        run(w, body(listOf(deal(1))))
        assertTrue(run(w, body(listOf(deal(1, status = "accepted", turn = "b")))).isEmpty())
    }

    @Test
    fun the_other_sides_answer_to_our_proposal_is_news() {
        val w = DealWatcher()
        run(w, body(listOf(deal(5, turn = "b", fromParty = false))))
        val out = run(w, body(listOf(deal(5, status = "accepted", turn = "b", fromParty = false))))
        assertEquals(1, out.size)
        assertEquals("deal_answer", out[0].kind)
        assertTrue(out[0].title, out[0].title.contains("accepted"))
        assertTrue(run(w, body(listOf(deal(5, status = "accepted", turn = "b", fromParty = false)))).isEmpty())
    }

    @Test
    fun a_counter_offer_to_our_proposal_needs_our_move() {
        val w = DealWatcher()
        run(w, body(listOf(deal(6, turn = "b", fromParty = false, round = 1))))
        val out = run(w, body(listOf(deal(6, turn = "a", fromParty = false, round = 2))))
        assertEquals("deal_offer", out.single().kind)
        assertTrue(out.single().title.startsWith("Counter-offer"))
    }

    @Test
    fun an_offer_that_is_about_to_run_out_is_warned_at_six_hours_and_one_hour() {
        val w = DealWatcher()
        run(w, body(listOf(deal(7, expiresIn = 24.0))))                       // first look: silent
        assertTrue(run(w, body(listOf(deal(7, expiresIn = 24.0))), now + 10 * hour).isEmpty()) // 14 h left
        val six = run(w, body(listOf(deal(7, expiresIn = 24.0))), now + 19 * hour)             // 5 h left
        assertEquals("deal_expiring", six.single().kind)
        assertTrue(run(w, body(listOf(deal(7, expiresIn = 24.0))), now + 20 * hour).isEmpty()) // once
        val one = run(w, body(listOf(deal(7, expiresIn = 24.0))), now + 23 * hour + hour / 2)  // 30 min left
        assertEquals("deal_expiring_soon", one.single().kind)
    }

    @Test
    fun an_offer_first_seen_already_close_gets_no_late_warning() {
        val w = DealWatcher()
        run(w, body())
        val out = run(w, body(listOf(deal(8, expiresIn = 5.0))))
        assertEquals(listOf("deal_offer"), out.map { it.kind })
    }

    @Test
    fun ship_broker_listings_are_one_silent_summary() {
        val w = DealWatcher()
        run(w, body(listings = listOf(listing(1))))
        val out = run(w, body(listings = listOf(listing(1), listing(2), listing(3))))
        assertEquals(1, out.size)
        assertEquals("shipbroker_listed", out[0].kind)
        assertEquals(NotifyLevel.SILENT, AlertKinds.defaultLevel("shipbroker_listed"))
        assertEquals(NotifyLevel.LOUD, AlertKinds.defaultLevel("deal_expiring_soon"))
    }

    @Test
    fun next_due_is_the_next_expiry_mark_of_an_open_offer() {
        val w = DealWatcher()
        val s = FactionsParse.parse(body(listOf(deal(9, expiresIn = 24.0))))
        w.update(s, places, goods, clock, now)
        assertEquals(now + 18 * hour, w.nextDueMs(s, clock)) // 24 h minus the 6 h mark
    }

    @Test
    fun state_survives_a_restart() {
        val w = DealWatcher()
        run(w, body(listOf(deal(1))))
        run(w, body(listOf(deal(1), deal(2))))
        val again = DealWatcher.restore(w.snapshotJson())
        assertTrue(run(again, body(listOf(deal(1), deal(2)))).isEmpty())
        assertTrue(DealWatcher.restore("{ not json").let { run(it, body(listOf(deal(3)))).isEmpty() })
    }

    @Test
    fun the_real_saved_factions_reply_parses_and_reads_in_plain_words() {
        val f = File("../../prototype/samples/factions.json")
        assumeTrue("saved samples not on this PC", f.exists())
        val s = FactionsParse.parse(f.readText())
        assertTrue(s.deals.isNotEmpty())
        assertTrue(s.listings.isNotEmpty())
        val w = DealWatcher()
        s.deals.forEach { assertTrue(w.terms(it, emptyMap(), emptyMap()).startsWith("you give ")) }
    }

    @Test
    fun an_offer_says_whether_we_hold_enough() {
        val enough = DealWatcher(); run(enough, body())
        val out = enough.update(FactionsParse.parse(body(listOf(deal(1)))), places, goods, clock, now) { good, place -> if (good == "steel" && place == "arkhangelsk") 92_621.0 else null }
        assertTrue(out[0].text, out[0].text.contains("You hold 92,621 t Steel there, enough."))
        val short = DealWatcher(); run(short, body())
        val out2 = short.update(FactionsParse.parse(body(listOf(deal(2)))), places, goods, clock, now) { _, _ -> 3_000.0 }
        assertTrue(out2[0].text, out2[0].text.contains("You hold only 3,000 t Steel there: 2,833 t short."))
        val unknown = DealWatcher(); run(unknown, body())
        val out3 = unknown.update(FactionsParse.parse(body(listOf(deal(3)))), places, goods, clock, now)
        assertTrue(out3[0].text, !out3[0].text.contains("You hold"))
    }
}
