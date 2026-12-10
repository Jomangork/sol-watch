package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Timeline plan Step 2: Home's always-on warning strip, and the attention lines it reads for "Needs you now". */
class D42Test {
    private fun kinds(l: List<HomeWarnings.Line>) = l.map { it.kind }

    @Test fun allFineShowsNothing() {
        assertTrue(HomeWarnings.lines(keySaved = true, running = true, offlineLine = null, stoppedBecause = null, storeError = null, loopError = null).isEmpty())
        assertTrue(HomeWarnings.lines(true, true, "", "", "", "").isEmpty())
    }

    @Test fun everythingWrongInFixedOrder() {
        val l = HomeWarnings.lines(true, false, "Phone offline since 7:21 PM", "battery saver", "disk full", "boom")
        assertEquals(listOf(HomeWarnings.Kind.STOPPED, HomeWarnings.Kind.OFFLINE, HomeWarnings.Kind.HELD_BACK, HomeWarnings.Kind.NOT_SAVED, HomeWarnings.Kind.PROBLEM), kinds(l))
        assertEquals("Phone offline since 7:21 PM", l[1].text)
        assertEquals("Held back: battery saver", l[2].text)
        assertEquals("Could not save: disk full", l[3].text)
        assertEquals("Problem: boom", l[4].text)
    }

    @Test fun noKeyWinsOverStopped() {
        val l = HomeWarnings.lines(keySaved = false, running = false, offlineLine = null, stoppedBecause = null, storeError = null, loopError = null)
        assertEquals(listOf(HomeWarnings.Kind.NO_KEY), kinds(l))
        assertTrue(l[0].opensSetup)
    }

    @Test fun onlyKeyAndStoppedOpenSetup() {
        val l = HomeWarnings.lines(true, false, "Game not answering since 3:00 PM", null, null, null)
        assertTrue(l[0].opensSetup)
        assertFalse(l[1].opensSetup)
    }

    @Test fun offlineWhileWatching() {
        val l = HomeWarnings.lines(true, true, ConnectionText.line(ConnectionProblem(1000L, phone = true, lastGoodMs = 500L)) { "T$it" }, null, null, null)
        assertEquals(listOf(HomeWarnings.Kind.OFFLINE), kinds(l))
        assertEquals("Phone offline since T1000. Data from T500", l[0].text)
    }

    @Test fun checkedTail() {
        assertEquals("Checked 5:42 PM.", HomeWarnings.checkedTail("5:42 PM", running = true))
        assertTrue(HomeWarnings.checkedTail("5:42 PM", running = false).contains("Watching is stopped"))
    }

    @Test fun attentionParsesToTitleAndText() {
        val saved = AttentionParse.json(1234L, listOf(AttentionLine("crew", "Crew short at Tros", "3 of 10 posts empty"), AttentionLine("fleet", "Fleet incoming", "Arrives 8:00 PM")))
        val (at, lines) = AttentionParse.parse(saved)!!
        assertEquals(1234L, at)
        assertEquals(listOf("Crew short at Tros" to "3 of 10 posts empty", "Fleet incoming" to "Arrives 8:00 PM"), lines.map { it.title to it.text })
    }
}
