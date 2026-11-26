package local.solwatch.app.watch

import org.json.JSONObject

/** One shipped notification tone: the name shown to the user and the file in res/raw (our own, made by tools/make_tones.py). */
data class ToneOption(val label: String, val rawName: String)

/**
 * Tones for each audible level and for chat, picked in Settings. Android fixes a notification's sound per channel, so each
 * (level, tone) pair is its own channel; the pick only decides which channel a notification goes to.
 * The first option of each level is the default.
 */
object Tones {
    val loud = listOf(
        ToneOption("Deep confirm", "tone_loud_deep_confirm"),
        ToneOption("Fanfare run", "tone_loud_fanfare_run"),
    )
    val gentle = listOf(
        ToneOption("Console tick", "tone_gentle_console_tick"),
        ToneOption("Two-note", "tone_gentle_two_note"),
    )

    /**
     * Chat tones (global and alliance chat when set to Gentle or Loud). The first is the default and the original chat tone.
     * Deep shimmer, Climb and Soft pair are copies of tools/chat_tone_candidates/scifi_4c2_deep_soft, bleep_3_climb and bleep_5_soft_pair.
     */
    val chat = listOf(
        ToneOption("Double pop", "tone_chat_pop"),
        ToneOption("Deep shimmer", "tone_chat_deep_shimmer"),
        ToneOption("Climb", "tone_chat_climb"),
        ToneOption("Soft pair", "tone_chat_soft_pair"),
    )

    fun options(level: NotifyLevel): List<ToneOption> = when (level) {
        NotifyLevel.LOUD -> loud
        NotifyLevel.GENTLE -> gentle
        else -> emptyList()
    }
}

/** Which tone is picked for Loud, for Gentle and for chat (an index into [Tones]; a bad number means the first one). */
data class ToneChoice(val loud: Int = 0, val gentle: Int = 0, val chat: Int = 0) {
    /** The picked chat tone; a bad number means the first (Double pop). */
    fun chatIndex(): Int = if (chat in Tones.chat.indices) chat else 0

    fun withChat(index: Int): ToneChoice = copy(chat = index)

    fun indexFor(level: NotifyLevel): Int {
        val n = Tones.options(level).size
        val raw = when (level) {
            NotifyLevel.LOUD -> loud
            NotifyLevel.GENTLE -> gentle
            else -> 0
        }
        return if (raw in 0 until n) raw else 0
    }

    fun with(level: NotifyLevel, index: Int): ToneChoice = when (level) {
        NotifyLevel.LOUD -> copy(loud = index)
        NotifyLevel.GENTLE -> copy(gentle = index)
        else -> this
    }

    fun toJson(): String = JSONObject().put("loud", loud).put("gentle", gentle).put("chat", chat).toString()

    companion object {
        /** A damaged or missing saved value gives the defaults. */
        fun fromJson(json: String?): ToneChoice = runCatching {
            val o = JSONObject(json ?: return ToneChoice())
            ToneChoice(o.optInt("loud", 0), o.optInt("gentle", 0), o.optInt("chat", 0))
        }.getOrDefault(ToneChoice())
    }
}
