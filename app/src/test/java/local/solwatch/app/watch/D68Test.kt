package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** d47: the Great Red Spot crew wording, and "standing is maxed until" on contract-board alerts. */
class D68Test {
    @Test fun maxedNotesNameEveryMaxedFactionOnly() {
        // real read 11 Dec 2026
        val used = mapOf("mars_republic" to 5.545177444479562, "zvezda" to 5.2, "ueg" to 3.9233170120469048, "wsa" to 3.9)
        val n = StandingPace.maxedNotes(used, "4:03 AM")
        assertEquals(setOf("mars_republic", "ueg"), n.keys)
        assertEquals("FMR standing is maxed until 4:03 AM", n["mars_republic"])
        assertEquals("UEG standing is maxed until 4:03 AM", n["ueg"])
        assertTrue(StandingPace.maxedNotes(null, "4:03 AM").isEmpty())
    }

    private fun offer(faction: String) = Offer("c1", "mid", "delivery", "Client", "Deliver 5 t steel", 100.0, 0.0, 12_000.0, 12_010.0, faction, 3.0, null, null)

    @Test fun theBoardAlertSaysWhenTheStandingIsMaxed() {
        val w = ContractWatcher()
        val first = ContractsState(emptyList(), emptyList(), emptyList())
        w.update(first, null, ContractFilter(), null, 0L)
        val s = ContractsState(listOf(offer("wsa")), emptyList(), emptyList())
        val a = w.update(s, null, ContractFilter(), null, 1L, mapOf("wsa" to "WSA standing is maxed until 4:03 AM")).single()
        assertTrue(a.text, a.text.contains("Standing +3 with Wsa. WSA standing is maxed until 4:03 AM."))
    }

    @Test fun otherFactionsAndNoNotesAreLeftAlone() {
        val w = ContractWatcher()
        w.update(ContractsState(emptyList(), emptyList(), emptyList()), null, ContractFilter(), null, 0L)
        val a = w.update(ContractsState(listOf(offer("zvezda")), emptyList(), emptyList()), null, ContractFilter(), null, 1L, mapOf("wsa" to "WSA standing is maxed until 4:03 AM")).single()
        assertTrue(a.text, !a.text.contains("maxed"))
    }
}
