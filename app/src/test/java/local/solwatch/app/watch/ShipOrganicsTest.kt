package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShipOrganicsTest {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val t0 = 1_800_000_000_000L
    private fun hrs(h: Int) = t0 + h * 3_600_000L
    private val pn = { id: String -> id }

    private fun ship(name: String, crew: Int, hoursLeft: Double, navy: Boolean = true, place: String = "orbit/callisto") =
        ShipPantry(name, place, crew, crew * ShipOrganicsWatcher.BURN_PER_CREW_DAY * hoursLeft, navy)

    @Test
    fun parsesOwnAndNavyShipsWithFood() {
        val body = """{"fleets":[{"placeId":"LEO","condition":{"corvette":{"ships":[{"name":"Kettlehat-4","crew":30,"food":17.34},{"name":"NoFood","crew":3}]}}}],
            "navy":{"fleets":[{"placeId":"EML1","condition":{"fast_auxiliary":{"ships":[{"name":"Dabchick-1","crew":36,"food":0}]}}}]}}"""
        val l = ShipOrganicsParse.parse(body)
        assertEquals(2, l.size)
        assertEquals(false, l[0].navy); assertEquals(true, l[1].navy)
        assertEquals(36, l[1].crew)
    }

    @Test
    fun fullPantryIsAboutFiveHundredSeventyDaysAndSaysNothing() {
        val w = ShipOrganicsWatcher()
        assertTrue(w.update(listOf(ShipPantry("A", "p", 30, 17.34, false)), pn, clock, t0).isEmpty())
    }

    @Test
    fun steppedWarningsAmberThenRedAndOnceEach() {
        val w = ShipOrganicsWatcher()
        assertTrue(w.update(listOf(ship("Q-1", 40, 100.0)), pn, clock, hrs(0)).isEmpty())
        val a = w.update(listOf(ship("Q-1", 40, 70.0)), pn, clock, hrs(1)).single()
        assertEquals(Priority.NORMAL, a.priority)
        assertTrue(w.update(listOf(ship("Q-1", 40, 69.0)), pn, clock, hrs(2)).isEmpty())
        assertEquals(Priority.NORMAL, w.update(listOf(ship("Q-1", 40, 47.0)), pn, clock, hrs(3)).single().priority)
        assertEquals(Priority.URGENT, w.update(listOf(ship("Q-1", 40, 23.0)), pn, clock, hrs(4)).single().priority)
    }

    @Test
    fun outShipsAreAnnouncedAtTheFirstLookAndGroupedPerPlace() {
        val w = ShipOrganicsWatcher()
        val a = w.update(listOf(ship("Q-2", 43, 0.0), ship("Q-4", 41, 0.0), ship("Q-3", 0, 0.0)), pn, clock, t0).single()
        assertEquals(Priority.URGENT, a.priority)
        assertTrue(a.title.contains("out"))
        assertTrue(a.text.contains("Q-2") && a.text.contains("Q-4") && !a.text.contains("Q-3"))
        assertTrue(w.update(listOf(ship("Q-2", 43, 0.0), ship("Q-4", 41, 0.0)), pn, clock, hrs(1)).isEmpty())
    }

    @Test
    fun refillStartsWarningsAgainAndStateSurvivesRestart() {
        val w = ShipOrganicsWatcher()
        w.update(listOf(ship("Q-1", 40, 20.0)), pn, clock, t0)
        val w2 = ShipOrganicsWatcher.restore(w.snapshotJson())
        assertTrue(w2.update(listOf(ship("Q-1", 40, 19.0)), pn, clock, hrs(1)).isEmpty())
        w2.update(listOf(ship("Q-1", 40, 500.0)), pn, clock, hrs(2))
        assertEquals(1, w2.update(listOf(ship("Q-1", 40, 20.0)), pn, clock, hrs(3)).size)
    }

    @Test
    fun cardLinesRedUnder24hAmberAboveAndSkipEmptyShips() {
        val w = ShipOrganicsWatcher()
        val l = w.attentionLines(listOf(ship("Red", 10, 5.0), ship("Amb", 10, 60.0, place = "EML1"), ship("Fine", 10, 200.0, place = "x"), ship("Crewless", 0, 0.0, place = "y")), pn, clock)
        assertEquals(2, l.size)
        assertEquals(false, l.single { it.text.contains("Red") }.amber)
        assertEquals(true, l.single { it.text.contains("Amb") }.amber)
    }
}
