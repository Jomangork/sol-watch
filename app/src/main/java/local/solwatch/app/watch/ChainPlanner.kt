package local.solwatch.app.watch

import org.json.JSONObject
import java.util.Locale
import kotlin.math.ceil

/** One building the plot needs: a mine, refinery or factory of [good] at [level] or more, and why. */
data class ChainNode(val kind: String, val good: String, val level: Int, val why: String)

/** An input with no deposit at the plot, so it has to be shipped in. */
/** [missingRaw] is set when [good] is a refined good that cannot be made here because the deposit of that raw ore is missing. */
data class ShippedInput(val good: String, val neededFor: String, val missingRaw: String? = null)

class ChainResult(val nodes: List<ChainNode>, val shipped: List<ShippedInput>)

/** A building to size: [plant] ("refinery" or "factory") making [good] at [level]; [variant] picks e.g. the greenhouse recipe. */
/** [perDay] (tonnes of output a game day actually wanted) replaces the building's full-speed output when the real need is known (fuel burn). */
data class ChainGoal(val good: String, val plant: String, val level: Int, val variant: String? = null, val perDay: Double? = null)

/**
 * Works out which mines and refineries (and at what level) a set of goal buildings needs at one plot, from the game's own
 * recipes (`/reference/recipes`, the surface variants: outposts and colonies are surface places) and the plot's deposits
 * (`/reference/places`). Pure logic.
 *  - A building of level L makes `rate x L x mult` a day, and eats its recipe inputs in proportion. mult is about 1.9885 at most places
 *    and differs by place (1.94 to 2.01); [liveMult] reads it from a running site at the place, [MULT] is the fallback (advisor, 2026-12-01).
 *  - Demands are added up across all goals before the levels are worked out, so a shared refinery is sized once.
 *  - An input nothing makes (ore, ice, volatiles) comes from a mine if the plot has that deposit, otherwise it is listed as
 *    shipped in (not a step, so a missing deposit never blocks a phase).
 *  - Mines: the game does not say what an unbuilt mine would make. [MINE_RATE] holds, per good, the lowest output seen a level a grade
 *    point (the worn rate; a fresh deposit gives about 2.5 times), so the level given is "at least". Mines stop at [MAX_MINE_LEVEL]:
 *    a deposit sustains about 4 level-1 mines in all (every company mining it wears it), and a level above that gives only a temporary gain.
 *  - A refined good whose raw ore has no deposit at the plot is not made here: it is listed as received (by rail from a plot that has
 *    the deposit, else shipped in), with no refinery and no mines behind it.
 * Recipe choice: for a goal, the surface recipe of that plant (the one without a variant unless [ChainGoal.variant] asks);
 * for an intermediate, the surface refinery recipe without a variant. Nothing is guessed when a recipe is missing: the
 * good is then treated as shipped in.
 */
object ChainPlanner {
    const val MULT = 1.9885
    const val MAX_MINE_LEVEL = 4

    /** Lowest mine output seen, tonnes a day for each level and grade point (worn deposits; advisor's reading of our own mines, 2026-12-01). */
    val MINE_RATE: Map<String, Double> = mapOf(
        "iron_nickel" to 6208.0, "anorthite" to 2483.0, "ilmenite" to 1242.0, "sulfide_ore" to 1862.0, "volatiles" to 621.0,
        "pgm_ore" to 388.0, "lithium_salts" to 186.0, "kreep" to 186.0, "water_ice" to 74.5, "he3" to 0.037,
    )
    /** A good not in the table gets the lowest ore rate. */
    fun mineRate(good: String): Double = MINE_RATE[good] ?: 74.5

    /**
     * The output factor measured at [placeId]: nominalPerDay / (recipe rate x level x rateCap) from running refineries and factories there that are not
     * being upgraded, using the plain surface recipe; the middle value, or null when nothing there can be measured.
     */
    fun liveMult(recipes: List<Recipe>, flowsBody: String?, industryBody: String?, placeId: String): Double? {
        val flows = flowsBody?.let { runCatching { JSONObject(it).optJSONArray("sites") }.getOrNull() } ?: return null
        val sites = industryBody?.let { runCatching { JSONObject(it).optJSONObject("industry")?.optJSONArray("sites") }.getOrNull() } ?: return null
        val byId = HashMap<Long, JSONObject>()
        for (i in 0 until sites.length()) sites.optJSONObject(i)?.let { byId[it.optLong("id")] = it }
        val ratios = ArrayList<Double>()
        for (i in 0 until flows.length()) {
            val f = flows.optJSONObject(i) ?: continue
            if (f.optString("placeId") != placeId) continue
            val s = byId[f.optLong("siteId")] ?: continue
            val kind = s.optString("kind")
            if (kind != "refinery" && kind != "factory") continue
            if (!s.isNull("buildingLevel") && s.optInt("buildingLevel", 0) > 0) continue
            val level = s.optInt("level", 0)
            val cap = if (s.has("rateCap") && !s.isNull("rateCap")) s.optDouble("rateCap", 1.0) else 1.0
            val nominal = f.optDouble("nominalPerDay", 0.0)
            val rec = surfaceRecipe(recipes, s.optString("goodId"), kind) ?: continue
            if (level <= 0 || cap <= 0.0 || nominal <= 0.0 || rec.rate <= 0.0) continue
            ratios += nominal / (rec.rate * level * cap)
        }
        if (ratios.isEmpty()) return null
        ratios.sort()
        return ratios[ratios.size / 2].takeIf { it in 1.5..2.5 }
    }

