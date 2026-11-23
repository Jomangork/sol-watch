package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewTest {
    private val all = listOf("0.1.0", "0.1.1", "0.2.0", "0.10.0", "1.0.0")

    @Test
    fun versionsBetweenAreNewestFirstAndCompareByNumber() {
        assertEquals(listOf("0.10.0", "0.2.0", "0.1.1"), WhatsNew.between(all, "0.1.0", "0.10.0"))
        assertEquals(listOf("0.2.0"), WhatsNew.between(all, "0.1.1", "0.2.0"))
        assertTrue("nothing new", WhatsNew.between(all, "0.2.0", "0.2.0").isEmpty())
        assertTrue("never versions above the running one", "1.0.0" !in WhatsNew.between(all, "0.1.0", "0.10.0"))
        assertTrue("a downgrade shows nothing", WhatsNew.between(all, "0.2.0", "0.1.0").isEmpty())
    }

    @Test
    fun aFreshInstallShowsNothingAnUpdateShowsTheNewNotesOnce() {
        val fresh = WhatsNew.decide(seen = null, existingInstall = false, current = "0.2.0", available = all)
        assertTrue(fresh.show.isEmpty())
        assertEquals("0.2.0", fresh.newSeen)

        // an install that predates this feature: it has settings but no memory, so it is an update from 0.1.0
        val old = WhatsNew.decide(seen = null, existingInstall = true, current = "0.2.0", available = all)
        assertEquals(listOf("0.2.0", "0.1.1"), old.show)

        val update = WhatsNew.decide(seen = "0.1.1", existingInstall = true, current = "0.2.0", available = all)
        assertEquals(listOf("0.2.0"), update.show)

        // the next start: the memory now says 0.2.0, so nothing shows again
        assertTrue(WhatsNew.decide(seen = update.newSeen, existingInstall = true, current = "0.2.0", available = all).show.isEmpty())
    }

    @Test
    fun aVersionWithoutNotesIsSkippedByTheCallerNotLostInTheMemory() {
        val d = WhatsNew.decide(seen = "0.1.0", existingInstall = true, current = "0.1.1", available = listOf("0.1.0", "0.1.1"))
        assertEquals(listOf("0.1.1"), d.show)
        assertEquals("0.1.1", d.newSeen)
    }

    @Test
    fun notesLinesBecomeBulletsSubBulletsAndBoldRuns() {
        val text = "- **Alerts.** Research and fleets.\n\n  - A sub point with **bold** inside\n* Star bullet"
        val lines = WhatsNew.lines(text)
        assertEquals(3, lines.size)
        assertEquals(0, lines[0].indent)
        assertEquals(listOf("Alerts." to true, " Research and fleets." to false), lines[0].runs)
        assertEquals(1, lines[1].indent)
        assertEquals(listOf("A sub point with " to false, "bold" to true, " inside" to false), lines[1].runs)
        assertEquals(listOf("Star bullet" to false), lines[2].runs)
        assertEquals(emptyList<Pair<String, Boolean>>(), WhatsNew.boldRuns(""))
    }
}
