package local.solwatch.app.ui

import local.solwatch.app.watch.HistoryFilter

/* The old History tab's chip list and filter (the tab went in d20, its screen in d21). Kept because tests check that the
 * topics the watchers write match these chips; the Timeline's own chips are in watch/TimelineTopics.kt and map from these. */

/** The topics an alert can belong to, in the order the chips show them. */
val HISTORY_TOPICS = listOf("Research", "Fleets", "Industry", "Power", "Hazards", "Contracts", "Politics", "My alerts", "Company", "Combat", "Chat", "Craft", "Calendar", "Server")

/** The chips in order: All, Urgent, the two chats, then the other topics. Global chat is "Chat"; alliance chat has its own chip. */
val HISTORY_CHOICES = listOf("All", "Urgent", "Chat", ALLIANCE_CHAT) + HISTORY_TOPICS.filter { it != "Chat" }

/** What a chip filters on: the topic and, for the two chats, the alert kind. Null topic = every topic. */
internal fun historyFilterFor(selected: String, query: String): HistoryFilter = when (selected) {
    "Chat" -> HistoryFilter(topic = "Chat", kind = "chat_global", query = query)
    ALLIANCE_CHAT -> HistoryFilter(topic = "Chat", kind = "chat_alliance", query = query)
    else -> HistoryFilter(topic = HISTORY_TOPICS.firstOrNull { it == selected }, urgentOnly = selected == "Urgent", query = query)
}

internal const val ALLIANCE_CHAT = "Alliance chat"
