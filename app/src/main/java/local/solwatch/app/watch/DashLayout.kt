package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/** Which Dashboard cards show, and in what order (Settings, Home layout). Saved as one small JSON state. */
data class DashLayoutState(
    val order: List<String>, val hidden: Set<String>,
    /** d30: true = projects (UEG, community, Ambitions, terraforming) sit under their factions in the Factions card; false = their own Projects card. */
    val projectsUnder: Boolean = true,
    /** d9: cards shown half width. Two half-width cards next to each other (in the shown order) sit side by side; a lone one shows full width. */
    val half: Set<String> = emptySet(),
)

object DashLayout {
    const val STATE = "dash_layout"

    /** Every card, in the default order, with the name shown in Settings. */
    val CARDS = listOf(
        // "projects" is back in d30 as the Projects card, shown only when projects are not under their factions
        "next" to "Global events", "needs" to "Needs you now", "terraform" to "Terraforming", "projects" to "Projects",
        "research" to "Research", "coming" to "Coming up", "ships" to "Ships being built", "standing" to "Factions", "moneystatus" to "Money and score",
        "recent" to "Recent alerts",
    ) + (if (local.solwatch.app.BuildConfig.DEV) listOf("intel" to "Intel") else emptyList()) + // d51: the Intel tab is dev-only, so its Home card is too
        listOf("breakins" to "Break-ins")
    private val IDS = CARDS.map { it.first }

    /** Cards that can be switched to half width (short ones). */
    val HALFABLE = setOf("coming", "recent", "needs") // d24: Research is always full width (the owner, 15 Dec 2026): the half card could not show the flare note

    /** d32: the Terraforming card starts hidden (Terraforming Mars sits under the FMR in Factions; the owner, 7 Dec 2026). */
    fun default() = DashLayoutState(IDS, setOf("terraform"))
    /** Layout version: 2 = the d32 one-time hide of the Terraforming card has been applied. */
    private const val VERSION = 2
    /** "Reset to the default order" keeps the projects switch as it was. */
    fun reset(l: DashLayoutState) = default().copy(projectsUnder = l.projectsUnder, half = l.half)
    fun name(id: String) = CARDS.firstOrNull { it.first == id }?.second ?: id

    /** Keeps the saved order, drops cards that no longer exist and adds new ones at the end, so an update never loses a card. */
    fun normalize(order: List<String>, hidden: Set<String>, projectsUnder: Boolean = true, half: Set<String> = emptySet()): DashLayoutState {
        val kept = order.filter { it in IDS }.distinct()
        return DashLayoutState(kept + IDS.filter { it !in kept }, hidden.filter { it in IDS }.toSet(), projectsUnder, half.filter { it in HALFABLE }.toSet())
    }

    fun parse(json: String?): DashLayoutState {
        val o = runCatching { JSONObject(json ?: return default()) }.getOrNull() ?: return default()
        val order = o.optJSONArray("order")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val hidden = o.optJSONArray("hidden")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet()
        // saved before d32: hide the Terraforming card once; after that it stays as the user sets it
        val upgraded = if (o.optInt("v", 1) < VERSION) hidden + "terraform" else hidden
        val half = o.optJSONArray("half")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet()
        return normalize(order, upgraded, o.optBoolean("projectsUnder", true), half)
    }

    fun json(l: DashLayoutState): String =
        JSONObject().put("order", JSONArray(l.order)).put("hidden", JSONArray(l.hidden.toList())).put("projectsUnder", l.projectsUnder).put("half", JSONArray(l.half.toList())).put("v", VERSION).toString()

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

    fun toggleHalf(l: DashLayoutState, id: String) =
        if (id !in HALFABLE) l else l.copy(half = if (id in l.half) l.half - id else l.half + id)

    /**
     * What Home draws, in order: each entry is one card (full width) or two half-width cards side by side.
     * A half-width card pairs with the next SHOWN card only if that one is half width too; otherwise it stays full width.
     */
    fun rows(l: DashLayoutState): List<List<String>> {
        // the Projects card is not drawn while projects sit under their factions, so it never separates two cards
        val shown = l.order.filter { it !in l.hidden && !(it == "projects" && l.projectsUnder) }
        val out = ArrayList<List<String>>()
        var i = 0
        while (i < shown.size) {
            val id = shown[i]
            val next = shown.getOrNull(i + 1)
            if (id in l.half && next != null && next in l.half) { out += listOf(id, next); i += 2 } else { out += listOf(id); i++ }
        }
        return out
    }

    fun toggle(l: DashLayoutState, id: String) = l.copy(hidden = if (id in l.hidden) l.hidden - id else l.hidden + id)
}
