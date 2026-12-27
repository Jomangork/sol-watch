package local.solwatch.app.watch

import org.json.JSONObject
import java.util.Locale

/** One kind of kit the planner can count: what it carries (good id to quantity). [note] says where the numbers come from. */
data class KitType(val id: String, val name: String, val items: List<Pair<String, Double>>, val note: String)

/**
 * The kit planner's catalog. Numbers are from the game's build cards (the owner's screenshots, 2026-11-21) and the glossary:
 *  - the standard kit (mines, refineries, parts factories, normally stations) is 8 structures, 4 power units, 2 avionics;
 *  - a liquid refinery needs 5 t catalyst packs on top of the standard kit (its partner fuel refineries do not);
 *  - power plants have their own kits (a fission level is 2 reactors; the screen showed the good as "nuclear reactors"
 *    and the notes call it `reactor`: UNVERIFIED id);
 *  - a bunker is 24 structures and 2 power units (glossary).
 * Point-defense batteries and landing-zone guns are left out until their build cards are read (the glossary only says
 * "a kit of parts"). The list is data: add a line here to add a kit.
 */
object KitCatalog {
    const val STANDARD = "standard"
    val ALL: List<KitType> = listOf(
        KitType(STANDARD, "Standard kit", listOf("structure" to 8.0, "power_unit" to 4.0, "avionics" to 2.0), "mine, refinery, parts factory, station"),
        KitType("catalyst", "Catalyst packs (liquid refinery)", listOf("catalyst" to 5.0), "5 t extra for each liquid refinery"),
        KitType("fission", "Fission plant level", listOf("reactor" to 2.0), "2 reactors a level"),
        KitType("fusion", "Fusion plant", listOf("structure" to 40.0, "power_unit" to 20.0, "avionics" to 4.0), "needs its research"),
        KitType("solar", "Solar array level", listOf("power_unit" to 20.0, "structure" to 10.0), "per level"),
        KitType("battery", "Battery bank level", listOf("power_unit" to 100.0), "per level"),
        // from the advisor's reading of the construction bills, 2026-12-01: a driver level is 60 / 30 / 8; a new greenhouse takes 10 food on top of the standard kit
        KitType("mass_driver", "Mass driver level", listOf("structure" to 60.0, "power_unit" to 30.0, "avionics" to 8.0), "per level; it keeps drawing power for its last shot"),
        KitType("greenhouse", "Greenhouse extra (new build)", listOf("food" to 10.0), "10 food on top of the standard kit, new greenhouses only"),
        KitType("bunker", "Bunker", listOf("structure" to 24.0, "power_unit" to 2.0), "up to 4 an outpost"),
        // from the game's code as recorded in the notes around 9 Nov, not re-checked against the newest client build
        KitType("pd_battery", "Point-defense battery", listOf("structure" to 12.0, "power_unit" to 4.0, "sensor_suite" to 2.0, "avionics" to 2.0), "up to 2 an outpost; sensor suites come from an alliance works"),
        KitType("lz_guns", "Landing-zone guns", listOf("structure" to 14.0, "power_unit" to 2.0, "avionics" to 2.0), "up to 2; needs railgun darts in stock; parts read from the notes (14/2/2)"),
    )
}

/**
 * What the player typed or chose for one plot: how many of each kit, crew (optional), the upkeep buffer in real days (1 to 365: a Colony start pod brings 365 days),
 * tonnes the shipment can carry, tonnes already loaded, and an optional typed figure for mechanical supplies.
 */
data class KitSettings(
    val counts: Map<String, Int> = mapOf(KitCatalog.STANDARD to 4),
    val crew: Int = 0,
    val bufferDays: Int = 2,
    val availableT: Double? = null,
    val loadedT: Double? = null,
    val mechanicalT: Double? = null,
    /** Typed tonnes of organic supplies; when set it replaces the figure worked out from the crew. */
    val organicT: Double? = null,
) {
    fun clamped() = copy(
        counts = counts.mapValues { it.value.coerceIn(0, 200) }.filterValues { it > 0 },
        crew = crew.coerceIn(0, 2000), bufferDays = bufferDays.coerceIn(1, 365),
        availableT = availableT?.takeIf { it >= 0 }, loadedT = loadedT?.takeIf { it >= 0 }, mechanicalT = mechanicalT?.takeIf { it >= 0 },
        organicT = organicT?.takeIf { it >= 0 },
    )

    fun count(id: String) = counts[id] ?: 0

    /** Everything the player typed or counted is cleared (kits, crew, tonnages); the upkeep buffer is a setting and stays. */
    fun cleared() = KitSettings(counts = emptyMap(), crew = 0, bufferDays = bufferDays)

    /** One short text: "standard=4,fission=2;crew;days;avail;loaded;mech" (empty parts for unset numbers). */
    fun encode(): String = counts.entries.joinToString(",") { "${it.key}=${it.value}" } + ";" + crew + ";" + bufferDays + ";" +
        (availableT?.toString() ?: "") + ";" + (loadedT?.toString() ?: "") + ";" + (mechanicalT?.toString() ?: "") + ";" + (organicT?.toString() ?: "")

    companion object {
        /** Where the Kit planner page keeps its own numbers. Plans uses "kit:" and a plot id, and no plot is called this. */
        const val STANDALONE_KEY = "kit:_standalone"

        fun decode(s: String?): KitSettings {
            if (s.isNullOrBlank()) return KitSettings()
            val p = s.split(";")
            if (p.size != 6 && p.size != 7) return KitSettings()
            val counts = LinkedHashMap<String, Int>()
            for (pair in p[0].split(",")) {
                val kv = pair.split("=")
                if (kv.size == 2) kv[1].toIntOrNull()?.let { counts[kv[0]] = it }
            }
            return KitSettings(
                counts, p[1].toIntOrNull() ?: 0, p[2].toIntOrNull() ?: 2, p[3].toDoubleOrNull(), p[4].toDoubleOrNull(), p[5].toDoubleOrNull(), p.getOrNull(6)?.toDoubleOrNull(),
            ).clamped()
        }
    }
}

