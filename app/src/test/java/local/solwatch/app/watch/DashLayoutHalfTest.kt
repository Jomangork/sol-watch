package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** d9: half-width cards and how they pair up on Home. */
class DashLayoutHalfTest {
    private fun layout(order: List<String>, half: Set<String>, hidden: Set<String> = emptySet()) = DashLayoutState(order, hidden, true, half)

    @Test
    fun nothingIsHalfByDefault() {
        val l = DashLayout.default()
        assertTrue(l.half.isEmpty())
        assertTrue(DashLayout.rows(l).all { it.size == 1 })
    }

    @Test
    fun twoHalfCardsNextToEachOtherShareARow() {
        val l = layout(listOf("next", "recent", "coming", "ships"), setOf("recent", "coming"))
        assertEquals(listOf(listOf("next"), listOf("recent", "coming"), listOf("ships")), DashLayout.rows(l))
    }

    @Test
    fun aLoneHalfCardStaysFullWidth() {
        val l = layout(listOf("next", "recent", "ships", "coming"), setOf("recent", "coming"))
        assertEquals(listOf(listOf("next"), listOf("recent"), listOf("ships"), listOf("coming")), DashLayout.rows(l))
    }

    @Test
    fun aHiddenCardBetweenDoesNotBreakThePairButAShownOneDoes() {
        val l = layout(listOf("recent", "ships", "coming"), setOf("recent", "coming"), hidden = setOf("ships"))
        assertEquals(listOf(listOf("recent", "coming")), DashLayout.rows(l))
        val m = layout(listOf("recent", "ships", "coming"), setOf("recent", "coming"))
        assertEquals(3, DashLayout.rows(m).size)
    }

    @Test
    fun threeHalfCardsMakeOnePairAndOneFullWidth() {
        val l = layout(listOf("needs", "recent", "coming"), setOf("needs", "recent", "coming"))
        assertEquals(listOf(listOf("needs", "recent"), listOf("coming")), DashLayout.rows(l))
    }

    @Test
    fun onlyShortCardsCanBeHalfAndTheChoiceIsSavedAndLoaded() {
        val l = DashLayout.toggleHalf(DashLayout.toggleHalf(DashLayout.default(), "ships"), "recent")
        assertEquals(setOf("recent"), l.half) // ships cannot be half
        val back = DashLayout.parse(DashLayout.json(l))
        assertEquals(setOf("recent"), back.half)
        assertEquals(emptySet<String>(), DashLayout.toggleHalf(l, "recent").half)
    }

    @Test
    fun researchIsAlwaysFullWidthAndAnOldHalfChoiceForItIsDropped() {
        // d24: the half card could not show the flare note (the owner, 15 Dec 2026)
        assertEquals(emptySet<String>(), DashLayout.toggleHalf(DashLayout.default(), "research").half)
        val old = """{"order":["research","coming"],"hidden":[],"projectsUnder":true,"half":["research","coming"],"v":3}"""
        assertEquals(setOf("coming"), DashLayout.parse(old).half)
    }

    @Test
    fun anOldSavedLayoutWithoutHalfLoadsWithNone() {
        val old = """{"order":["next","needs"],"hidden":["terraform"],"projectsUnder":true,"v":2}"""
        assertTrue(DashLayout.parse(old).half.isEmpty())
    }

    @Test
    fun resetKeepsTheHalfChoices() {
        val l = layout(DashLayout.default().order, setOf("coming"))
        assertEquals(setOf("coming"), DashLayout.reset(l).half)
    }

    @Test
    fun theUndrawnProjectsCardDoesNotSeparateAPair() {
        val order = listOf("needs", "projects", "coming")
        assertEquals(listOf(listOf("needs", "coming")), DashLayout.rows(DashLayoutState(order, emptySet(), true, setOf("needs", "coming"))))
        assertEquals(3, DashLayout.rows(DashLayoutState(order, emptySet(), false, setOf("needs", "coming"))).size)
    }
}
