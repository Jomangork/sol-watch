package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PoliticsTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    /** Game day 100 is [now]; a game day is a real hour. */
    private val clock = GameClock(now, 100.0, 24.0)

    private fun ballot(phase: String = "voting", closesIn: Double? = 48.0, canVote: Boolean = true, voted: Boolean = false, canNominate: Boolean = true, year: Int = 2033) =
        BallotState(year, phase, 100.0, closesIn?.let { 100.0 + it }, 100.0 + 200, listOf("forward_bases", "asteroid_rights"), canNominate, canVote, voted, false)

    @Test
    fun voting_opening_is_announced_but_the_first_look_is_silent() {
        val w = BallotWatcher()
        assertTrue(w.update(ballot("nominations"), clock, now).isEmpty())
        val out = w.update(ballot("voting"), clock, now + hour)
        assertEquals(listOf("ballot_open"), out.map { it.kind })
        assertEquals("Politics", out[0].topic)
        assertTrue(out[0].text, out[0].text.contains("Forward bases, Asteroid rights") && out[0].text.contains("closes in"))
        assertTrue(w.update(ballot("voting"), clock, now + 2 * hour).isEmpty()) // once
    }

    @Test
    fun nominations_open_only_when_we_can_nominate() {
        val a = BallotWatcher(); a.update(ballot("closed"), clock, now)
        assertEquals("Nominations are open", a.update(ballot("nominations"), clock, now + hour).single().title)
        val b = BallotWatcher(); b.update(ballot("closed"), clock, now)
        assertTrue(b.update(ballot("nominations", canNominate = false), clock, now + hour).isEmpty())
    }

    @Test
    fun a_closing_reminder_at_24_and_4_hours_only_while_we_have_not_voted() {
        val w = BallotWatcher()
        w.update(ballot(closesIn = 48.0), clock, now)                                     // first look: 48 h left
        assertTrue(w.update(ballot(closesIn = 48.0), clock, now + 10 * hour).isEmpty())  // 38 h
        assertEquals(listOf("ballot_closing"), w.update(ballot(closesIn = 48.0), clock, now + 25 * hour).map { it.kind }) // 23 h
        assertTrue(w.update(ballot(closesIn = 48.0), clock, now + 30 * hour).isEmpty())  // 18 h
        assertEquals(listOf("ballot_closing"), w.update(ballot(closesIn = 48.0), clock, now + 45 * hour).map { it.kind }) // 3 h
        val voted = BallotWatcher()
        voted.update(ballot(closesIn = 48.0, voted = true), clock, now)
        assertTrue(voted.update(ballot(closesIn = 48.0, voted = true), clock, now + 25 * hour).isEmpty())
    }

    @Test
    fun a_ballot_first_seen_already_close_gets_no_late_reminder() {
        val w = BallotWatcher()
        assertTrue(w.update(ballot(closesIn = 3.0), clock, now).isEmpty())
        assertTrue(w.update(ballot(closesIn = 3.0), clock, now + hour).isEmpty())
    }

    @Test
    fun the_ballot_watcher_survives_a_restart() {
        val w = BallotWatcher()
        w.update(ballot("nominations"), clock, now)
        val again = BallotWatcher.restore(w.snapshotJson())
        assertEquals(1, again.update(ballot("voting"), clock, now + hour).size)
        assertTrue(BallotWatcher.restore("{ not json").update(ballot("voting"), clock, now).isEmpty())
    }

    private val dayMs = 86_400_000L
    private fun streak(claimedDaysAgo: Long, today: Long = Math.floorDiv(now, dayMs)) = GiftStreak(49, today - claimedDaysAgo)

    @Test
    fun the_daily_gift_is_reminded_once_per_day_and_never_when_claimed() {
        val w = DailyGiftWatcher()
        val noon = Math.floorDiv(now, dayMs) * dayMs + 12 * hour
        assertTrue(w.update(streak(0), noon).isEmpty()) // claimed today
        val a = w.update(streak(1), noon)
        assertEquals(listOf("daily_gift"), a.map { it.kind })
        assertTrue(a[0].text, a[0].text.contains("49 days"))
        assertTrue(w.update(streak(1), noon + hour).isEmpty())                  // not again the same day
        val next = w.update(streak(1, Math.floorDiv(noon, dayMs) + 1), noon + dayMs)
        assertEquals(listOf("daily_gift"), next.map { it.kind })                 // the next day
    }

    @Test
    fun the_last_call_comes_three_hours_before_the_day_ends_and_only_when_unclaimed() {
        val w = DailyGiftWatcher()
        val today = Math.floorDiv(now, dayMs)
        w.update(streak(1), today * dayMs + 2 * hour) // morning reminder
        assertTrue(w.update(streak(1), today * dayMs + 20 * hour).isEmpty())
        val last = w.update(streak(1), today * dayMs + 21 * hour + 10 * 60_000L)
        assertEquals(listOf("daily_gift_last"), last.map { it.kind })
        assertTrue(last[0].text, last[0].text.contains("2 h 50 min") && last[0].text.contains("ends the streak"))
        assertTrue(w.update(streak(1), today * dayMs + 23 * hour).isEmpty())
        val claimed = DailyGiftWatcher()
        assertTrue(claimed.update(streak(0), today * dayMs + 22 * hour).isEmpty())
    }

    @Test
    fun next_due_is_the_last_call_mark_while_it_is_still_ahead() {
        val w = DailyGiftWatcher()
        val today = Math.floorDiv(now, dayMs)
        assertEquals(today * dayMs + 21 * hour, w.nextDueMs(today * dayMs + 2 * hour))
        assertNull(w.nextDueMs(today * dayMs + 22 * hour))
    }

    @Test
    fun the_gift_watcher_survives_a_restart() {
        val w = DailyGiftWatcher()
        val noon = Math.floorDiv(now, dayMs) * dayMs + 12 * hour
        w.update(streak(1), noon)
        assertTrue(DailyGiftWatcher.restore(w.snapshotJson()).update(streak(1), noon + hour).isEmpty())
        assertEquals(1, DailyGiftWatcher.restore("{ not json").update(streak(1), noon).size)
    }

    @Test
    fun the_calendar_gets_the_ballot_dates() {
        val c = GameClock(now, 100.0, 24.0)
        val list = Calendar.build(c, now, null, null, TechNames(), ballot = ballot(closesIn = 48.0))
        assertEquals(setOf("ballot_nominations", "ballot_voting_opens", "ballot_voting_closes"), list.map { it.id }.filter { it.startsWith("ballot_") }.toSet()) // the book drops what is already past
        assertEquals(CalendarSource.FACTIONS, CalendarBook.sourceOf(list.first { it.id == "ballot_voting_closes" }))
    }

    @Test
    fun the_real_saved_replies_parse() {
        val f = File("../../prototype/samples/factions.json")
        val a = File("../../prototype/samples/account.json")
        assumeTrue("saved samples not on this PC", f.exists() && a.exists())
        val b = BallotParse.parse(f.readText())
        assertNotNull(b)
        assertTrue(b!!.isVoting && b.canVote && b.options.isNotEmpty())
        val s = AccountParse.streak(a.readText())
        assertNotNull(s?.claimedDay)
        assertEquals(49, s?.day)
    }
}
