package local.solwatch.app.watch

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkedHostileTest {
    @Test
    fun weAreMarkedOnlyWhenDiscoveriesListsAnAllianceWeAreHostileTo() {
        assertTrue(CombatParse.markedHostile("""{"hostileTo":[{"allianceId":5}]}"""))
        assertFalse(CombatParse.markedHostile("""{"hostileTo":[]}"""))
        assertFalse(CombatParse.markedHostile("""{}"""))
    }

    @Test
    fun rivalSpiesMarkedHostileToUsDoNotMakeUsMarked() {
        // 2026-11-30: /alliance hostileMarks held Maeldel (a rival caught spying on us); the UEG Navy patrol to our LEO station then alerted
        val ally = CombatParse.alliance("""{"alliance":{"members":[]},"hostileMarks":[{"companyId":5,"name":"Maeldel","allianceId":5}]}""")
        assertTrue(ally.hostileMarked) // the raw field is still there, but the runner no longer uses it
        assertFalse(CombatParse.markedHostile("""{"hostileTo":[]}"""))
    }
}
