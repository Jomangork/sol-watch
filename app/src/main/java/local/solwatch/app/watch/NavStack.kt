package local.solwatch.app.watch

/** The app's screens by name. The names are saved, so never change one. */
object Nav {
    const val HOME = "home"
    const val ALERTS = "timeline"
    const val INTEL = "intel" // dev build only for now
    const val MAP = "map"     // dev build only for now
    const val KIT = "kit"     // dev build only for now
    const val EMBLEM = "emblem" // dev build only for now
    const val PLANS = "plans"
    const val SETTINGS = "settings"
    const val MORE = "more"

    /** The screen a route (widget, notification, Home card) opens. Every Timeline view is the Alerts screen. */
    fun screenOf(r: Route): String = when (r.tab) {
        Tab.HOME -> HOME
        Tab.PLANS -> PLANS
        Tab.SETTINGS -> SETTINGS
        Tab.TIMELINE -> ALERTS
    }

    /** The bar button to mark for [screen]: its own if it has one, otherwise More. */
    fun barKey(screen: String, bar: List<String>): String = if (screen in bar) screen else MORE
}

/**
 * The open screens, first to last, e.g. home > intel > map (NAV_REDESIGN.md). The last one is on screen and Back drops it.
 * The list always starts with Home and is never empty.
 */
object NavStack {
    val START = listOf(Nav.HOME)

    /** A tap on the bar, or a link from a widget or notification: Back from there goes to Home. */
    fun jump(screen: String): List<String> = if (screen == Nav.HOME) START else listOf(Nav.HOME, screen)

    /** Something inside the app opened [screen]: Back returns to where it was opened from. */
    fun open(stack: List<String>, screen: String): List<String> = when {
        screen == Nav.HOME -> START
        stack.lastOrNull() == screen -> stack
        else -> stack + screen
    }

    /** Back. On Home there is nothing to drop (the system then closes the app). */
    fun back(stack: List<String>): List<String> = if (stack.size > 1) stack.dropLast(1) else START

    fun save(stack: List<String>): String = stack.joinToString(",")

    /** Reads a saved list. Anything not understood, such as a screen this build does not have, opens Home. */
    fun parse(text: String?, known: Collection<String>): List<String> {
        val l = text.orEmpty().split(",").filter { it.isNotEmpty() }
        return if (l.firstOrNull() == Nav.HOME && l.all { it in known }) l else START
    }
}
