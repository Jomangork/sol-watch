package local.solwatch.app.watch

import java.net.URLDecoder
import java.net.URLEncoder

/** The app's places by name (Timeline plan, section 2). The bottom bar is heading for these four tabs. */
enum class Tab { HOME, TIMELINE, PLANS, SETTINGS }

/** The three views of the Timeline tab: Coming up, Earlier, Month. */
enum class TimelineView { NEXT, PAST, MONTH }

/**
 * Where a tap (widget block, notification, Home card) should open the app.
 * Written as a short text for intents: "home", "plans", "settings", "timeline/next", "timeline/past?topic=Urgent".
 */
data class Route(val tab: Tab, val view: TimelineView? = null, val topic: String? = null) {

    fun asText(): String {
        val base = when (tab) {
            Tab.HOME -> "home"
            Tab.PLANS -> "plans"
            Tab.SETTINGS -> "settings"
            Tab.TIMELINE -> "timeline/" + (view ?: TimelineView.NEXT).name.lowercase()
        }
        return if (topic.isNullOrBlank()) base else base + "?topic=" + URLEncoder.encode(topic, "UTF-8")
    }

    /** What the Timeline shows when this route opens it: always a fresh search, so a new alert is never hidden by an old search. Null for other tabs. */
    fun timelineOpen(): TimelineOpen? =
        if (tab != Tab.TIMELINE) null else TimelineOpen(view ?: TimelineView.NEXT, topic ?: "All", search = "")

    companion object {
        /**
         * Old tab numbers, still sent by widgets placed before this change and possibly by saved screen state:
         * 0 Watch, 1 Calendar, 2 Plans, 3 History, 4 Settings, 5 Home. Anything else opens Home.
         */
        fun fromLegacy(n: Int, topic: String? = null): Route = when (n) {
            0 -> Route(Tab.HOME)
            1 -> Route(Tab.TIMELINE, TimelineView.NEXT, topic)
            2 -> Route(Tab.PLANS)
            3 -> Route(Tab.TIMELINE, TimelineView.PAST)
            4 -> Route(Tab.SETTINGS)
            5 -> Route(Tab.HOME)
            else -> Route(Tab.HOME)
        }

        /** Reads the text form. Null text gives null; text that is not understood opens Home ("watch" and "history" from older links included). */
        fun parse(text: String?): Route? {
            if (text == null) return null
            val path = text.substringBefore('?').trim().lowercase()
            val topic = text.substringAfter('?', "").split('&')
                .firstOrNull { it.startsWith("topic=") }?.removePrefix("topic=")
                ?.let { URLDecoder.decode(it, "UTF-8") }?.takeIf { it.isNotBlank() }
            return when (path) {
                "plans" -> Route(Tab.PLANS)
                "settings" -> Route(Tab.SETTINGS)
                "history" -> Route(Tab.TIMELINE, TimelineView.PAST, topic)
                "calendar", "timeline", "timeline/next" -> Route(Tab.TIMELINE, TimelineView.NEXT, topic)
                "timeline/past" -> Route(Tab.TIMELINE, TimelineView.PAST, topic)
                "timeline/month" -> Route(Tab.TIMELINE, TimelineView.MONTH, topic)
                else -> Route(Tab.HOME)
            }
        }
    }
}

/** The Timeline's starting state when a route opens it. */
data class TimelineOpen(val view: TimelineView, val chip: String, val search: String)
