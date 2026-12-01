package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2d12 (audit items 3 and 6): the widget's and the daily status's own queries, and the one-unit write helper. */
class StoreQueriesTest {
    private fun alert(key: String, topic: String, atMs: Long, kind: String = "k", priority: Priority = Priority.NORMAL) =
        Alert(kind, priority, "t$key", "x", 1.0, atMs, key, "/x", topic)

    @Test fun aBusyChatDoesNotPushUrgentAlertsOutOfTheWidgetList() {
        val st = MemoryStore()
        val day = 24 * 3_600_000L
        val now = 10 * day
        st.saveAlert(alert("urgent", "Combat", now - day / 2, priority = Priority.URGENT), now)
        for (i in 1..600) st.saveAlert(alert("chat$i", "Chat", now - 1_000L * (600 - i)), now) // 600 newer chat lines
        val found = st.alertsSinceExceptChat(now - day)
        assertEquals(listOf("urgent"), found.map { it.alert.key })
        assertTrue("the old fixed list of 400 would have missed it", st.recentAlerts(400).none { it.alert.key == "urgent" })
    }

    @Test fun alertsOlderThanTheWindowAndChatAreLeftOut() {
        val st = MemoryStore()
        val day = 24 * 3_600_000L
        val now = 10 * day
        st.saveAlert(alert("old", "Craft", now - 2 * day), now)
        st.saveAlert(alert("new", "Craft", now - 1_000L), now)
        st.saveAlert(alert("chat", "chat", now - 500L), now)
        assertEquals(listOf("new"), st.alertsSinceExceptChat(now - day).map { it.alert.key })
    }

    @Test fun theDailyCountSkipsTheStatusLineItselfAndOldRows() {
        val st = MemoryStore()
        val day = 24 * 3_600_000L
        val now = 10 * day
        st.saveAlert(alert("a", "Craft", now - 1_000L), now)
        st.saveAlert(alert("b", "Chat", now - 2_000L), now)
        st.saveAlert(alert("d", "Server", now - 3_000L, kind = "daily_status"), now)
        st.saveAlert(alert("old", "Craft", now - 2 * day), now)
        assertEquals(2, st.countAlertsSince(now - day, exceptKind = "daily_status"))
        assertEquals(3, st.countAlertsSince(now - day))
    }

    @Test fun theTransactionHelperGivesBackTheBlocksResult() {
        val st = MemoryStore()
        assertEquals(7, st.inTransaction { st.saveState("a", "1"); 7 })
        assertEquals("1", st.loadState("a"))
    }
}
