package local.solwatch.app.watch

/**
 * One chip row for the whole Timeline (Timeline plan, Step 4): the Calendar's topics and the History's chips merged.
 * Calendar entries and alerts used different words for the same thing (builds: "Construction" vs "Company";
 * repairs: "Hazards" vs "Calendar"); this is the one place that maps both.
 */
object TimelineTopics {
    const val ALL = "All"
    const val URGENT = "Urgent"
    const val CHAT = "Chat"
    const val ALLIANCE_CHAT = "Alliance chat"
    /** d35: was "Construction"; the chip holds all Company alerts (crew, supplies, agreements), builds included. */
    const val CONSTRUCTION = "Company"
    const val WORLD = "World"

    /** The chips, in order. */
    val chips = listOf(
        ALL, URGENT, "Research", "Fleets", CONSTRUCTION, "Hazards", WORLD, "Industry", "Power", "Contracts",
        "Politics", "Combat", "Craft", CHAT, ALLIANCE_CHAT, "My alerts", "Server",
    )

    /** An alert's stored topic word -> its chip (the stored words stay as they are). */
    fun ofAlertTopic(topic: String): String = when (topic.lowercase()) {
        "company", "construction" -> CONSTRUCTION
        "calendar" -> WORLD
        else -> chips.firstOrNull { it.equals(topic, ignoreCase = true) } ?: ALL
    }

    /** The alert topic word a chip reads in the alert table (the reverse of [ofAlertTopic]); null for chips that are not one topic. */
    private fun alertTopicOf(chip: String): String? = when (chip) {
        ALL, URGENT -> null
        CONSTRUCTION -> "Company"
        WORLD -> "Calendar"
        ALLIANCE_CHAT -> CHAT
        else -> chip
    }

    /** A calendar entry's chip (same as the Calendar's own topic words). */
    fun ofEntry(e: CalendarEntry): String = CalendarTopics.of(e).let { if (it == CalendarTopics.CONSTRUCTION) CONSTRUCTION else it }

    /** Old chip names (Calendar topics, History chips, widget and route topics) -> the merged chip. Unknown -> All. */
    fun fromOld(name: String?): String = when {
        name.isNullOrBlank() -> ALL
        name == URGENT || name == ALL -> name
        name.equals(CHAT, ignoreCase = true) -> CHAT
        name.equals(ALLIANCE_CHAT, ignoreCase = true) -> ALLIANCE_CHAT
        else -> ofAlertTopic(name)
    }

    /** Whether a dated thing shows under a chip in Coming up and Month. */
    fun entryMatches(e: CalendarEntry, chip: String): Boolean = chip == ALL || ofEntry(e) == chip

    /** Whether a forecast (storage full, stock runs out) shows under a chip. */
    fun forecastMatches(f: Forecast, chip: String): Boolean = chip == ALL || ofAlertTopic(f.topic) == chip

    /** Search over dated things: the title and the line under it. */
    fun entrySearch(e: CalendarEntry, query: String): Boolean =
        query.isBlank() || e.title.contains(query.trim(), ignoreCase = true) || e.sub.contains(query.trim(), ignoreCase = true)

    fun forecastSearch(f: Forecast, query: String): Boolean =
        query.isBlank() || f.title.contains(query.trim(), ignoreCase = true) || f.detail.contains(query.trim(), ignoreCase = true)

    /** What a chip asks of the alert table in Earlier (same results as the History tab's chips). */
    fun alertFilter(chip: String, query: String): HistoryFilter = when (chip) {
        CHAT -> HistoryFilter(topic = CHAT, kind = "chat_global", query = query)
        ALLIANCE_CHAT -> HistoryFilter(topic = CHAT, kind = "chat_alliance", query = query)
        else -> HistoryFilter(topic = alertTopicOf(chip), urgentOnly = chip == URGENT, query = query)
    }

    /** Chips that never hold a dated thing: in Coming up and Month they show one line pointing to Earlier. */
    fun alertsOnly(chip: String): Boolean = chip != ALL && chip != CONSTRUCTION && chip !in CalendarTopics.topics && chip != "Industry"
}
