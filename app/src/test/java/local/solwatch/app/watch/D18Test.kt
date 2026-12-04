package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dev 0.2.3d18: the widget drops its lowest blocks when it is short, instead of cutting off. */
class D18Test {
    private val all = WidgetFit.Want(urgentFresh = false, attentionLines = 2, slot2 = true, breakIn = true, arrivalLines = 2, comingRows = 3)

    @Test
    fun everythingStaysWhenThereIsRoom() {
        assertEquals(all, WidgetFit.fit(1000, all))
    }

    @Test
    fun theLowestBlocksGoFirstAndTheResultAlwaysFitsWhenItCan() {
        var last = Int.MAX_VALUE
        var prev = WidgetFit.fit(1000, all)
        for (avail in 700 downTo 140 step 10) {
            val f = WidgetFit.fit(avail, all)
            val h = WidgetFit.height(f)
            assertTrue("height $h at $avail", h <= avail || (!f.next && f.attentionLines == 0 && !f.slot2)) // only the urgent card and research are left
            assertTrue("never grows as space shrinks", h <= last)
            last = h
            prev = f
        }
        // coming-up rows go before the research slot 2 does
        val mid = WidgetFit.fit(WidgetFit.height(all) - 30, all)
        assertTrue(mid.comingRows < all.comingRows)
        assertTrue(mid.slot2 && mid.next)
        assertFalse(prev.next) // very short: the world event card is gone
    }

    @Test
    fun theUrgentCardIsNeverDroppedAndResearchOnlyWhenNothingElseFits() {
        val f = WidgetFit.fit(100, all)
        assertTrue(f.urgent)
        assertEquals(0, f.comingRows)
        assertTrue(WidgetFit.fit(WidgetFit.CHROME + WidgetFit.URGENT_QUIET + WidgetFit.ROW, all).research) // room for the two basics: research stays
    }

    @Test
    fun aFreshUrgentAlertTakesMoreRoom() {
        assertTrue(WidgetFit.height(all.copy(urgentFresh = true)) > WidgetFit.height(all))
    }

    @Test
    fun aWorkBillWithANullPlaceHasNoNullText() {
        val d = CompanyDates.parse("""{"workBills":[{"kind":"rail","ref":"61","what":"our rail link","where":null,"readyDay":12527.0}]}""")
        assertEquals("", d.workBills.single().where)
        assertEquals("our rail link", d.workBills.single().what)
    }

    @Test
    fun stepsGoFromEverythingToTheLeastKeepingUrgentAndResearchUntilTheLastResort() {
        val steps = WidgetFit.steps(all)
        assertEquals(all, steps.first())
        assertTrue(steps.size > 8)
        assertEquals(steps.size, steps.toSet().size) // every step is different
        assertTrue(steps.all { it.urgent })
        val lastWithResearch = steps.last { it.research }
        assertEquals(0, lastWithResearch.comingRows)
        assertEquals(0, lastWithResearch.attentionLines)
        assertTrue(lastWithResearch.urgentCompact && !lastWithResearch.money) // the title-only card and no money come before research goes
        assertTrue(steps.takeWhile { !it.urgentCompact }.all { it.research && it.money })
        assertTrue(!steps.last().research)
        // the coming-up rows go one at a time before anything else
        assertEquals(all.comingRows - 1, steps[1].comingRows)
        assertTrue(steps[1].slot2 && steps[1].next)
    }
}
