package local.solwatch.app.watch

/**
 * The order of the screens between Home and More: the first [ON_BAR] are on the bottom bar, the rest are on the More page.
 * Home and More are fixed and not part of the order. The player changes it in Settings, "Tabs and More" (NAV_REDESIGN.md, step 4).
 */
object NavOrder {
    const val STATE = "nav_order"
    const val ON_BAR = 3
    val DEFAULT = listOf(Nav.ALERTS, Nav.INTEL, Nav.MAP, Nav.KIT, Nav.EMBLEM, Nav.PLANS, Nav.SETTINGS)

    /** Reads a saved order: unknown names and repeats are dropped, missing screens go to the end, so an update never loses one. */
    fun parse(text: String?): List<String> {
        val kept = text.orEmpty().split(",").map { it.trim() }.filter { it in DEFAULT }.distinct()
        return kept + DEFAULT.filter { it !in kept }
    }

    fun save(order: List<String>): String = order.joinToString(",")

    /** Moves [screen] one place up (-1) or down (1). Past either end nothing changes. */
    fun move(order: List<String>, screen: String, delta: Int): List<String> {
        val from = order.indexOf(screen)
        val to = from + delta
        if (from < 0 || to !in order.indices) return order
        return order.toMutableList().also { it.add(to, it.removeAt(from)) }
    }

    fun bar(order: List<String>): List<String> = listOf(Nav.HOME) + order.take(ON_BAR) + Nav.MORE
    fun more(order: List<String>): List<String> = order.drop(ON_BAR)
}
