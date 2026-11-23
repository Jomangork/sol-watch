package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/** One chat message as `/chat` and `/chat/alliance` give it. [channel] is "global" or "alliance". */
data class ChatMessage(val id: Long, val channel: String, val companyId: Long, val companyName: String, val text: String, val sentAtMs: Long)

object ChatParse {
    /** Every message in both channels of a `/chat` or `/chat/alliance` reply (a missing channel is simply empty). */
    fun parse(body: String): List<ChatMessage> {
        val o = JSONObject(body)
        val out = ArrayList<ChatMessage>()
        for (channel in CHANNELS) {
            val arr: JSONArray = o.optJSONArray(channel) ?: continue
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                if (!m.has("id") || m.isNull("id")) continue
                out += ChatMessage(
                    m.optLong("id"), channel, m.optLong("companyId", -1), m.optString("companyName", "").ifEmpty { "Someone" },
                    m.optString("text", ""), m.optLong("sentAt", 0),
                )
            }
        }
        return out
    }

    val CHANNELS = listOf("global", "alliance")
}

/**
 * Turns new chat messages into alerts. Pure logic. Rules (kept from the old bridge, plus the switches):
 *  - the highest message id seen per channel is remembered (ids only grow), so a restart repeats nothing;
 *  - the first update only records the highest ids: nothing is sent for what was already said;
 *  - a channel whose switch is Off still advances its remembered id, so turning it On later does not dump old chat;
 *  - your own messages are never alerted;
 *  - a burst is capped: the newest few are alerted and one line says how many more there were.
 */
class ChatWatcher(private val maxPerChannel: Int = 5) {
    private val newest = HashMap<String, Long>()
    private var seeded = false

    fun update(
        messages: List<ChatMessage>, myCompanyId: Long?, global: Boolean, alliance: Boolean, clock: GameClock?,
        isMuted: (ChatMessage) -> Boolean = { false },
    ): List<Alert> {
        val out = ArrayList<Alert>()
        for (channel in ChatParse.CHANNELS) {
            val mine = messages.filter { it.channel == channel }.sortedBy { it.id }
            if (mine.isEmpty()) continue
            val before = newest[channel]
            newest[channel] = maxOf(before ?: 0L, mine.last().id)
            if (!seeded || before == null) continue // first sight of the channel: baseline only
            val on = if (channel == "global") global else alliance
            if (!on) continue
            val fresh = mine.filter { it.id > before && it.companyId != myCompanyId && !isMuted(it) }
            if (fresh.isEmpty()) continue
            val shown = fresh.takeLast(maxPerChannel)
            val skipped = fresh.size - shown.size
            val label = if (channel == "global") "Global chat" else "Alliance chat"
            if (skipped > 0) {
                out += alert(channel, "$label: $skipped earlier messages", "Showing the newest ${shown.size}.", fresh[skipped - 1], clock, "more")
            }
            shown.forEach { m -> out += alert(channel, "$label: ${m.companyName}", m.text.trim().take(280), m, clock, "msg") }
        }
        seeded = true
        return out
    }

    private fun alert(channel: String, title: String, text: String, m: ChatMessage, clock: GameClock?, part: String) = Alert(
        "chat_$channel", Priority.NORMAL, title, text, clock?.gameDayAt(m.sentAtMs) ?: Double.NaN, m.sentAtMs,
        "chat:$channel:$part:${m.id}", if (channel == "global") "/chat" else "/chat/alliance", "Chat",
    )

    fun snapshotJson(): String = JSONObject().put("seeded", seeded).also { o -> newest.forEach { (k, v) -> o.put("n_$k", v) } }.toString()

    companion object {
        fun restore(json: String, maxPerChannel: Int = 5): ChatWatcher = ChatWatcher(maxPerChannel).also { w ->
            runCatching {
                val o = JSONObject(json)
                w.seeded = o.optBoolean("seeded")
                for (c in ChatParse.CHANNELS) if (o.has("n_$c")) w.newest[c] = o.getLong("n_$c")
            }
        }
    }
}
