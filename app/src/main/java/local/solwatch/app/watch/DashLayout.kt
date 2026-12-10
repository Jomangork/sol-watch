package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/** Which Dashboard cards show, and in what order (Settings, Home layout). Saved as one small JSON state. */
data class DashLayoutState(
    val order: List<String>, val hidden: Set<String>,
    /** d30: true = projects (UEG, community, Ambitions, terraforming) sit under their factions in the Factions card; false = their own Projects card. */
    val projectsUnder: Boolean = true,
)

object DashLayout {
    const val STATE = "dash_layout"

    /** Every card, in the default order, with the name shown in Settings. */
    val CARDS = listOf(
        // "projects" is back in d30 as the Projects card, shown only when projects are not under their factions
        "next" to "Global events", "needs" to "Needs you now", "terraform" to "Terraforming", "projects" to "Projects",
        "research" to "Research", "coming" to "Coming up", "standing" to "Factions", "moneystatus" to "Money and score",
        "recent" to "Last changed", "breakins" to "Break-ins",
    )
    private val IDS = CARDS.map { it.first }

    /** d32: the Terraforming card starts hidden (Terraforming Mars sits under the FMR in Factions; the owner, 7 Dec 2026). */
    fun default() = DashLayoutState(IDS, setOf("terraform"))
    /** Layout version: 2 = the d32 one-time hide of the Terraforming card has been applied. */
    private const val VERSION = 2
    /** "Reset to the default order" keeps the projects switch as it was. */
    fun reset(l: DashLayoutState) = default().copy(projectsUnder = l.projectsUnder)
    fun name(id: String) = CARDS.firstOrNull { it.first == id }?.second ?: id

    /** Keeps the saved order, drops cards that no longer exist and adds new ones at the end, so an update never loses a card. */
    fun normalize(order: List<String>, hidden: Set<String>, projectsUnder: Boolean = true): DashLayoutState {
        val kept = order.filter { it in IDS }.distinct()
        return DashLayoutState(kept + IDS.filter { it !in kept }, hidden.filter { it in IDS }.toSet(), projectsUnder)
    }

    fun parse(json: String?): DashLayoutState {
        val o = runCatching { JSONObject(json ?: return default()) }.getOrNull() ?: return default()
        val order = o.optJSONArray("order")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val hidden = o.optJSONArray("hidden")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet()
        // saved before d32: hide the Terraforming card once; after that it stays as the user sets it
        val upgraded = if (o.optInt("v", 1) < VERSION) hidden + "terraform" else hidden
        return normalize(order, upgraded, o.optBoolean("projectsUnder", true))
    }

    fun json(l: DashLayoutState): String =
        JSONObject().put("order", JSONArray(l.order)).put("hidden", JSONArray(l.hidden.toList())).put("projectsUnder", l.projectsUnder).put("v", VERSION).toString()

    /** Cards the Home layout list shows: the Projects card only matters while projects are not under their factions. */
    fun listed(l: DashLayoutState): List<String> = if (l.projectsUnder) l.order.filter { it != "projects" } else l.order

    /** Moves a card up (-1) or down (+1) one place; at either end it stays. */
    fun move(l: DashLayoutState, id: String, delta: Int): DashLayoutState {
        val i = l.order.indexOf(id)
        val j = i + delta
        if (i < 0 || j < 0 || j >= l.order.size) return l
        val m = l.order.toMutableList()
        m[i] = m[j].also { m[j] = m[i] }
        return l.copy(order = m)
    }

    /** Moves a card past its neighbour in the list Settings shows (the hidden-from-list Projects card is skipped over). */
    fun moveListed(l: DashLayoutState, id: String, delta: Int): DashLayoutState {
        val shown = listed(l)
        val i = shown.indexOf(id)
        val other = shown.getOrNull(i + delta) ?: return l
        if (i < 0) return l
        val m = l.order.toMutableList()
        val a = m.indexOf(id); val b = m.indexOf(other)
        m[a] = other; m[b] = id
        return l.copy(order = m)
    }

    fun toggle(l: DashLayoutState, id: String) = l.copy(hidden = if (id in l.hidden) l.hidden - id else l.hidden + id)
}
