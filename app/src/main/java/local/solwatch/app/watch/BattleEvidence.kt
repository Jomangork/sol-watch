package local.solwatch.app.watch

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Evidence for "why did my fleet fight?". The game's reply to `/fleets` carries our fleets' moves, standing orders (`doctrines`),
 * battle orders (`engagementOrders`), joint intercepts, sieges, duels and plans; `/fleets/map` carries the battles and the fights
 * under way. The app does not read most of those lists, and nobody had seen them filled in. When a battle involves us, or a fleet of
 * ours sets off for a point in open space, the raw items are saved here (a few items per list, each cut short) so the Support report can show
 * them. They hold the player's own fleet names and numbers (never the API key): the report section says so.
 */
object BattleEvidence {
    val FLEET_LISTS = listOf("fleetElements", "fleetMoves", "doctrines", "engagementOrders", "jointIntercepts", "ourSieges", "duels", "fleetPlans")
    val MAP_LISTS = listOf("battles", "engagements", "sieges")
    private const val MAX_ITEMS = 6
    private const val MAX_ITEM_CHARS = 1_200

    /** The alerts that make the app save evidence: our own fights, and our fleets setting off for (or turning toward) a point in open space. */
    fun isTrigger(a: Alert): Boolean = when (a.kind) {
        "our_combat", "battle_ours", "combat_ours", "guard_chase" -> true
        "fleet_left", "fleet_rerouted" -> OPEN_SPACE.containsMatchIn(a.title)
        else -> false
    }

    private val OPEN_SPACE = Regex("(?i)\\b(for|heads for|toward) Pt:")

    /** One saved block: when, why, then each list's raw items (up to a few) from the latest `/fleets` and `/fleets/map` replies. */
    fun build(stamp: String, why: String, fleetsBody: String?, mapBody: String?): String {
        val sb = StringBuilder()
        sb.append("[").append(stamp).append("] ").append(why).append('\n')
        append(sb, "/fleets", fleetsBody, FLEET_LISTS)
        append(sb, "/fleets/map", mapBody, MAP_LISTS)
        return sb.toString()
    }

    private fun onlyWithDuty(arr: JSONArray): JSONArray {
        val out = JSONArray()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.takeIf { it.has("duty") }?.let { out.put(it) }
        return out
    }

    /** Keys that only bulk the evidence up (ship builds, per-pass fire logs, layouts); their sizes stay, their contents go. */
    private val BULKY = setOf("loadout", "comp", "crewMods", "dry", "fire", "attackLayout", "defenceLayout", "passes", "ships", "fuelPolicy", "fuelSharing", "quirks", "traits")

    private fun slim(v: Any?): Any? = when (v) {
        is JSONObject -> JSONObject().also { o ->
            for (k in v.keys()) {
                val x = v.opt(k)
                if (k in BULKY && x is JSONArray) o.put(k, x.length().toString() + (if (k == "ships") " ships" else " items"))
                else if (k in BULKY && x is JSONObject) o.put(k, "{...}")
                else o.put(k, slim(x))
            }
        }
        is JSONArray -> JSONArray().also { a -> for (i in 0 until v.length()) a.put(slim(v.opt(i))) }
        else -> v
    }

    private fun append(sb: StringBuilder, source: String, body: String?, lists: List<String>) {
        if (body == null) { sb.append("  ").append(source).append(": not read yet\n"); return }
        val o = runCatching { JSONObject(body) }.getOrNull() ?: run { sb.append("  ").append(source).append(": could not be read\n"); return }
        for (name in lists) {
            var arr: JSONArray = o.optJSONArray(name) ?: continue
            if (name == "fleetElements") arr = onlyWithDuty(arr) // the elements with a duty (guard, escort), not every group of ships
            sb.append("  ").append(source).append(' ').append(name).append(" (").append(arr.length()).append(if (arr.length() == 1) " entry)" else " entries)")
            if (arr.length() == 0) { sb.append('\n'); continue }
            sb.append(":\n")
            for (i in 0 until minOf(arr.length(), MAX_ITEMS)) {
                val s = slim(arr.opt(i)).toString()
                sb.append("    ").append(if (s.length > MAX_ITEM_CHARS) s.take(MAX_ITEM_CHARS) + " ...(cut)" else s).append('\n')
            }
            if (arr.length() > MAX_ITEMS) sb.append("    ... ").append(arr.length() - MAX_ITEMS).append(" more\n")
        }
    }
}

/** The saved evidence blocks in one small text file, oldest first; it keeps only the newest part when it grows. */
class EvidenceFile(private val file: File, private val maxChars: Int = 400_000, private val keepChars: Int = 300_000) {
    @Synchronized fun append(block: String) {
        runCatching {
            file.parentFile?.mkdirs()
            file.appendText(block)
            if (file.length() > maxChars) {
                val text = file.readText()
                val cut = text.takeLast(keepChars)
                // start again at the beginning of a block (a line starting with "[")
                val at = cut.indexOf("\n[")
                file.writeText(if (at >= 0) cut.substring(at + 1) else cut)
            }
        }
    }

    @Synchronized fun lines(): List<String> = runCatching { if (file.isFile) file.readLines() else emptyList() }.getOrDefault(emptyList())
}
