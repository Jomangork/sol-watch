package local.solwatch.app.watch

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToneTest {
    @Test
    fun eachAudibleLevelHasTwoTonesAndTheOthersNone() {
        assertEquals(2, Tones.options(NotifyLevel.LOUD).size)
        assertEquals(2, Tones.options(NotifyLevel.GENTLE).size)
        assertTrue(Tones.options(NotifyLevel.SILENT).isEmpty() && Tones.options(NotifyLevel.NONE).isEmpty())
    }

    @Test
    fun everyToneFileIsShippedInTheApp() {
        // unit tests run from the module folder, so the resource folder is a plain relative path
        for (t in Tones.loud + Tones.gentle + Tones.chat) {
            val f = File("src/main/res/raw/${t.rawName}.wav")
            assertTrue("missing ${f.path}", f.isFile && f.length() > 1_000)
        }
    }

    @Test
    fun channelsAreUniqueAndFollowTheChoice() {
        val ids = listOf(NotifyLevel.LOUD, NotifyLevel.GENTLE).flatMap { l -> Tones.options(l).indices.map { AndroidNotifier.channelId(l, it) } }
        assertEquals(ids.toSet().size, ids.size)
        val pick = ToneChoice(loud = 1, gentle = 0)
        assertEquals(AndroidNotifier.channelId(NotifyLevel.LOUD, 1), AndroidNotifier.channelFor(NotifyLevel.LOUD, pick))
        assertEquals(AndroidNotifier.channelId(NotifyLevel.GENTLE, 0), AndroidNotifier.channelFor(NotifyLevel.GENTLE, pick))
        assertEquals(AndroidNotifier.CHANNEL_SILENT, AndroidNotifier.channelFor(NotifyLevel.SILENT, pick))
        assertEquals("a channel id never repeats an old one", false, ids.any { it.endsWith("_v3") || it.endsWith("_v2") })
    }

    @Test
    fun theChoiceIsSavedAndReadBackAndABadOneFallsBack() {
        val c = ToneChoice().with(NotifyLevel.LOUD, 1).with(NotifyLevel.GENTLE, 1)
        assertEquals(c, ToneChoice.fromJson(c.toJson()))
        assertEquals(ToneChoice(), ToneChoice.fromJson("{ broken"))
        assertEquals(ToneChoice(), ToneChoice.fromJson(null))
        assertEquals("out of range means the first tone", 0, ToneChoice(loud = 9, gentle = -1).indexFor(NotifyLevel.LOUD))
        assertEquals(0, ToneChoice(loud = 9, gentle = -1).indexFor(NotifyLevel.GENTLE))
        assertEquals("choosing for Silent changes nothing", ToneChoice(), ToneChoice().with(NotifyLevel.SILENT, 1))
    }

    @Test
    fun chatHasFourTonesWithTheOriginalFirstAndOwnChannels() {
        assertEquals(listOf("Double pop", "Deep shimmer", "Climb", "Soft pair"), Tones.chat.map { it.label })
        assertEquals("tone_chat_pop", Tones.chat[0].rawName)
        val ids = Tones.chat.indices.map { AndroidNotifier.chatChannelId(it) }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue("never the old v1 channel", ids.none { it == "solwatch_chat_v1" })
        val pick = ToneChoice(chat = 2)
        assertEquals(AndroidNotifier.chatChannelId(2), AndroidNotifier.channelFor(NotifyLevel.GENTLE, pick, chat = true))
        assertEquals(AndroidNotifier.chatChannelId(2), AndroidNotifier.channelFor(NotifyLevel.LOUD, pick, chat = true))
        assertEquals(AndroidNotifier.channelId(NotifyLevel.GENTLE, 0), AndroidNotifier.channelFor(NotifyLevel.GENTLE, pick))
        assertEquals(AndroidNotifier.CHANNEL_SILENT, AndroidNotifier.channelFor(NotifyLevel.SILENT, pick, chat = true))
    }

    @Test
    fun theChatPickIsSavedAndAnOldSavedValueWithoutItMeansTheFirst() {
        val c = ToneChoice().withChat(3)
        assertEquals(c, ToneChoice.fromJson(c.toJson()))
        assertEquals(0, ToneChoice.fromJson("{\"loud\":1,\"gentle\":1}").chatIndex())
        assertEquals(1, ToneChoice.fromJson("{\"loud\":1,\"gentle\":1}").loud)
        assertEquals("out of range means Double pop", 0, ToneChoice(chat = 9).chatIndex())
        assertEquals(0, ToneChoice(chat = -2).chatIndex())
    }
}
