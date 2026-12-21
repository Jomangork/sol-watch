package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Timeline plan Step 5: the break-ins card joins Home layout without disturbing a saved layout; links for the widget and alerts. */
class D44Test {
    @Test fun oldSaveGetsBreakinsAtTheEnd() {
        // a save from d13-d19: custom order, one card hidden, no "breakins"
        val old = """{"order":["moneystatus","research","standing","next","needs","terraform","projects","coming","recent"],"hidden":["coming"]}"""
        val l = DashLayout.parse(old)
        // d30: "projects" is a card again (the Projects card), so a saved entry keeps its place
        assertEquals(listOf("moneystatus", "research", "standing", "next", "needs", "terraform", "projects", "coming", "recent", "ships", "breakins"), l.order.filter { it != "intel" }) // intel: the dev-only d51 card is not part of what this test is about // d5: the new Ships card is added before the last one
        assertEquals(setOf("coming", "terraform"), l.hidden) // d32 hides Terraforming once
        assertEquals(11, DashLayout.CARDS.count { it.first != "intel" })
        assertEquals(true, l.projectsUnder)
        assertEquals("Factions", DashLayout.name("standing"))
        assertEquals("Break-ins", DashLayout.name("breakins"))
    }

    @Test fun defaultHasBreakinsLast() {
        assertEquals("breakins", DashLayout.default().order.last())
        assertEquals(setOf("terraform"), DashLayout.default().hidden)
    }

    @Test fun widgetAlertCardAndNotificationLinks() {
        assertEquals(TimelineOpen(TimelineView.PAST, "Urgent", ""), Route.parse("timeline/past?topic=Urgent")!!.timelineOpen())
        assertEquals(TimelineOpen(TimelineView.PAST, "All", ""), Route.parse("timeline/past")!!.timelineOpen())
        assertEquals(Route(Tab.HOME), Route.parse("home"))
    }
}
