package local.solwatch.app.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ChatWatcherTest {
    private fun msg(id: Long, channel: String = "global", company: Long = 5, name: String = "Rival Co", text: String = "hello $id") =
        ChatMessage(id, channel, company, name, text, 1_800_000_000_000L + id)

    @Test
    fun theFirstUpdateOnlyRecordsWhatWasAlreadySaid() {
        val w = ChatWatcher()
        assertTrue(w.update(listOf(msg(1), msg(2), msg(3, "alliance")), 22, true, true, null).isEmpty())
    }

    @Test
    fun newMessagesBecomeAlertsOnceAndNeverTwice() {
        val w = ChatWatcher()
        w.update(listOf(msg(1), msg(2)), 22, true, true, null)
        val a = w.update(listOf(msg(1), msg(2), msg(3, text = "attack at dawn")), 22, true, true, null)
        assertEquals(1, a.size)
        assertEquals("chat_global", a[0].kind)
        assertEquals("Global chat: Rival Co", a[0].title)
        assertEquals("attack at dawn", a[0].text)
        assertEquals("Chat", a[0].topic)
        assertEquals(Priority.NORMAL, a[0].priority)
        assertTrue(w.update(listOf(msg(1), msg(2), msg(3)), 22, true, true, null).isEmpty())
    }

    @Test
    fun yourOwnMessagesNeverAlertYou() {
        val w = ChatWatcher()
        w.update(listOf(msg(1)), 22, true, true, null)
        val a = w.update(listOf(msg(1), msg(2, company = 22, name = "Us"), msg(3)), 22, true, true, null)
        assertEquals(listOf("hello 3"), a.map { it.text })
    }

    @Test
    fun eachChannelHasItsOwnSwitchAndAnOffChannelStillAdvancesSoNothingDumpsLater() {
        val w = ChatWatcher()
        w.update(listOf(msg(1), msg(1, "alliance")), 22, true, true, null)
        val a = w.update(listOf(msg(2), msg(2, "alliance", text = "ally news")), 22, global = true, alliance = false, clock = null)
        assertEquals(listOf("chat_global"), a.map { it.kind })
        // alliance is switched on again: the message that arrived while it was off is NOT announced late
        val b = w.update(listOf(msg(2, "alliance"), msg(3, "alliance", text = "new ally news")), 22, true, true, null)
        assertEquals(listOf("new ally news"), b.map { it.text })
        assertEquals("chat_alliance", b[0].kind)
        assertEquals("Alliance chat: Rival Co", b[0].title)
    }

    @Test
    fun aBurstIsCappedWithOneLineSayingHowManyMore() {
        val w = ChatWatcher(maxPerChannel = 3)
        w.update(listOf(msg(1)), 22, true, true, null)
        val a = w.update((2L..9L).map { msg(it) }, 22, true, true, null)
        assertEquals(4, a.size) // 1 summary + the newest 3
        assertTrue(a[0].title, a[0].title.contains("5 earlier messages"))
        assertEquals(listOf("hello 7", "hello 8", "hello 9"), a.drop(1).map { it.text })
    }

    @Test
    fun longTextIsTrimmedAndAChannelSeenForTheFirstTimeLaterIsOnlyABaseline() {
        val w = ChatWatcher()
        w.update(listOf(msg(1)), 22, true, true, null) // alliance channel absent so far
        val a = w.update(listOf(msg(2, text = "x".repeat(1000)), msg(50, "alliance")), 22, true, true, null)
        assertEquals(1, a.size)
        assertEquals(280, a[0].text.length)
    }

    @Test
    fun theRememberedIdsSurviveARestartAndADamagedStateStartsQuiet() {
        val w = ChatWatcher()
        w.update(listOf(msg(1), msg(1, "alliance")), 22, true, true, null)
        w.update(listOf(msg(1), msg(2)), 22, true, true, null)
        val back = ChatWatcher.restore(w.snapshotJson())
        assertTrue("id 2 was already announced", back.update(listOf(msg(2)), 22, true, true, null).isEmpty())
        assertEquals(1, back.update(listOf(msg(3)), 22, true, true, null).size)
        val fresh = ChatWatcher.restore("{ broken")
        assertTrue("treated as first sight: silent", fresh.update(listOf(msg(9)), 22, true, true, null).isEmpty())
    }

    @Test
    fun parseReadsBothChannelsAndSurvivesOddItems() {
        val list = ChatParse.parse("""{"global":[{"id":1,"channel":"global","companyId":7,"companyName":"A","text":"hi","sentAt":5},{"text":"no id"},null],"alliance":[{"id":2,"companyId":8}]}""")
        assertEquals(listOf(1L, 2L), list.map { it.id })
        assertEquals("Someone", list[1].companyName)
        assertTrue(ChatParse.parse("""{"alliance":[]}""").isEmpty())
    }

    @Test
    fun theRealSavedChatParsesAndSeedsQuietly() {
        val f = File("../../prototype/samples/chat.json")
        assumeTrue("saved sample not on this PC", f.exists())
        val msgs = ChatParse.parse(f.readText())
        assertTrue(msgs.size > 100)
        assertTrue(msgs.any { it.channel == "alliance" })
        assertTrue(ChatWatcher().update(msgs, 22, true, true, null).isEmpty())
    }
}
