package local.solwatch.app.watch

import org.json.JSONObject

/**
 * Logos as the game's data feed sends them: `/companies` (every company) and `/alliance` (ours and all alliances) carry a
 * `logo` string, one character per pixel, row by row. '0' is transparent; '1' to 'f' pick one of the 15 colours of the logo's
 * palette. A company that chose a palette in the game also sends `logoPalette` (15 colours, "#rrggbb"); everyone else uses the
 * game's Classic palette. This is the TRUE colour choice: the game's share code only stores Classic-style colours.
 *
 * The Classic and Neon palettes below were read from the game's own logo editor (a screenshot of its palette picker) and the
 * Neon one matched a real `logoPalette` exactly.
 */
object GameLogo {
    /** The game's default palette. */
    val CLASSIC = listOf(
        "#0b0f1a", "#ffffff", "#8b9ab3", "#3b4a66", "#e0453a", "#ff8a3d", "#ffd23f", "#5cc36a",
        "#1f7a4d", "#4fc3f7", "#2563c9", "#7c4dcc", "#e05fa8", "#8a5a3b", "#f2c9a0",
    )

    /** What is saved for a slot: "GAME:" + the palette as 15 hex colours joined by commas + ":" + the pixel characters. */
    private const val PREFIX = "GAME:"

    /** Saved form of a logo from the feed; null when the grid is not a square of at most 64 x 64. */
    fun save(grid: String?, palette: List<String>?): String? {
        val g = grid?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val side = Math.round(Math.sqrt(g.length.toDouble())).toInt()
        if (side * side != g.length || side !in 1..Logo.MAX_SIZE) return null
        if (g.any { Character.digit(it, 16) < 0 }) return null
        val colours = palette?.takeIf { it.size == 15 && it.all { c -> parseColour(c) != null } } ?: CLASSIC
        return PREFIX + colours.joinToString(",") + ":" + g
    }

    fun isSaved(code: String?): Boolean = code?.startsWith(PREFIX) == true

