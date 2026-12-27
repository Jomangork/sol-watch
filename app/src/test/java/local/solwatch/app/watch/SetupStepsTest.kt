package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupStepsTest {
    @Test
    fun aFreshInstallStartsWithTheKey() {
        val s = SetupSteps.list(keySaved = false, running = false, canPost = false, unrestricted = false)
        assertTrue(SetupSteps.show(s))
        assertEquals(SetupSteps.Id.KEY, SetupSteps.next(s))
        assertEquals("Getting started: 0 of 4 done", SetupSteps.title(s))
    }

    @Test
    fun afterTheKeyComesStartWatching() {
        val s = SetupSteps.list(keySaved = true, running = false, canPost = false, unrestricted = false)
        assertEquals(SetupSteps.Id.WATCH, SetupSteps.next(s))
        assertEquals("Getting started: 1 of 4 done", SetupSteps.title(s))
    }

    @Test
    fun watchingWithoutAKeyDoesNotCount() {
        val s = SetupSteps.list(keySaved = false, running = true, canPost = true, unrestricted = true)
        assertEquals(listOf(false, false, true, true), s.map { it.done })
    }

    @Test
    fun theListGoesAwayOnlyWhenAllIsDone() {
        assertTrue(SetupSteps.show(SetupSteps.list(true, true, true, false)))
        val all = SetupSteps.list(true, true, true, true)
        assertFalse(SetupSteps.show(all))
        assertNull(SetupSteps.next(all))
    }

    @Test
    fun anEmptyPageSaysTheRealReason() {
        assertTrue(SetupSteps.emptyReason(false, true, "x").startsWith("No game key yet"))
        assertTrue(SetupSteps.emptyReason(true, false, "x").startsWith("Watching is off"))
        assertEquals("x", SetupSteps.emptyReason(true, true, "x"))
    }
}
