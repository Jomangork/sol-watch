package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** d29: open faction Ambitions kept from `/factions` and shown under their faction on Home. */
class D48Test {
    private val clock = GameClock(epochRealMs = 1_800_000_000_000L, epochGameDay = 12_590.0, timeScale = 24.0)

    // shapes copied from the 7 Dec /factions sample (the API host)
    private val body = """{"standing":{"zvezda":13.0},"projects":[],"terraform":[],"ambitions":[
        {"id":1,"factionId":"wsa","bodyId":"europa","name":"Europa Ice Works","endsDay":12922,"status":"done",
         "stages":[{"stage":"survey","done":false},{"stage":"claim","done":true}]},
        {"id":2,"factionId":"zvezda","bodyId":"phobos","name":"Phobos Station","endsDay":12614,"status":"open",
         "stages":[{"stage":"survey","done":true,"by":"X"},{"stage":"claim","done":true},{"stage":"kit","done":false},{"stage":"settlers","done":false},{"stage":"hold","done":false}]},
        {"id":3,"factionId":"belt_compact","bodyId":"apophis","name":"Apophis Rock","status":"open",
         "stages":[{"stage":"survey","done":false},{"stage":"claim","done":true}]}]}"""

    @Test fun keepsOpenAmbitionsOnly() {
        val v = Dash.parse(Dash.json(body, 0L, 22L, clock))!!
        assertEquals(listOf("Phobos Station", "Apophis Rock"), v.ambitions.map { it.name })
        val phobos = v.ambitions[0]
        assertEquals("zvezda", phobos.faction)
        assertEquals(2, phobos.done)
        assertEquals("kit", phobos.next)
        assertEquals(clock.realMsFor(12614.0), phobos.endsMs) // 24 game days = 1 real day
        assertEquals("survey", v.ambitions[1].next)           // first stage not done, even if a later one is
        assertNull(v.ambitions[1].endsMs)
    }

    @Test fun oldSavedStateHasNoAmbitions() {
        assertEquals(emptyList<AmbitionView>(), Dash.parse("""{"standing":{},"projects":[],"terraform":[]}""")!!.ambitions)
    }
}
