package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** d34: income to the hundredth, the status lines under the name, a no-crew stop said once and plainly. */
class D53Test {
    @Test fun incomeToTheHundredth() {
        assertEquals("$1.23B", MoneyText.rate(1_234.0))
        assertEquals("$9.99B", MoneyText.rate(9_990.0))
        assertEquals("$10B", MoneyText.rate(9_996.0))
        assertEquals("$12B", MoneyText.rate(12_300.0))
        assertEquals("$929M", MoneyText.rate(929.0))
        assertEquals("$217B", MoneyText.amount(217_000.0))
    }

    @Test fun statusLines() {
        val net = NetworkSettings()
        val i = StatusLines.Input(
            "0.3.1d34", "abc12", running = true, offline = false, startedAtMs = 1L, metered = false, network = net,
            lastCheckMs = 2L, reads24h = 14_196, bytes24h = 44_386_000L, quiet = QuietHours(enabled = true, startMin = 22 * 60, endMin = 6 * 60), quietNow = false,
        )
        val l = StatusLines.lines(i) { if (it == 1L) "12:15" else "12:15:17" }
        assertEquals("Sol Watch 0.3.1d34 · game version abc12", l[0])
        assertTrue(l[1], l[1].startsWith("Watching since 12:15 · Wi-Fi, "))
        assertEquals("Last check 12:15:17 · 14,196 reads, 42.3 MB in 24 h", l[2])
        assertEquals("Quiet hours 22:00–06:00 (not now)", l[3])
        val stopped = StatusLines.lines(i.copy(running = false, quiet = QuietHours())) { "x" }
        assertEquals(listOf("Sol Watch 0.3.1d34 · game version abc12", "Not watching. Tap here for Setup."), stopped)
    }

    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_000.0, timeScale = 24.0)
    private val start = clock.realMsFor(12_100.0)
    private fun site(id: Long, good: String) = SiteLine(id, "thrace", "refinery", good, 10.0, 0.0, "staffing", "")
    private fun SiteWatcher.read(atMin: Long, sites: List<SiteLine>, crew: Double) =
        update(sites, emptyMap(), emptyMap(), mapOf("thrace" to (crew to 3.0)), emptyMap(), mapOf("thrace" to "Thrace Macula"), clock, start + atMin * 60_000L)

    @Test fun noCrewSaidOnceAndPlainly() {
        val w = SiteWatcher()
        val a = listOf(site(1, "steel"), site(2, "organic_supplies"))
        assertTrue(w.read(0, emptyList(), 0.0).isEmpty()) // first look
        assertTrue(w.read(5, a, 0.0).isEmpty()) // one read is not enough
        val told = w.read(10, a, 0.0).single()
        assertEquals("2 sites stopped at Thrace Macula", told.title)
        assertTrue(told.text, told.text.startsWith("• No crew here (3 needed): "))
        // not again 7 hours or 2 days later while it stays without crew, also after a restart
        assertTrue(w.read(10 + 7 * 60, a, 0.0).isEmpty())
        val r = SiteWatcher.restore(w.snapshotJson())
        assertTrue(r.read(10 + 48 * 60, a, 0.0).isEmpty())
        // crew came, then left again: told again
        assertTrue(r.read(10 + 49 * 60, emptyList(), 3.0).isEmpty())
        assertTrue(r.read(10 + 50 * 60, a, 0.0).isEmpty())
        assertEquals(1, r.read(10 + 51 * 60, a, 0.0).size)
    }
}
