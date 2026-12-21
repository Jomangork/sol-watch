package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentCountTest {
    @Test fun choicesAreFiveAndTen() { assertEquals(listOf(5, 10), RecentCount.CHOICES) }
    @Test fun tenStaysTen() { assertEquals(10, RecentCount.clamp(10)) }
    @Test fun anythingElseIsFive() {
        for (n in listOf(5, 0, -3, 3, 7, 11, 100)) assertEquals(5, RecentCount.clamp(n))
    }
}
