package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Test

/** The new bottom bar: the list of open screens (Back) and the order of the screens (NAV_REDESIGN.md, step 1). */
class D70Test {
    private val known = listOf(Nav.HOME, Nav.MORE) + NavOrder.DEFAULT
    private val bar = NavOrder.bar(NavOrder.DEFAULT)

    @Test fun backReturnsToWhereYouCameFrom() {
        val map = NavStack.open(NavStack.jump(Nav.INTEL), Nav.MAP)
        assertEquals(listOf(Nav.HOME, Nav.INTEL, Nav.MAP), map)
        assertEquals(Nav.INTEL, NavStack.back(map).last())
        val plans = NavStack.open(NavStack.jump(Nav.MORE), Nav.PLANS)
        assertEquals(Nav.MORE, NavStack.back(plans).last())
        val setup = NavStack.open(NavStack.START, Nav.SETTINGS) // a Home warning
        assertEquals(NavStack.START, NavStack.back(setup))
    }

    @Test fun barTapAndLinksStartFromHome() {
        assertEquals(NavStack.START, NavStack.jump(Nav.HOME))
        assertEquals(listOf(Nav.HOME, Nav.ALERTS), NavStack.jump(Nav.ALERTS))
        assertEquals(NavStack.START, NavStack.back(NavStack.jump(Nav.MAP)))
    }

    @Test fun homeStaysAndTheSameScreenIsNotAddedTwice() {
        assertEquals(NavStack.START, NavStack.back(NavStack.START))
        assertEquals(NavStack.START, NavStack.back(emptyList()))
        assertEquals(listOf(Nav.HOME, Nav.MAP), NavStack.open(NavStack.jump(Nav.MAP), Nav.MAP))
        assertEquals(NavStack.START, NavStack.open(NavStack.jump(Nav.MAP), Nav.HOME))
    }

    @Test fun savedStackReadsBackAndUnknownOpensHome() {
        val s = listOf(Nav.HOME, Nav.MORE, Nav.SETTINGS)
        assertEquals(s, NavStack.parse(NavStack.save(s), known))
        listOf(null, "", "home,watch", "map", "home,intel").forEach {
            assertEquals(NavStack.START, NavStack.parse(it, listOf(Nav.HOME, Nav.ALERTS, Nav.PLANS, Nav.SETTINGS)))
        }
    }

    @Test fun theRightBarButtonIsMarked() {
        assertEquals(listOf(Nav.HOME, Nav.ALERTS, Nav.INTEL, Nav.MAP, Nav.MORE), bar)
        bar.forEach { assertEquals(it, Nav.barKey(it, bar)) }
        assertEquals(Nav.MORE, Nav.barKey(Nav.PLANS, bar))
        assertEquals(Nav.MORE, Nav.barKey(Nav.SETTINGS, bar))
        // a changed order: Settings on the bar, Map on More
        val o = NavOrder.parse("settings,intel,timeline")
        assertEquals(Nav.SETTINGS, Nav.barKey(Nav.SETTINGS, NavOrder.bar(o)))
        assertEquals(Nav.MORE, Nav.barKey(Nav.MAP, NavOrder.bar(o)))
        assertEquals(listOf(Nav.MAP, Nav.KIT, Nav.EMBLEM, Nav.PLANS), NavOrder.more(o))
    }

    @Test fun savedOrderIsCleanedUp() {
        assertEquals(NavOrder.DEFAULT, NavOrder.parse(null))
        assertEquals(NavOrder.DEFAULT, NavOrder.parse("nonsense,,home,more"))
        assertEquals(listOf(Nav.MAP, Nav.PLANS, Nav.ALERTS, Nav.INTEL, Nav.KIT, Nav.EMBLEM, Nav.SETTINGS), NavOrder.parse("map,plans,map,gone"))
        val o = listOf(Nav.SETTINGS, Nav.MAP, Nav.INTEL, Nav.PLANS, Nav.KIT, Nav.EMBLEM, Nav.ALERTS)
        assertEquals(o, NavOrder.parse(NavOrder.save(o)))
    }

    @Test fun routesOpenTheRightScreen() {
        assertEquals(Nav.ALERTS, Nav.screenOf(Route.parse("timeline/past?topic=Urgent")!!))
        assertEquals(Nav.ALERTS, Nav.screenOf(Route.fromLegacy(3)))
        assertEquals(Nav.PLANS, Nav.screenOf(Route.fromLegacy(2)))
        assertEquals(Nav.SETTINGS, Nav.screenOf(Route.fromLegacy(4)))
        assertEquals(Nav.HOME, Nav.screenOf(Route.fromLegacy(5)))
    }
}
