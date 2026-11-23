package local.solwatch.app.watch

import org.json.JSONObject

/** One shipped notification tone: the name shown to the user and the file in res/raw (our own, made by tools/make_tones.py). */
data class ToneOption(val label: String, val rawName: String)

/**
 * Two tones for each audible level, picked in Settings. Android fixes a notification's sound per channel, so each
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

    fun options(level: NotifyLevel): List<ToneOption> = when (level) {
        NotifyLevel.LOUD -> loud
        NotifyLevel.GENTLE -> gentle
        else -> emptyList()
    }
}

/** Which tone is picked for Loud and for Gentle (an index into [Tones]; a bad number means the first one). */
data class ToneChoice(val loud: Int = 0, val gentle: Int = 0) {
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

    fun toJson(): String = JSONObject().put("loud", loud).put("gentle", gentle).toString()

    companion object {
        /** A damaged or missing saved value gives the defaults. */
        fun fromJson(json: String?): ToneChoice = runCatching {
            val o = JSONObject(json ?: return ToneChoice())
            ToneChoice(o.optInt("loud", 0), o.optInt("gentle", 0))
        }.getOrDefault(ToneChoice())
    }
}
