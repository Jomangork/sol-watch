package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Kit planner as its own page (NAV_REDESIGN.md, step 2). */
class D71Test {
    @Test fun kitPlannerIsTheFirstRowOnMore() {
        assertEquals(listOf(Nav.KIT, Nav.EMBLEM, Nav.PLANS, Nav.SETTINGS), NavOrder.more(NavOrder.DEFAULT))
        assertEquals(Nav.MORE, Nav.barKey(Nav.KIT, NavOrder.bar(NavOrder.DEFAULT)))
    }

    @Test fun anOrderSavedBeforeTheKitPlannerKeepsItsPlacesAndGetsItAtTheEnd() {
        assertEquals(listOf(Nav.ALERTS, Nav.MAP, Nav.INTEL, Nav.SETTINGS, Nav.PLANS, Nav.KIT, Nav.EMBLEM), NavOrder.parse("timeline,map,intel,settings,plans"))
    }

    @Test fun itsNumbersReadBackAndAreNotAPlots() {
        val k = KitSettings(mapOf("standard" to 3, "fission" to 1), crew = 12, bufferDays = 5, availableT = 80.0, mechanicalT = 1.5)
        assertEquals(k, KitSettings.decode(k.encode()))
        // Plans saves under "kit:" and the plot's id; an id never starts with an underscore
        assertEquals("kit:_standalone", KitSettings.STANDALONE_KEY)
    }

    @Test fun withoutAPlotMechanicalSuppliesAreLeftOutUntilTyped() {
        val k = KitSettings(mapOf("standard" to 2))
        val r = KitPlanner.compute(k, emptyMap(), null)
        assertNull(r.mechanicalT)
        assertEquals(20.8, r.packT, 1e-9) // the app's own weights: 2 x (8 + 2 + 0.4)
        assertEquals(22.8, KitPlanner.compute(k.copy(mechanicalT = 2.0), emptyMap(), null).packT, 1e-9)
    }
}