data class GoodLoad(val goodId: String, val qty: Double, val tonnes: Double)
data class KitResult(
    val goods: List<GoodLoad>,
    val organicT: Double,
    /** Nuclear fuel for the fission plant levels in the kits, over the buffer (0.01 t a level a game day: the notes' burn rate, unverified). */
    val fuelT: Double,
    /** Mechanical supplies in tonnes, or null when there is no figure (nothing typed and no sites to learn from). */
    val mechanicalT: Double?,
    val mechanicalEstimated: Boolean,
    val partsT: Double,
    val packT: Double,
    val usedT: Double,
    val freeT: Double?,
)

/**
 * The kit planner's sums. Pure logic.
 *  - Goods: every kit's items times its count, added up per good, with weights from the game's goods list (`massT` a unit);
 *    a good with no weight is counted as 1 t a unit. Defaults when the list was not read: structure 1, power unit 0.5,
 *    avionics 0.2, reactor 5, others 1 (Sampled 2026-11-21).
 *  - Organic supplies: crew times 1.05 kg a game day (0.67 at Tros) times 24 game days per real day times the buffer days (glossary).
 *  - Mechanical supplies: the typed figure if there is one; else an ESTIMATE of upkeep per level learned from our own sites
 *    (`upkeepPerLevel`, tonnes a game day), times the number of standard kits (taken as one level each), times the buffer.
 *  - Used = pack + already loaded; free = available - used (null when no available figure was typed).
 */
object KitPlanner {
    private val DEFAULT_MASS = mapOf("structure" to 1.0, "power_unit" to 0.5, "avionics" to 0.2, "reactor" to 5.0)
    const val KG_PER_PERSON_GAME_DAY = PowerRules.KG_PER_PERSON_GAME_DAY
    const val FUEL_T_PER_LEVEL_GAME_DAY = 0.01
    const val GAME_DAYS_PER_REAL_DAY = 24.0

    /** `/reference/goods` -> good id to tonnes a unit. */
    fun masses(goodsBody: String?): Map<String, Double> {
        val arr = goodsBody?.let { runCatching { JSONObject(it).optJSONArray("goods") }.getOrNull() } ?: return emptyMap()
        val out = HashMap<String, Double>()
        for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i) ?: continue
            val id = g.optString("id", "")
            val m = g.optDouble("massT", Double.NaN)
            if (id.isNotEmpty() && !m.isNaN() && m > 0) out[id] = m
        }
        return out
    }

    fun compute(s0: KitSettings, masses: Map<String, Double>, upkeepPerLevel: Double?, catalog: List<KitType> = KitCatalog.ALL, kgPerPerson: Double = KG_PER_PERSON_GAME_DAY): KitResult {
        val s = s0.clamped()
        fun mass(id: String) = masses[id] ?: DEFAULT_MASS[id] ?: 1.0
        val qty = LinkedHashMap<String, Double>()
        for (k in catalog) {
            val n = s.count(k.id)
            if (n > 0) for ((good, per) in k.items) qty[good] = (qty[good] ?: 0.0) + per * n
        }
        val goods = qty.map { (g, q) -> GoodLoad(g, q, q * mass(g)) }
        val parts = goods.sumOf { it.tonnes }
        val gameDays = s.bufferDays * GAME_DAYS_PER_REAL_DAY
        val organic = s.organicT ?: (s.crew * kgPerPerson / 1000.0 * gameDays)
        val kits = s.count(KitCatalog.STANDARD)
        val (mech, est) = when {
            s.mechanicalT != null -> s.mechanicalT to false
            upkeepPerLevel != null && kits > 0 -> upkeepPerLevel * kits * gameDays to true
            else -> null to false
        }
        val fuel = s.count("fission") * FUEL_T_PER_LEVEL_GAME_DAY * gameDays
        val pack = parts + organic + fuel + (mech ?: 0.0)
        val used = pack + (s.loadedT ?: 0.0)
        return KitResult(goods, organic, fuel, mech, est, parts, pack, used, s.availableT?.let { it - used })
    }

    fun t(x: Double): String =
        (if (x >= 100) String.format(Locale.ROOT, "%,.0f", x) else String.format(Locale.ROOT, "%,.1f", x).removeSuffix(".0")) + " t"
}
