package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Timeline plan Step 1: named routes, and old tab numbers (placed widgets) still land in the right place. */
class D41Test {

    @Test fun legacyNumbers() {
        assertEquals(Route(Tab.HOME), Route.fromLegacy(0, null))
        assertEquals(Route(Tab.TIMELINE, TimelineView.NEXT), Route.fromLegacy(1, null))
        assertEquals(Route(Tab.PLANS), Route.fromLegacy(2, null))
        assertEquals(Route(Tab.TIMELINE, TimelineView.PAST), Route.fromLegacy(3, null))
        assertEquals(Route(Tab.SETTINGS), Route.fromLegacy(4, null))
        assertEquals(Route(Tab.HOME), Route.fromLegacy(5, null))
    }

    @Test fun unknownNumbersOpenHome() {
        assertEquals(Route(Tab.HOME), Route.fromLegacy(9, null))
        assertEquals(Route(Tab.HOME), Route.fromLegacy(-1, null))
        assertEquals(Route(Tab.HOME), Route.fromLegacy(6, "Research"))
    }

    @Test fun calendarTopicPassesThrough() {
        assertEquals(Route(Tab.TIMELINE, TimelineView.NEXT, "Research"), Route.fromLegacy(1, "Research"))
        assertEquals(Route(Tab.TIMELINE, TimelineView.NEXT, "World"), Route.fromLegacy(1, "World"))
    }

    @Test fun textRoundTrip() {
        val all = listOf(
            Route(Tab.HOME), Route(Tab.PLANS), Route(Tab.SETTINGS),
            Route(Tab.TIMELINE, TimelineView.NEXT), Route(Tab.TIMELINE, TimelineView.PAST), Route(Tab.TIMELINE, TimelineView.MONTH),
            Route(Tab.TIMELINE, TimelineView.NEXT, "Research"), Route(Tab.TIMELINE, TimelineView.PAST, "Urgent"),
            Route(Tab.TIMELINE, TimelineView.PAST, "Alliance chat"),
        )
        all.forEach { assertEquals(it, Route.parse(it.asText())) }
        assertEquals("timeline/past", Route(Tab.TIMELINE, TimelineView.PAST).asText())
        assertEquals("timeline/past?topic=Urgent", Route(Tab.TIMELINE, TimelineView.PAST, "Urgent").asText())
    }

    @Test fun parsesThePlannedLinks() {
        assertEquals(Route(Tab.TIMELINE, TimelineView.PAST, "Urgent"), Route.parse("timeline/past?topic=Urgent"))
        assertEquals(Route(Tab.TIMELINE, TimelineView.PAST), Route.parse("timeline/past"))
        assertEquals(Route(Tab.TIMELINE, TimelineView.NEXT), Route.parse("timeline"))
        assertNull(Route.parse(null))
    }

    @Test fun oddTextOpensHome() {
        assertEquals(Route(Tab.HOME), Route.parse(""))
        assertEquals(Route(Tab.HOME), Route.parse("watch"))
        assertEquals(Route(Tab.HOME), Route.parse("nonsense/past"))
        assertEquals(Route(Tab.TIMELINE, TimelineView.PAST), Route.parse("history"))
    }

    @Test fun openingARouteClearsSearch() {
        assertEquals(TimelineOpen(TimelineView.PAST, "Urgent", ""), Route.parse("timeline/past?topic=Urgent")!!.timelineOpen())
        assertEquals(TimelineOpen(TimelineView.PAST, "All", ""), Route.parse("timeline/past")!!.timelineOpen())
        assertNull(Route(Tab.PLANS).timelineOpen())
    }
}
