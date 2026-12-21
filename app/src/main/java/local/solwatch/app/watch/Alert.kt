package local.solwatch.app.watch

/** How loudly an alert should arrive. The user can still set each kind to loud, quiet or off. */
enum class Priority { URGENT, NORMAL, LOW }

/**
 * One thing worth telling the user. Structured, never an emoji line.
 *
 * [key] makes it fire once: the same key never produces a second notification, even after a restart.
 * [gameDay] is when it happened in game days (1 game day = 1 real hour); [realMs] is the same moment in Unix ms.
 */
data class Alert(
    val kind: String,
    val priority: Priority,
    val title: String,
    val text: String,
    val gameDay: Double,
    val realMs: Long,
    val key: String,
    val source: String,
    val topic: String,
    /** d37: a 15-minute "this will halt" warning. With the quiet-hours setting "let critical warnings through" on, it keeps its sound at night. */
    val critical: Boolean = false,
    /** d40: who the alert is about, for the badge: "c:<company name>" or "f:<faction id>" (see [Who]); empty when it names no one in particular. */
    val who: String = "",
)
