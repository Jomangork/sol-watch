package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Dev 0.2.3d4: the second research slot and the comms-limit day (game update 2 Dec 2026). The shapes are assumed to match slot 1. */
class ResearchSlot2Test {
    @Test
    fun theSecondSlotIsReadLikeTheFirstAndNullWhenEmpty() {
        val both = Parsers.research("""{"techs":["a"],"research":{"techId":"x","startDay":1.0,"completeDay":5.0,"pace":"normal"},"research2":{"techId":"y","startDay":2.0,"completeDay":9.0,"pace":"slow"}}""")
        assertEquals("x", both.job!!.techId)
        assertEquals("y", both.job2!!.techId)
        assertEquals(9.0, both.job2!!.completeDay, 0.0)
        val one = Parsers.research("""{"techs":[],"research":{"techId":"x","startDay":1.0,"completeDay":5.0},"research2":null}""")
        assertNull(one.job2)
        assertNotNull(one.job)
    }

    @Test
    fun commsLimitDayIsReadFromTheCompanyReply() {
        val d = CompanyDates.parse("""{"commsLimitDay":12700.5}""")
        assertEquals(12700.5, d.commsLimitDay!!, 0.0)
        assertNull(CompanyDates.parse("""{"commsLimitDay":null}""").commsLimitDay)
    }
}
