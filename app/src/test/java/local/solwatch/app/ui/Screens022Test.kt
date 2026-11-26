package local.solwatch.app.ui

import local.solwatch.app.watch.Alert
import local.solwatch.app.watch.GameLogo
import local.solwatch.app.watch.KitSettings
import local.solwatch.app.watch.MemoryStore
import local.solwatch.app.watch.Priority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Screens022Test {
    private fun chat(kind: String, title: String, key: String) =
        Alert(kind, Priority.NORMAL, title, "hi", Double.NaN, 1_000L, key, "/chat", "Chat")

    @Test fun backToTopShowsOnlyAfterAFewRows() {
        assertFalse(showTopButton(0))
        assertFalse(showTopButton(TOP_BUTTON_AFTER_ITEMS - 1))
        assertTrue(showTopButton(TOP_BUTTON_AFTER_ITEMS))
    }

    @Test fun historyChipsPutChatsRightAfterUrgent() {
        assertEquals(listOf("All", "Urgent", "Chat", "Alliance chat"), HISTORY_CHOICES.take(4))
        assertEquals(1, HISTORY_CHOICES.count { it == "Chat" })
        assertTrue(HISTORY_CHOICES.containsAll(HISTORY_TOPICS))
    }

    @Test fun chatChipsSeparateGlobalFromAlliance() {
        val store = MemoryStore()
        store.saveAlert(chat("chat_global", "Global chat: A", "g1"), 1L)
        store.saveAlert(chat("chat_alliance", "Alliance chat: B", "a1"), 2L)
        val global = store.search(historyFilterFor("Chat", ""), 10)
        val alliance = store.search(historyFilterFor("Alliance chat", ""), 10)
        assertEquals(listOf("chat_global"), global.map { it.alert.kind })
        assertEquals(listOf("chat_alliance"), alliance.map { it.alert.kind })
    }

    @Test fun urgentAndTopicChipsKeepWorking() {
        assertTrue(historyFilterFor("Urgent", "").urgentOnly)
        assertEquals("Power", historyFilterFor("Power", "").topic)
        assertNull(historyFilterFor("All", "").topic)
        assertNull(historyFilterFor("All", "").kind)
    }

    @Test fun allianceChatTitleIsRecognised() {
        assertTrue(isAllianceChatTitle("Alliance chat: Orion"))
        assertFalse(isAllianceChatTitle("Global chat: Orion"))
    }

    @Test fun clearAllEmptiesKitsAndNumbersButKeepsTheBuffer() {
        val s = KitSettings(counts = mapOf("standard" to 4, "fission" to 2), crew = 30, bufferDays = 9, availableT = 50.0, loadedT = 5.0, mechanicalT = 3.0, organicT = 2.0)
        val c = s.cleared()
        assertTrue(c.counts.isEmpty())
        assertEquals(0, c.crew)
        assertEquals(9, c.bufferDays)
        assertNull(c.availableT); assertNull(c.loadedT); assertNull(c.mechanicalT); assertNull(c.organicT)
    }

    @Test fun allianceNameComesFromTheAllianceReply() {
        val body = """{"alliance":{"id":6,"name":"Olympus Orbital","logo":"0"}}"""
        assertEquals("Olympus Orbital", GameLogo.allianceNameFrom(body, 6L))
        assertNull(GameLogo.allianceNameFrom(body, 7L))
        assertNull(GameLogo.allianceNameFrom("not json", 6L))
    }
}
