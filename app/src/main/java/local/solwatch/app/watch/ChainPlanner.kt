package local.solwatch.app.watch

import org.json.JSONObject
import java.util.Locale
import kotlin.math.ceil

/** One building the plot needs: a mine, refinery or factory of [good] at [level] or more, and why. */
data class ChainNode(val kind: String, val good: String, val level: Int, val why: String)

/** An input with no deposit at the plot, so it has to be shipped in. */
data class ShippedInput(val good: String, val neededFor: String)

class ChainResult(val nodes: List<ChainNode>, val shipped: List<ShippedInput>)

/** A building to size: [plant] ("refinery" or "factory") making [good] at [level]; [variant] picks e.g. the greenhouse recipe. */
data class ChainGoal(val good: String, val plant: String, val level: Int, val variant: String? = null)

/**
 * Works out which mines and refineries (and at what level) a set of goal buildings needs at one plot, from the game's own
 * recipes (`/reference/recipes`, the surface variants: outposts and colonies are surface places) and the plot's deposits
 * (`/reference/places`). Pure logic.
 *  - A building of level L makes `rate x L x MULT` a day (nominalPerDay = rate x level x 1.9643, checked against our own
 *    sites on 2026-11-21), and eats its recipe inputs in proportion.
 *  - Demands are added up across all goals before the levels are worked out, so a shared refinery is sized once.
 *  - An input nothing makes (ore, ice, volatiles) comes from a mine if the plot has that deposit, otherwise it is listed as
 *    shipped in (not a step, so a missing deposit never blocks a phase).
 *  - Mines: the game does not say what an unbuilt mine would make. A level-1 mine made at least [MINE_FLOOR] t a day for
 *    each point of deposit in every case seen (poorest: lithium salts), so that is used as a safe lower bound; the level
 *    given is therefore "at least", and in practice level 1 where the need is small.
 * Recipe choice: for a goal, the surface recipe of that plant (the one without a variant unless [ChainGoal.variant] asks);
 * for an intermediate, the surface refinery recipe without a variant. Nothing is guessed when a recipe is missing: the
 * good is then treated as shipped in.
 */
object ChainPlanner {
    const val MULT = 1.9643
    const val MINE_FLOOR = 388.0

    class Recipe(val output: String, val plant: String, val inputs: Map<String, Double>, val rate: Double, val where: String?, val variant: String?)

    fun parse(body: String?): List<Recipe> {
        val arr = body?.let { runCatching { JSONObject(it).optJSONArray("recipes") }.getOrNull() } ?: return emptyList()
        val out = ArrayList<Recipe>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val inp = r.optJSONObject("inputs") ?: continue
            val map = LinkedHashMap<String, Double>()
            for (k in inp.keys()) map[k] = inp.optDouble(k, 0.0)
            out += Recipe(
                r.optString("output"), r.optString("plant"), map, r.optDouble("rate", 0.0),
                if (r.isNull("where")) null else r.optString("where", "").ifEmpty { null },
                if (r.isNull("variant")) null else r.optString("variant", "").ifEmpty { null },
            )
        }
        return out
    }

    /** The plot's deposits (`/reference/places`): good id to richness. */
    fun deposits(placesBody: String?, placeId: String): Map<String, Int> {
        val arr = placesBody?.let { runCatching { JSONObject(it).optJSONArray("places") }.getOrNull() } ?: return emptyMap()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            if (p.optString("id") != placeId) continue
            val d = p.optJSONObject("deposits") ?: return emptyMap()
            val out = LinkedHashMap<String, Int>()
            for (k in d.keys()) out[k] = d.optInt(k, 0)
            return out
        }
        return emptyMap()
    }

    private fun surface(recipes: List<Recipe>, good: String, plant: String, variant: String?): Recipe? =
        recipes.firstOrNull { it.output == good && it.plant == plant && it.where == "surface" && it.variant == variant }

    fun chain(recipes: List<Recipe>, deposits: Map<String, Int>, goals: List<ChainGoal>, shipIn: Set<String> = emptySet()): ChainResult {
        val demand = LinkedHashMap<String, Double>() // intermediate or raw good -> tonnes a day wanted
        val levels = LinkedHashMap<String, ChainNode>() // "kind|good" -> node
        val why = HashMap<String, MutableList<String>>() // "kind|good" -> what it feeds
        val shippedMap = LinkedHashMap<String, String>()

        fun node(kind: String, good: String, level: Int, feeds: String) {
            val key = "$kind|$good"
            val old = levels[key]
            levels[key] = ChainNode(kind, good, maxOf(level, old?.level ?: 0), "")
            why.getOrPut(key) { ArrayList() }.let { if (feeds !in it) it += feeds }
        }

        // goals: the goal building itself, then walk its inputs
        fun addDemand(good: String, perDay: Double, feeds: String, depth: Int) {
            if (perDay <= 0 || depth > 8) return
            demand[good] = (demand[good] ?: 0.0) + perDay
            if (good in shipIn) { if (!shippedMap.containsKey(good)) shippedMap[good] = feeds; return } // kept out of this chain on purpose: shipped in
            val rec = surface(recipes, good, "refinery", null) ?: surface(recipes, good, "factory", null)
            if (rec == null) {
                // raw: a mine at the plot, or shipped in
                val dep = deposits[good] ?: 0
                if (dep > 0) {
                    node("mine", good, maxOf(1, ceil((demand[good] ?: perDay) / (MINE_FLOOR * dep)).toInt()), feeds)
                } else if (!shippedMap.containsKey(good)) shippedMap[good] = feeds
                return
            }
            val lvl = maxOf(1, ceil((demand[good] ?: perDay) / (rec.rate * MULT)).toInt()) // sized on everything asked of it so far
            node(rec.plant, good, lvl, feeds)
            for ((inp, per) in rec.inputs) addDemand(inp, perDay * per, "${nice(good)} ${rec.plant}", depth + 1)
        }

        for (g in goals) {
            val rec = surface(recipes, g.good, g.plant, g.variant) ?: continue
            val out = rec.rate * g.level * MULT
            node(g.plant, g.good, g.level, "")
            for ((inp, per) in rec.inputs) addDemand(inp, out * per, "${nice(g.good)} ${g.plant}", 0)
        }

        val order = mapOf("mine" to 0, "refinery" to 1, "factory" to 2)
        val nodes = levels.entries.sortedBy { order[it.value.kind] ?: 3 }.map { (key, n) ->
            val feeds = why[key].orEmpty().filter { it.isNotEmpty() }
            val need = demand[n.good]
            val text = buildString {
                if (feeds.isNotEmpty()) append("Feeds the ${feeds.joinToString(" and the ")}")
                if (need != null && n.kind != "factory") append(if (isEmpty()) "Needed: about " else " (about ").append(t(need)).append(" a game day").append(if (feeds.isNotEmpty()) ")" else "")
                if (n.kind == "mine") append(". Level shown is a safe minimum for steady use: the game does not say what an unbuilt mine makes, and a refinery runs flat out until its product reaches the keep limit, so an ore shared by several refineries (kreep) can need more levels while stocks fill. The snapshot's site lines show held by input when a mine is the limit.")
            }
            ChainNode(n.kind, n.good, n.level, text)
        }
        return ChainResult(nodes, shippedMap.map { (g, f) -> ShippedInput(g, f) })
    }

    fun nice(id: String) = id.replace('_', ' ').replaceFirstChar { it.uppercase() }
    private fun t(x: Double) = (if (x >= 100) String.format(Locale.ROOT, "%,.0f", x) else String.format(Locale.ROOT, "%,.1f", x).removeSuffix(".0")) + " t"
}