    /** The logo for a saved string, or null when it is not one. */
    fun decode(saved: String?): Logo? {
        val text = saved?.trim()?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX) ?: return null
        val cut = text.indexOf(':')
        if (cut < 0) return null
        val colours = text.substring(0, cut).split(',').map { parseColour(it) ?: return null }
        val grid = text.substring(cut + 1)
        val side = Math.round(Math.sqrt(grid.length.toDouble())).toInt()
        if (colours.size != 15 || side * side != grid.length || side !in 1..Logo.MAX_SIZE) return null
        val argb = IntArray(grid.length) { i ->
            val k = Character.digit(grid[i], 16)
            if (k <= 0) 0 else colours[k - 1]
        }
        return Logo(side, argb)
    }

    /** "#rrggbb" as 0xFFRRGGBB, or null. */
    internal fun parseColour(text: String): Int? {
        val t = text.trim()
        if (t.length != 7 || t[0] != '#') return null
        val v = t.substring(1).toIntOrNull(16) ?: return null
        return 0xFF000000.toInt() or v
    }

    /** One company's logo and palette out of a `/companies` reply, or null when the company is missing or has no logo. */
    fun companyFrom(body: String, companyId: Long): String? {
        val companies = runCatching { JSONObject(body).optJSONArray("companies") }.getOrNull() ?: return null
        for (i in 0 until companies.length()) {
            val c = companies.optJSONObject(i) ?: continue
            if (c.optLong("id", -1) == companyId) return save(c.optString("logo", "").takeIf { it != "null" }, palette(c))
        }
        return null
    }

    /**
     * Every company in a `/companies` reply: name to its saved logo, or to an empty text when it has none (so the app knows it
     * has looked and does not ask again for that company).
     */
    fun allFrom(body: String): Map<String, String> {
        val companies = runCatching { JSONObject(body).optJSONArray("companies") }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (i in 0 until companies.length()) {
            val c = companies.optJSONObject(i) ?: continue
            val name = c.optString("name", "").trim()
            if (name.isEmpty()) continue
            out[name] = save(c.optString("logo", "").takeIf { it != "null" }, palette(c)) ?: ""
        }
        return out
    }

    /** d54: the names of the pirate bands (`kind` "pirate") in a `/companies` reply. */
    fun piratesFrom(body: String): Set<String> {
        val companies = runCatching { JSONObject(body).optJSONArray("companies") }.getOrNull() ?: return emptySet()
        val out = LinkedHashSet<String>()
        for (i in 0 until companies.length()) {
            val c = companies.optJSONObject(i) ?: continue
            val name = c.optString("name", "").trim()
            if (name.isNotEmpty() && c.optString("kind", "") == "pirate") out += name
        }
        return out
    }

    /** d39: every company's colour in a `/companies` reply: name to "#rrggbb" (companies with no valid colour are left out). */
    fun colorsFrom(body: String): Map<String, String> {
        val companies = runCatching { JSONObject(body).optJSONArray("companies") }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (i in 0 until companies.length()) {
            val c = companies.optJSONObject(i) ?: continue
            val name = c.optString("name", "").trim()
            val colour = c.optString("color", "").trim()
            if (name.isNotEmpty() && WhoBadgeRules.parseColor(colour) != null) out[name] = colour
        }
        return out
    }

    /** The company name in a chat alert title ("Global chat: Orion Industries"), or null for any other title. */
    fun chatCompany(title: String): String? {
        for (prefix in listOf("Global chat: ", "Alliance chat: ")) if (title.startsWith(prefix)) return title.removePrefix(prefix).trim().takeIf { it.isNotEmpty() }
        return null
    }

    /** Our alliance's logo out of an `/alliance` reply (the `alliance` object, or the `alliances` entry with this id). */
    fun allianceFrom(body: String, allianceId: Long?): String? {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val mine = o.optJSONObject("alliance")
        val found = mine?.takeIf { allianceId == null || it.optLong("id", -1) == allianceId }
            ?: o.optJSONArray("alliances")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull { it.optLong("id", -1) == allianceId } }
            ?: return null
        return save(found.optString("logo", "").takeIf { it != "null" }, palette(found))
    }

    /** d46: `/companies` `navyOf` (the alliance id a player navy belongs to): navy company name to alliance id. The name's tag can be stale ("[SOLHQ] Navy" is SOLO's). */
    fun navyOfFrom(body: String): Map<String, Long> {
        val arr = runCatching { JSONObject(body).optJSONArray("companies") }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, Long>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val name = c.optString("name", "").trim()
            if (name.isNotEmpty() && c.has("navyOf") && !c.isNull("navyOf") && c.optLong("navyOf", 0) > 0) out[name] = c.optLong("navyOf")
        }
        return out
    }

    /** d46: every alliance's saved logo by alliance id (`/alliance` `alliances[]`). */
    fun allianceLogosById(body: String): Map<Long, String> {
        val arr = runCatching { JSONObject(body).optJSONArray("alliances") }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<Long, String>()
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            save(a.optString("logo", "").takeIf { it != "null" }, palette(a))?.let { out[a.optLong("id")] = it }
        }
        return out
    }

    /** d46: navy name to its alliance's logo, matched by `navyOf` (not by the tag in the name). */
    fun navyLogos(navyOf: Map<String, Long>, logos: Map<Long, String>): Map<String, String> =
        navyOf.mapNotNull { (name, id) -> logos[id]?.let { name to it } }.toMap()

    /** d44: a player alliance's navy is the company "[TAG] Navy": its logo is the alliance's. `/alliance` `alliances[]` has tag and logo for all of them. */
    fun navyLogosFrom(body: String): Map<String, String> {
        val arr = runCatching { JSONObject(body).optJSONArray("alliances") }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            val tag = a.optString("tag", "").trim().takeIf { it.isNotEmpty() && it != "null" } ?: continue
            save(a.optString("logo", "").takeIf { it != "null" }, palette(a))?.let { out["[$tag] Navy"] = it }
        }
        return out
    }

    /** Our alliance's name out of an `/alliance` reply, or null. */
    fun allianceNameFrom(body: String, allianceId: Long?): String? {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val mine = o.optJSONObject("alliance")?.takeIf { allianceId == null || it.optLong("id", -1) == allianceId } ?: return null
        return mine.optString("name", "").trim().takeIf { it.isNotEmpty() && it != "null" }
    }

    private fun palette(o: JSONObject): List<String>? = o.optJSONArray("logoPalette")?.let { a -> (0 until a.length()).map { a.optString(it, "") } }
}
