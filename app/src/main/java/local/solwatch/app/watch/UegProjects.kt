package local.solwatch.app.watch

import org.json.JSONArray
import org.json.JSONObject

/** One part of a UEG project being built: what has gone in, and what it needs (null = the API doesn't say). */
data class UegPart(val label: String, val have: Double, val need: Double?) {
    /** 0..1 when known: nothing delivered is 0% whatever the need; otherwise only with a known need. */
    val fraction: Double? get() = when {
        have <= 0.0 -> 0.0
        need != null && need > 0 -> (have / need).coerceIn(0.0, 1.0)
        else -> null
    }
}

/** A UEG project under construction, for Home. [ourRank] is our place among its suppliers by what the UEG paid (1 = top), null if we gave nothing. */
data class UegProjectView(val id: String, val name: String, val kind: String?, val parts: List<UegPart>, val ourRank: Int?, val suppliers: Int) {
    /** The game's overall bar: the average of the parts, shown only when every part's share is known. */
    val fraction: Double? get() = parts.takeIf { it.isNotEmpty() }?.map { it.fraction ?: return null }?.average()
}

/**
 * The UEG's projects still being built, from `/ueg` `projects` (builtDay null). The API gives what each pool holds but not
 * the goal or the display name; those come from the game's own cards (the owner's screenshots, 7 Dec 2026) in [KNOWN].
 * A project not listed there shows by its tidied id with no bar ("use a bar only where the % is known", the owner).
 */
object UegProjects {
    const val STATE = "ueg_projects"

    private data class Known(val name: String, val kind: String, val parts: List<Triple<String, String, Double?>>)

    /** pool id -> (label, need). The launcher's Track has no known goal yet ("called for once the research goal is met"). */
    private val KNOWN = mapOf(
        "clarke_ring" to Known("Clarke Ring", "Orbital ring", listOf(Triple("rails", "Rails", 4_000.0), Triple("truss", "Truss", 200_000.0), Triple("arrays", "Solar arrays", 3_000.0))),
        "ground_launcher" to Known("Llullaillaco Launcher", "Ground launcher", listOf(Triple("research", "Research", 16_200_000.0), Triple("track", "Track", null))),
    )

    fun tidy(id: String) = id.replace('_', ' ').replace('-', ' ').split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    /** The small JSON state Home reads: open projects only, with our rank worked out. */
    fun json(uegBody: String, myId: Long?): String? {
        val o = runCatching { JSONObject(uegBody) }.getOrNull() ?: return null
        val out = JSONArray()
        val arr = o.optJSONArray("projects") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            if (!p.isNull("builtDay")) continue
            val id = p.optString("stationId")
            if (id.isEmpty()) continue
            val pools = p.optJSONObject("elevator")?.optJSONObject("pools")
            val have = HashMap<String, Double>()
            pools?.keys()?.forEach { k -> val g = pools.optJSONObject(k); have[k] = g?.keys()?.asSequence()?.sumOf { g.optDouble(it, 0.0) } ?: 0.0 }
            val known = KNOWN[id]
            val parts = JSONArray()
            if (known != null) known.parts.forEach { (pool, label, need) -> parts.put(part(label, have[pool] ?: 0.0, need)) }
            else have.forEach { (pool, h) -> parts.put(part(tidy(pool), h, null)) }
            val paid = p.optJSONArray("contributors")?.let { c -> (0 until c.length()).mapNotNull { c.optJSONObject(it) } } ?: emptyList()
            val ranked = paid.sortedByDescending { it.optDouble("paid", 0.0) }
            val rank = myId?.let { me -> ranked.indexOfFirst { it.optLong("companyId", -1) == me }.takeIf { it >= 0 }?.plus(1) }
            out.put(
                JSONObject().put("id", id).put("name", known?.name ?: tidy(id)).put("kind", known?.kind ?: JSONObject.NULL)
                    .put("parts", parts).put("rank", rank ?: JSONObject.NULL).put("suppliers", paid.size),
            )
        }
        return JSONObject().put("projects", out).toString()
    }

    private fun part(label: String, have: Double, need: Double?) = JSONObject().put("label", label).put("have", have).put("need", need ?: JSONObject.NULL)

    fun parse(json: String?): List<UegProjectView> {
        val a = runCatching { JSONObject(json ?: return emptyList()).optJSONArray("projects") }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { p ->
            val parts = p.optJSONArray("parts")?.let { s -> (0 until s.length()).mapNotNull { s.optJSONObject(it) } }?.map {
                UegPart(it.optString("label"), it.optDouble("have", 0.0), if (it.isNull("need")) null else it.optDouble("need"))
            } ?: emptyList()
            UegProjectView(
                p.optString("id"), p.optString("name"), if (p.isNull("kind")) null else p.optString("kind"), parts,
                if (p.isNull("rank")) null else p.optInt("rank"), p.optInt("suppliers", 0),
            )
        }
    }

    /** "Rails 15% · Truss 100% · Solar arrays 100%", as the game's card says it; an unknown share reads as the amount in. */
    fun partsLine(v: UegProjectView): String = v.parts.joinToString(" · ") { p ->
        p.label + " " + (p.fraction?.let { "${(it * 100).toInt()}%" } ?: String.format(java.util.Locale.ROOT, "%,.0f in", p.have))
    }

    /** "You: top contributor", "You: 2nd of 5", or null when we supplied nothing. */
    fun rankText(v: UegProjectView): String? = v.ourRank?.let { r ->
        if (r == 1) "You: top contributor" else "You: ${ordinal(r)} of ${v.suppliers}"
    }

    private fun ordinal(n: Int) = n.toString() + when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }
}