    private fun surfaceRecipe(recipes: List<Recipe>, good: String, plant: String): Recipe? =
        recipes.firstOrNull { it.output == good && it.plant == plant && it.where == "surface" && it.variant == null }

    /** Plots on the same body as [placeId] (other than it) that have a deposit of [rawGood]: their names. */
    fun neighboursWith(placesBody: String?, placeId: String, rawGood: String): List<String> {
        val arr = placesBody?.let { runCatching { JSONObject(it).optJSONArray("places") }.getOrNull() } ?: return emptyList()
        var body: String? = null
        for (i in 0 until arr.length()) { val p = arr.optJSONObject(i) ?: continue; if (p.optString("id") == placeId) body = p.optString("bodyId") }
        if (body.isNullOrEmpty()) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            if (p.optString("id") == placeId || p.optString("bodyId") != body || p.optString("kind") != "surface") continue
            if ((p.optJSONObject("deposits")?.optInt(rawGood, 0) ?: 0) > 0) out += p.optString("name", "").ifEmpty { p.optString("id") }
        }
        return out.sorted()
    }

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

    fun chain(recipes: List<Recipe>, deposits: Map<String, Int>, goals: List<ChainGoal>, shipIn: Set<String> = emptySet(), mult: Double = MULT): ChainResult {
        val demand = LinkedHashMap<String, Double>() // intermediate or raw good -> tonnes a day wanted
        val levels = LinkedHashMap<String, ChainNode>() // "kind|good" -> node
        val why = HashMap<String, MutableList<String>>() // "kind|good" -> what it feeds
        val shippedMap = LinkedHashMap<String, String>()
        val rawOf = HashMap<String, String>() // refined good received from elsewhere -> the raw ore whose deposit is missing

        // the first raw ore with no deposit that [good] needs, or null when everything behind it is available here
        fun missingRaw(good: String, depth: Int = 0): String? {
            if (depth > 8 || good in shipIn) return null
            val r = surface(recipes, good, "refinery", null) ?: surface(recipes, good, "factory", null)
            if (r == null) return if ((deposits[good] ?: 0) > 0) null else good
            for (inp in r.inputs.keys) missingRaw(inp, depth + 1)?.let { return it }
            return null
        }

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
                    val lv = ceil((demand[good] ?: perDay) / (mineRate(good) * dep)).toInt()
                    node("mine", good, lv.coerceIn(1, MAX_MINE_LEVEL), feeds)
                } else if (!shippedMap.containsKey(good)) shippedMap[good] = feeds
                return
            }
            val miss = missingRaw(good)
            if (miss != null) { // made from ore this plot does not have: received refined from another plot, no refinery and no mines here
                if (!shippedMap.containsKey(good)) { shippedMap[good] = feeds; rawOf[good] = miss }
                return
            }
            val lvl = maxOf(1, ceil((demand[good] ?: perDay) / (rec.rate * mult)).toInt()) // sized on everything asked of it so far
            node(rec.plant, good, lvl, feeds)
            for ((inp, per) in rec.inputs) addDemand(inp, perDay * per, "${nice(good)} ${rec.plant}", depth + 1)
        }

        for (g in goals) {
            val rec = surface(recipes, g.good, g.plant, g.variant) ?: continue
            val out = g.perDay ?: (rec.rate * g.level * mult)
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
                if (n.kind == "mine") append(". Level shown is a safe minimum for steady use (at most $MAX_MINE_LEVEL: a deposit sustains about 4 level-1 mines in all, whoever mines it, and a level above that gives only a temporary gain). The game does not say what an unbuilt mine makes, and a refinery runs flat out until its product reaches the keep limit, so an ore shared by several refineries can need more while stocks fill. The snapshot's site lines show held by input when a mine is the limit.")
            }
            ChainNode(n.kind, n.good, n.level, text)
        }
        return ChainResult(nodes, shippedMap.map { (g, f) -> ShippedInput(g, f, rawOf[g]) })
    }

    fun nice(id: String) = id.replace('_', ' ').replaceFirstChar { it.uppercase() }
    private fun t(x: Double) = (if (x >= 100) String.format(Locale.ROOT, "%,.0f", x) else String.format(Locale.ROOT, "%,.1f", x).removeSuffix(".0")) + " t"
}
