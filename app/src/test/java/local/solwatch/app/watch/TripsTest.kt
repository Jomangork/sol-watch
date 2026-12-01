package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class TripsTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val min = 60_000L
    /** Game day 100 is [now]; a game day is a real hour. */
    private val clock = GameClock(now, 100.0, 24.0)
    private fun day(hoursAhead: Double) = 100.0 + hoursAhead
    private fun trip(key: String = "1", to: String = "Moon orbit", arrive: Double? = day(4.0)) = TripItem(key, "2 Escort", to, "LEO", arrive)
    private fun run(w: TripWatcher, trips: List<TripItem>, at: Long = now) = w.update(trips, clock, at)

    @Test
    fun a_fleet_that_leaves_is_announced_in_plain_time_but_the_first_look_is_silent() {
        val w = TripWatcher(true)
        assertTrue(run(w, listOf(trip("1"))).isEmpty())
        val out = run(w, listOf(trip("1"), trip("2", to = "Mars orbit", arrive = day(10.0))), now + 10 * min)
        assertEquals(listOf("fleet_left"), out.map { it.kind })
        assertTrue(out[0].title, out[0].title.contains("LEO for Mars orbit"))
        assertTrue(out[0].text, out[0].text.contains("2 Escort") && out[0].text.contains("Lands in 9 h 50 min"))
        assertEquals("Craft", out[0].topic)
    }

    @Test
    fun a_new_destination_or_time_is_a_diversion() {
        val w = TripWatcher(true)
        run(w, listOf(trip("1")))
        val out = run(w, listOf(trip("1", to = "Earth orbit", arrive = day(6.0))), now + 5 * min)
        assertEquals(listOf("fleet_rerouted"), out.map { it.kind })
        assertTrue(out[0].text, out[0].text.contains("was heading for Moon orbit"))
    }

    @Test
    fun a_reminder_comes_thirty_minutes_before_and_only_once() {
        val w = TripWatcher(true)
        run(w, listOf(trip("1", arrive = day(4.0))))
        assertTrue(run(w, listOf(trip("1", arrive = day(4.0))), now + 3 * hour).isEmpty()) // 60 min left
        val soon = run(w, listOf(trip("1", arrive = day(4.0))), now + 3 * hour + 40 * min) // 20 min left
        assertEquals(listOf("fleet_soon"), soon.map { it.kind })
        assertTrue(soon[0].text, soon[0].text.contains("20 min to go"))
        assertTrue(run(w, listOf(trip("1", arrive = day(4.0))), now + 3 * hour + 50 * min).isEmpty())
    }

    @Test
    fun a_trip_first_seen_already_close_gets_no_reminder() {
        val w = TripWatcher(true)
        run(w, emptyList())
        val out = run(w, listOf(trip("1", arrive = day(0.3))), now + 5 * min)
        assertEquals(listOf("fleet_left"), out.map { it.kind }) // announced as left, but no reminder (18 min left)
        assertTrue(run(w, listOf(trip("1", arrive = day(0.3))), now + 10 * min).isEmpty())
    }

    @Test
    fun gone_after_its_time_means_landed_and_gone_early_means_no_alert() {
        val w = TripWatcher(true)
        run(w, listOf(trip("1", arrive = day(4.0)), trip("2", arrive = day(8.0))))
        val out = run(w, emptyList(), now + 4 * hour + 2 * min) // 1 is due, 2 is not
        assertEquals(listOf("fleet_landed"), out.map { it.kind })
        assertTrue(out[0].title, out[0].title.contains("Moon orbit"))
        assertTrue(run(w, emptyList(), now + 5 * hour).isEmpty())
    }

    @Test
    fun a_landing_while_the_app_was_off_is_still_announced_once_after_a_restart() {
        val w = TripWatcher(true)
        run(w, listOf(trip("1", arrive = day(4.0))))
        val again = TripWatcher.restore(w.snapshotJson(), true)
        val out = run(again, emptyList(), now + 6 * hour)
        assertEquals(listOf("fleet_landed"), out.map { it.kind })
        assertTrue(run(TripWatcher.restore(again.snapshotJson(), true), emptyList(), now + 7 * hour).isEmpty())
        assertTrue(TripWatcher.restore("{ not json", true).let { run(it, listOf(trip("9"))).isEmpty() }) // damaged state = first look = silent
    }

    @Test
    fun the_next_read_is_aimed_at_the_reminder_then_just_after_landing() {
        val w = TripWatcher(true)
        run(w, listOf(trip("1", arrive = day(4.0))))
        assertEquals(now + 4 * hour - 30 * min, w.nextDueMs(clock, now))
        run(w, listOf(trip("1", arrive = day(4.0))), now + 3 * hour + 40 * min) // reminder sent
        assertEquals(now + 4 * hour + 15_000L, w.nextDueMs(clock, now + 3 * hour + 40 * min))
        assertEquals(null, w.nextDueMs(clock, now + 5 * hour)) // nothing left in the future
    }

    @Test
    fun elevator_cargo_has_booked_reminder_and_arrived() {
        val w = TripWatcher(false)
        val t = TripItem("7", "50 Rocket engines (100 t) up Artsutanov Elevator to LEO station", "", "", day(5.0))
        run(w, emptyList())
        assertEquals(listOf("elevator_booked"), run(w, listOf(t), now + min).map { it.kind })
        assertEquals(listOf("elevator_soon"), run(w, listOf(t), now + 4 * hour + 45 * min).map { it.kind })
        val done = run(w, emptyList(), now + 5 * hour + min)
        assertEquals(listOf("elevator_arrived"), done.map { it.kind })
        assertTrue(done[0].text, done[0].text.contains("Rocket engines"))
    }

    @Test
    fun elevator_text_reads_like_the_old_app() {
        val up = org.json.JSONObject("{\"id\":1,\"direction\":\"up\",\"elevatorId\":\"elevator\",\"goodId\":\"rocket_engine\",\"qty\":50,\"tonnes\":100,\"stationId\":\"leo\"}")
        assertEquals("50 Rocket engine (100 t) up Artsutanov Elevator to LEO station", TripParse.elevatorText(up, mapOf("rocket_engine" to "Rocket engine"), { "LEO station" }))
        val ring = org.json.JSONObject("{\"id\":2,\"elevatorId\":\"elevator\",\"toElevatorId\":\"tsiolkovsky_elevator\",\"tonnes\":20,\"goodId\":\"steel\"}")
        assertEquals("20 t of Steel from Artsutanov Elevator to Tsiolkovsky Elevator by the ring", TripParse.elevatorText(ring, mapOf("steel" to "Steel"), { it }))
        val crew = org.json.JSONObject("{\"id\":3,\"direction\":\"down\",\"elevatorId\":\"elevator\",\"crew\":12,\"stationId\":\"leo\"}")
        assertEquals("12 crew down Artsutanov Elevator from LEO station", TripParse.elevatorText(crew, emptyMap(), { "LEO station" }))
    }

    @Test
    fun only_our_fleets_are_read_and_units_are_named() {
        val body = "{\"fleetMoves\":[" +
            "{\"id\":1,\"companyId\":22,\"fromId\":\"LEO\",\"toId\":\"orbit/moon\",\"units\":{\"escort\":2},\"arriveDay\":105.5}," +
            "{\"id\":2,\"companyId\":5,\"fromId\":\"LEO\",\"toId\":\"orbit/moon\",\"units\":{\"escort\":9},\"arriveDay\":105.5}]}"
        val trips = TripParse.fleetMoves(body, 22L, mapOf("escort" to "Armed escort")) { if (it == "orbit/moon") "Moon orbit" else it }
        assertEquals(1, trips.size)
        assertEquals("2 Armed escort", trips[0].label)
        assertEquals("Moon orbit", trips[0].toName)
        assertTrue(TripParse.fleetMoves(body, null, emptyMap()) { it }.isEmpty())
    }

    @Test
    fun the_real_saved_fleets_reply_reads_our_flight() {
        val f = File("../../prototype/samples/fleets.json")
        assumeTrue("saved samples not on this PC", f.exists())
        val trips = TripParse.fleetMoves(f.readText(), 22L, emptyMap()) { it }
        assertEquals(1, trips.size)
        assertTrue(trips[0].label, trips[0].label.startsWith("2 "))
    }
}
